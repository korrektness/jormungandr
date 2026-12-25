package org.jetbrains.kotlin.formver.viper

import scala.Option
import scala.collection.Iterable
import scala.collection.immutable.List as ScalaList
import scala.collection.immutable.ListSet
import scala.collection.immutable.Seq as ScalaSeq
import scala.jdk.javaapi.CollectionConverters
import viper.silicon.Config
import viper.silicon.Silicon
import viper.silicon.decider.TermToSMTLib2Converter
import viper.silicon.interfaces.VerificationResult
import viper.silicon.interfaces.decider.ProverLike
import viper.silicon.logger.MemberSymbExLogger
import viper.silicon.logger.SymbExLogger
import viper.silicon.state.terms.DomainFun
import viper.silicon.state.terms.Sort
import viper.silicon.state.terms.Term
import viper.silicon.supporters.BuiltinDomainsContributor
import viper.silicon.supporters.DefaultMapsContributor
import viper.silicon.supporters.DefaultMultisetsContributor
import viper.silicon.supporters.DefaultSequencesContributor
import viper.silicon.supporters.DefaultSetsContributor
import viper.silicon.supporters.DomainsTranslator
import viper.silicon.verifier.DefaultMainVerifier
import viper.silicon.verifier.WorkerVerifier
import viper.silver.ast.GenericType
import viper.silver.ast.Program
import viper.silver.cfg.silver.SilverCfg
import viper.silver.reporter.Reporter
import java.util.concurrent.ConcurrentHashMap

/**
 * Makes this started Silicon instance cheaper for programs that need little of it:
 * - It shares its axiomatizations of sequences, sets, multisets and maps with the other instances in the JVM that do so.
 *   Silicon by itself parses and translates all four again for every program. A sharing instance does so once for each list
 *   of type instances for which a program needs one of them. Z3 receives the same declarations and axioms in the same order
 *   either way.
 * - It verifies the methods of a program on as many workers as the program has method bodies, but at least one and at most
 *   [maxWorkers]. Each worker has a Z3 process of its own.
 * - It writes the input of Z3 without fitting it into a line width, with [UnformattedTermConverter].
 */
internal fun Silicon.prepareForSmallPrograms(maxWorkers: Int) {
    val field = Silicon::class.java.getDeclaredField("verifier").apply { isAccessible = true }
    val original = field.get(this) as DefaultMainVerifier
    original.stop()
    val shared = SmallProgramVerifier(maxWorkers, config(), original.reporter(), symbExLog())
    field.set(this, shared)
    shared.start()
}

private class SmallProgramVerifier(
    private val maxWorkers: Int, config: Config, reporter: Reporter, log: SymbExLogger<out MemberSymbExLogger>,
) : DefaultMainVerifier(config, reporter, log) {
    private lateinit var converter: TermToSMTLib2Converter
    private lateinit var sequences: SharedSequences
    private lateinit var sets: SharedSets
    private lateinit var multisets: SharedMultisets
    private lateinit var maps: SharedMaps

    override fun sequencesContributor(): DefaultSequencesContributor {
        if (!::sequences.isInitialized) sequences = SharedSequences(domainTranslator(), config())
        return sequences
    }

    override fun setsContributor(): DefaultSetsContributor {
        if (!::sets.isInitialized) sets = SharedSets(domainTranslator(), config())
        return sets
    }

    override fun multisetsContributor(): DefaultMultisetsContributor {
        if (!::multisets.isInitialized) multisets = SharedMultisets(domainTranslator(), config())
        return multisets
    }

    override fun mapsContributor(): DefaultMapsContributor {
        if (!::maps.isInitialized) maps = SharedMaps(domainTranslator(), config())
        return maps
    }

    override fun termConverter(): TermToSMTLib2Converter {
        if (!::converter.isInitialized) converter = UnformattedTermConverter()
        return converter
    }

    override fun start() {
        super.start()
        verificationPoolManager().replaceWorkers(::createWorker)
    }

    override fun reset() {
        verificationPoolManager().endProgram()
        super.reset()
    }

    override fun verify(program: Program, cfgs: ScalaSeq<SilverCfg>, inputFile: Option<String>): ScalaList<VerificationResult> {
        val bodies = CollectionConverters.asJava(program.methods()).count { it.body().isDefined }
        verificationPoolManager().growTo(minOf(bodies, maxWorkers), ::createWorker)
        return super.verify(program, cfgs, inputFile)
    }

    private fun createWorker(number: Int) = UnformattedWorker(this, "%02d".format(number), reporter(), debugMode())
}

