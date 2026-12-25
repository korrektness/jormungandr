/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.plugin.compiler

import org.jetbrains.kotlin.formver.core.conversion.TrustedAssumptionCollector
import org.jetbrains.kotlin.descriptors.isInterface
import org.jetbrains.kotlin.diagnostics.DiagnosticContext
import org.jetbrains.kotlin.diagnostics.DiagnosticReporter
import org.jetbrains.kotlin.diagnostics.KtDiagnostic
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.declarations.FirConstructor
import org.jetbrains.kotlin.fir.declarations.FirDeclaration
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.FirRegularClass
import org.jetbrains.kotlin.fir.declarations.utils.isAbstract
import org.jetbrains.kotlin.fir.resolve.providers.firProvider
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirEnumEntrySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.formver.common.LogLevel
import org.jetbrains.kotlin.formver.common.PluginConfiguration
import org.jetbrains.kotlin.formver.common.TargetsSelection
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.common.externalSpecifications
import org.jetbrains.kotlin.formver.core.conversion.EmittedCallableEvidence
import org.jetbrains.kotlin.formver.core.conversion.InheritedImplementationObligation
import org.jetbrains.kotlin.formver.core.conversion.InitializerCode
import org.jetbrains.kotlin.formver.core.conversion.ProgramConverter
import org.jetbrains.kotlin.formver.core.conversion.constructionFailures
import org.jetbrains.kotlin.formver.core.conversion.entriesWithConstructor
import org.jetbrains.kotlin.formver.core.conversion.hasSuperclassLaws
import org.jetbrains.kotlin.formver.core.conversion.inheritedImplementationObligations
import org.jetbrains.kotlin.formver.core.conversion.initializerCode
import org.jetbrains.kotlin.formver.core.conversion.interfaceLaws
import org.jetbrains.kotlin.formver.core.conversion.ownClassLaws
import org.jetbrains.kotlin.formver.core.conversion.registerClassLaws
import org.jetbrains.kotlin.formver.core.conversion.registerConstructor
import org.jetbrains.kotlin.formver.core.conversion.registerEnumEntry
import org.jetbrains.kotlin.formver.core.conversion.registerForwardingMember
import org.jetbrains.kotlin.formver.core.conversion.skipsVerification
import org.jetbrains.kotlin.formver.core.conversion.uncheckedInheritedResults
import org.jetbrains.kotlin.formver.core.conversion.verifiedEnumConstructors
import org.jetbrains.kotlin.formver.core.isLaw
import org.jetbrains.kotlin.formver.locality.plugin.neverConvert
import org.jetbrains.kotlin.formver.locality.plugin.neverVerify
import org.jetbrains.kotlin.formver.readonly.plugin.lawfulEquality
import org.jetbrains.kotlin.formver.viper.SiliconFrontend
import org.jetbrains.kotlin.formver.viper.ast.registerAllNames

/** What a concrete class must prove. */
data class ClassObligations(
    /** The constructors that the class program verifies for all arguments: those of an enum that no entry in [entries] runs. */
    val constructors: List<FirConstructorSymbol>,
    /** The enum entries whose construction the class program verifies, with the constructors that they run. */
    val entries: List<FirEnumEntrySymbol>,
    val inherited: List<InheritedImplementationObligation>,
    /** Constructors excluded by `@NeverVerify`; their initializer obligations remain outstanding. */
    val skippedConstructors: List<FirConstructorSymbol>,
    /** Members whose implementation may return null although a declaration that they override excludes it. */
    val uncheckedResults: List<FirCallableSymbol<*>> = emptyList(),
) {
    /** The code of [declaration] that the class program converts, and the rest of its initializer code. */
    fun initializerCode(declaration: FirRegularClass): InitializerCode {
        val run = entries.flatMap { it.verifiedEnumConstructors(declaration.moduleData.session) }
        return declaration.initializerCode(constructors + run, entries)
    }
}

