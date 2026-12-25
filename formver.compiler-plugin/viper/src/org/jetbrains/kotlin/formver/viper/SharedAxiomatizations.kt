package org.jetbrains.kotlin.formver.viper

import scala.collection.Iterable
import scala.collection.immutable.ListSet
import scala.jdk.javaapi.CollectionConverters
import viper.silicon.Config
import viper.silicon.Silicon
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
import viper.silver.ast.GenericType
import viper.silver.ast.Program
import viper.silver.reporter.Reporter
import java.util.concurrent.ConcurrentHashMap

/**
 * Makes this started Silicon instance share its axiomatizations of sequences, sets, multisets and maps with the other
 * instances in the JVM that do so. Silicon by itself parses and translates all four again for every program. A sharing
 * instance does so once for each list of type instances for which a program needs one of them. Z3 receives the same
 * declarations and axioms in the same order either way.
 */
internal fun Silicon.shareAxiomatizations() {
    val field = Silicon::class.java.getDeclaredField("verifier").apply { isAccessible = true }
    val original = field.get(this) as DefaultMainVerifier
    original.stop()
    val shared = SharedAxiomsVerifier(config(), original.reporter(), symbExLog())
    field.set(this, shared)
    shared.start()
}

private class SharedAxiomsVerifier(config: Config, reporter: Reporter, log: SymbExLogger<out MemberSymbExLogger>) :
    DefaultMainVerifier(config, reporter, log) {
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
