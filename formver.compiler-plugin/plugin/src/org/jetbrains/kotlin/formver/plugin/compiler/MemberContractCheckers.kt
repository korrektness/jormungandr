/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.plugin.compiler

import org.jetbrains.kotlin.diagnostics.DiagnosticReporter
import org.jetbrains.kotlin.fir.analysis.checkers.MppCheckerKind
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirAnonymousObjectChecker
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirClassLikeChecker
import org.jetbrains.kotlin.fir.declarations.FirAnonymousObject
import org.jetbrains.kotlin.fir.declarations.FirClassLikeDeclaration
import org.jetbrains.kotlin.fir.symbols.impl.FirAnonymousFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.formver.common.PluginConfiguration
import org.jetbrains.kotlin.formver.common.TargetsSelection
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.common.reportTranslation
import org.jetbrains.kotlin.formver.core.conversion.ContractCheck
import org.jetbrains.kotlin.formver.core.conversion.contractCheck
import org.jetbrains.kotlin.formver.core.conversion.reinterpretsContracts
import org.jetbrains.kotlin.formver.core.conversion.returnsUncheckedNull
import org.jetbrains.kotlin.formver.core.diagnostics.ConversionErrors
import org.jetbrains.kotlin.formver.locality.plugin.Implementation
import org.jetbrains.kotlin.formver.locality.plugin.matchedExpectClass
import org.jetbrains.kotlin.formver.locality.plugin.memberPairs
import org.jetbrains.kotlin.formver.locality.plugin.neverConvert
import org.jetbrains.kotlin.formver.locality.plugin.neverVerify
import org.jetbrains.kotlin.formver.locality.plugin.suppliedClass

/**
 * Refuses a member that an `actual` class or type alias supplies without declaring it as `actual`, when the member requires
 * more than the member of the `expect` class, which callers in common code see. A declared `actual` member is proved
 * against its `expect` member in its own program.
 */
class ActualMemberContractChecker(private val config: PluginConfiguration) : FirClassLikeChecker(MppCheckerKind.Platform) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirClassLikeDeclaration) {
        val session = context.session
        if (config.conversionSelection in setOf(TargetsSelection.NO_TARGETS, TargetsSelection.FORCE_DISABLE)) return
        if (!config.selects(context.containingFilePath) || declaration.symbol.neverConvert(session) || declaration.symbol.neverVerify(session)) return
        val expect = declaration.symbol.matchedExpectClass() ?: return
        val supplied = declaration.symbol.suppliedClass() ?: return
        val refused = supplied.memberPairs(expect).filter { it.isExpect }.firstNotNullOfOrNull {
            (it.contractCheck(config, ownerReinterprets = false) as? ContractCheck.Refused)?.shape
        } ?: return
        val error = UnsupportedFeatureException(declaration.source, refused)
        reporter.reportTranslation(declaration.source, ConversionErrors.UNSUPPORTED_FEATURE, error.message, error.reason.name)
    }
}

/**
 * Refuses an object literal outside the code that conversion reads, which is every literal that no function, accessor,
 * constructor or class encloses: one that runs a member which it does not declare and which must be proved against a promise
 * that the member's own declaration does not override. A literal has no class program to prove it. Conversion refuses such a
 * literal in the code that it reads.
 */
class ObjectLiteralMemberChecker(private val config: PluginConfiguration) : FirAnonymousObjectChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirAnonymousObject) {
        val session = context.session
        if (config.conversionSelection in setOf(TargetsSelection.NO_TARGETS, TargetsSelection.FORCE_DISABLE)) return
        val enclosing = context.containingDeclarations.filter { it != declaration.symbol }
        if (enclosing.any { it is FirClassSymbol<*> || it is FirFunctionSymbol<*> && it !is FirAnonymousFunctionSymbol }) return
        if (!config.selects(context.containingFilePath) || enclosing.any { it.neverConvert(session) }) return
        val pairs = declaration.symbol.memberPairs(expect = null)
        val reinterprets = declaration.symbol.reinterpretsContracts(pairs)
        val refused = pairs.filter { it.implementation !is Implementation.Written && !it.isOverriddenWhereDeclared }.firstNotNullOfOrNull { pair ->
            when (val check = pair.contractCheck(config, reinterprets)) {
                is ContractCheck.Proved -> "an object literal that does not declare the member '${pair.member.name}', which has a contract to " +
                    "check against '${check.contract.callableId}'"
                is ContractCheck.Refused -> check.shape
                is ContractCheck.Trivial -> if (!pair.returnsUncheckedNull(session)) null else
                    "platform-typed result of the member '${pair.member.name}' of an object literal, which overrides a declaration that excludes null"
            }
        } ?: return
        val error = UnsupportedFeatureException(declaration.source, refused)
        reporter.reportTranslation(declaration.source, ConversionErrors.UNSUPPORTED_FEATURE, error.message, error.reason.name)
    }
}