private class UnformattedWorker(main: SmallProgramVerifier, id: String, reporter: Reporter, debug: Boolean) :
    WorkerVerifier(main, id, reporter, debug) {
    private lateinit var converter: TermToSMTLib2Converter

    override fun termConverter(): TermToSMTLib2Converter {
        if (!::converter.isInitialized) converter = UnformattedTermConverter()
        return converter
    }
}

private data class AxiomatizationKey(val source: String, val instances: List<GenericType>)

private class Axiomatization(val sorts: ListSet<Sort>, val symbols: ListSet<DomainFun>, val axioms: Iterable<Term>) {
    fun assumeAxioms(sink: ProverLike) = sink.assumeAxioms(axioms as ListSet<Term>, "Axioms from builtin domains contributor")

    companion object {
        private val shared = ConcurrentHashMap<AxiomatizationKey, Axiomatization>()

        fun of(contributor: BuiltinDomainsContributor, program: Program, analyze: () -> Axiomatization): Axiomatization =
            shared.computeIfAbsent(AxiomatizationKey(
                contributor.sourceUrl().toString(),
                CollectionConverters.asJava(contributor.computeGroundTypeInstances(program)).toList(),
            )) { analyze() }
    }
}

private class SharedSequences(translator: DomainsTranslator<Term>, config: Config) : DefaultSequencesContributor(translator, config) {
    private lateinit var result: Axiomatization

    override fun analyze(program: Program) {
        result = Axiomatization.of(this, program) {
            super.analyze(program)
            Axiomatization(super.sortsAfterAnalysis(), super.symbolsAfterAnalysis(), super.axiomsAfterAnalysis())
        }
    }

    override fun sortsAfterAnalysis(): ListSet<Sort> = result.sorts
    override fun symbolsAfterAnalysis(): ListSet<DomainFun> = result.symbols
    override fun axiomsAfterAnalysis(): Iterable<Term> = result.axioms
    override fun emitAxiomsAfterAnalysis(sink: ProverLike) = result.assumeAxioms(sink)
}

private class SharedSets(translator: DomainsTranslator<Term>, config: Config) : DefaultSetsContributor(translator, config) {
    private lateinit var result: Axiomatization

    override fun analyze(program: Program) {
        result = Axiomatization.of(this, program) {
            super.analyze(program)
            Axiomatization(super.sortsAfterAnalysis(), super.symbolsAfterAnalysis(), super.axiomsAfterAnalysis())
        }
    }

    override fun sortsAfterAnalysis(): ListSet<Sort> = result.sorts
    override fun symbolsAfterAnalysis(): ListSet<DomainFun> = result.symbols
    override fun axiomsAfterAnalysis(): Iterable<Term> = result.axioms
    override fun emitAxiomsAfterAnalysis(sink: ProverLike) = result.assumeAxioms(sink)
}

private class SharedMultisets(translator: DomainsTranslator<Term>, config: Config) : DefaultMultisetsContributor(translator, config) {
    private lateinit var result: Axiomatization

    override fun analyze(program: Program) {
        result = Axiomatization.of(this, program) {
            super.analyze(program)
            Axiomatization(super.sortsAfterAnalysis(), super.symbolsAfterAnalysis(), super.axiomsAfterAnalysis())
        }
    }

    override fun sortsAfterAnalysis(): ListSet<Sort> = result.sorts
    override fun symbolsAfterAnalysis(): ListSet<DomainFun> = result.symbols
    override fun axiomsAfterAnalysis(): Iterable<Term> = result.axioms
    override fun emitAxiomsAfterAnalysis(sink: ProverLike) = result.assumeAxioms(sink)
}

private class SharedMaps(translator: DomainsTranslator<Term>, config: Config) : DefaultMapsContributor(translator, config) {
    private lateinit var result: Axiomatization

    override fun analyze(program: Program) {
        result = Axiomatization.of(this, program) {
            super.analyze(program)
            Axiomatization(super.sortsAfterAnalysis(), super.symbolsAfterAnalysis(), super.axiomsAfterAnalysis())
        }
    }

    override fun sortsAfterAnalysis(): ListSet<Sort> = result.sorts
    override fun symbolsAfterAnalysis(): ListSet<DomainFun> = result.symbols
    override fun axiomsAfterAnalysis(): Iterable<Term> = result.axioms
    override fun emitAxiomsAfterAnalysis(sink: ProverLike) = result.assumeAxioms(sink)
}