/** A converted class program. */
data class ClassProgram(
    val program: viper.silver.ast.Program,
    /** Whether to verify [program]. */
    val verify: Boolean,
    /** Whether [program] proves the class's constructors and nothing skips its verification. */
    val verifiesConstruction: Boolean,
    val trust: TrustedAssumptionCollector,
    val emittedCallableEvidence: EmittedCallableEvidence? = null,
    val emittedConstruction: Map<FirConstructor, Set<FirDeclaration>> = emptyMap(),
)

/** Whether the checkers verify the callbacks that the initializer code of [declaration] creates. */
internal fun PluginConfiguration.schedulesInitializerCallbacks(declaration: FirDeclaration): Boolean =
    conversionSelection == TargetsSelection.ALL_TARGETS && !declaration.symbol.neverConvert(declaration.moduleData.session)

/** Converts the Viper program that checks a concrete class. */
class ClassPrograms(private val session: FirSession, private val config: PluginConfiguration) {
    /** Whether [declaration], in the file at [path], is not checked at all. */
    fun isSkipped(declaration: FirRegularClass, path: String?): Boolean =
        session.externalSpecifications?.errors?.isNotEmpty() == true ||
            config.externalSpecs.isExternalSpec(path) ||
            !config.selects(path) ||
            declaration.origin != FirDeclarationOrigin.Source

    /**
     * What a concrete class must prove, or null when it has nothing to prove, its laws cannot be constructed, or it is
     * `@NeverVerify` or `@NeverConvert`.
     */
    context(context: CheckerContext)
    @OptIn(DirectDeclarationsAccess::class)
    fun implementationObligations(declaration: FirRegularClass): ClassObligations? {
        if (declaration.classKind.isInterface || declaration.isAbstract) return null
        if (config.conversionSelection in setOf(TargetsSelection.NO_TARGETS, TargetsSelection.FORCE_DISABLE)) return null
        val symbol = declaration.symbol
        if (symbol.neverVerify(session)) return null
        val hasClassLaws = symbol.ownClassLaws(session).isNotEmpty() || symbol.hasSuperclassLaws(session)
        val inherited = symbol.inheritedImplementationObligations(config)
        val uncheckedResults = symbol.uncheckedInheritedResults()
        val constructionFailed = constructionFailures(symbol, session).isNotEmpty()
        val allConstructors = if (constructionFailed) emptyList() else symbol.declarationSymbols.filterIsInstance<FirConstructorSymbol>()
        val entries = if (constructionFailed) emptyList() else symbol.entriesWithConstructor
        val run = entries.flatMapTo(mutableSetOf()) { it.verifiedEnumConstructors(session) }
        val (skipped, verified) = allConstructors.partition { it.neverVerify(session) }
        val constructors = verified - run
        val hasLawHarness = symbol.interfaceLaws().isNotEmpty() || symbol.declarationSymbols.any { it.isLaw(session) } ||
            symbol.lawfulEquality(session) != null
        return when {
            constructors.isEmpty() && entries.isEmpty() && inherited.isEmpty() && uncheckedResults.isEmpty() && !hasLawHarness -> null
            hasClassLaws && constructionFailed -> null
            else -> ClassObligations(constructors, entries, inherited, skippedConstructors = skipped, uncheckedResults)
        }
    }

    /** The checked Viper program for [obligations], or null after a conversion error. Adds its Viper text to [dumps]. */
    context(context: CheckerContext, reporter: DiagnosticReporter)
    fun convert(declaration: FirRegularClass, obligations: ClassObligations, dumps: MutableList<String>): ClassProgram? =
        convert(declaration, obligations, dumps, programConverter(declaration, obligations.initializerCode(declaration)))

    /** A converter for the class program of [declaration] that may create the callbacks in [code]. */
    context(context: CheckerContext, reporter: DiagnosticReporter)
    internal fun programConverter(declaration: FirRegularClass, code: InitializerCode): ProgramConverter =
        ProgramConverter(session, config, context, reporter).also {
            if (config.schedulesInitializerCallbacks(declaration)) it.schedulableBodies = code.writtenLambdas
        }

    context(reporter: DiagnosticReporter)
    internal fun convert(
        declaration: FirRegularClass, obligations: ClassObligations, dumps: MutableList<String>, converter: ProgramConverter,
        trackBodies: Boolean = false,
        trackConstruction: Boolean = false,
    ): ClassProgram? {
        obligations.uncheckedResults.firstOrNull()?.let {
            throw UnsupportedFeatureException(declaration.source,
                "platform-typed result of the inherited or delegated member '${it.name}', which overrides a declaration that excludes null")
        }
        val provesConstruction = (obligations.constructors.isNotEmpty() || obligations.entries.isNotEmpty()) && obligations.skippedConstructors.isEmpty()
        if (provesConstruction) converter.provenConstruction = declaration.symbol
        if (obligations.entries.isNotEmpty() && obligations.constructors.isNotEmpty()) converter.freelyConstructedEnum = declaration.symbol
        converter.registerClassLaws(declaration.symbol)
        obligations.constructors.forEach { converter.registerConstructor(it) }
        obligations.entries.forEach { converter.registerEnumEntry(it) }
        for (obligation in obligations.inherited) {
            val forwardedTo = obligation.forwardedTo
            if (forwardedTo != null) converter.registerForwardingMember(declaration.symbol, forwardedTo, obligation.contracts)
            else converter.registerInheritedImplementation(declaration.symbol, obligation.implementation, obligation.contracts)
        }
        converter.validateAll()
        if (converter.hadConversionError) return null
        converter.linearizeAll()
        val program = converter.buildProgram()
        with(converter.nameResolver) { program.registerAllNames() }
        converter.nameResolver.resolve()
        val dump = when (config.logLevel) {
            LogLevel.ONLY_WARNINGS -> null
            LogLevel.SHORT_VIPER_DUMP -> program.toShort().withoutPredicates()
            LogLevel.SHORT_VIPER_DUMP_WITH_PREDICATES -> program.toShort()
            LogLevel.FULL_VIPER_DUMP -> program
        }
        dump?.let { dumps += with(converter.nameResolver) { it.toDebugOutput() } }
        val viperProgram = with(converter.nameResolver) { program.toSilver() }
        SiliconFrontend.checkConsistency(viperProgram)
        val verify = config.verificationSelection !in setOf(TargetsSelection.NO_TARGETS, TargetsSelection.FORCE_DISABLE) &&
            !converter.skipsVerification
        if (!converter.skipsVerification) converter.executionAudit.check()
        val evidence = if (trackBodies) converter.emittedCallableEvidence(program) else null
        val construction = if (trackConstruction) converter.emittedConstruction(program) else emptyMap()
        return ClassProgram(viperProgram, verify, provesConstruction && !converter.skipsVerification, converter.trust, evidence, construction)
    }

    /**
     * Whether the class program of [owner] verifies its construction, by a conversion whose diagnostics are discarded.
     * A failed conversion counts as no verification; the class checker reports why when it converts the class itself.
     */
    @OptIn(SymbolInternals::class)
    fun constructionVerified(owner: FirRegularClassSymbol, context: CheckerContext): Boolean {
        val declaration = owner.fir
        val path = session.firProvider.getFirClassifierContainerFileIfAny(owner)?.sourceFile?.path
        if (isSkipped(declaration, path)) return false
        return try {
            context(context, DiscardingReporter) {
                val obligations = implementationObligations(declaration) ?: return false
                convert(declaration, obligations, mutableListOf())?.verifiesConstruction == true
            }
        } catch (_: UnsupportedFeatureException) {
            false
        } catch (_: Exception) {
            false
        } catch (_: NotImplementedError) {
            false
        }
    }
}

private object DiscardingReporter : DiagnosticReporter() {
    override val hasErrors: Boolean get() = false
    override val hasWarningsForWError: Boolean get() = false

    override fun report(diagnostic: KtDiagnostic?, context: DiagnosticContext) {}
}
