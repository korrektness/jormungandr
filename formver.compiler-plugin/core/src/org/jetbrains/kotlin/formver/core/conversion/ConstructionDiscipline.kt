/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.FirNamedFunction
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.declarations.impl.FirDefaultPropertyGetter
import org.jetbrains.kotlin.fir.declarations.impl.FirDefaultPropertySetter
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.formver.common.LawRule
import org.jetbrains.kotlin.formver.locality.plugin.constructionMemberFamily
import org.jetbrains.kotlin.formver.locality.plugin.effectiveConstructionMember
import org.jetbrains.kotlin.formver.locality.plugin.isClosedForConstruction
import org.jetbrains.kotlin.formver.locality.plugin.isFixedConstructionDispatch
import org.jetbrains.kotlin.formver.uniqueness.plugin.ConstructionPart
import org.jetbrains.kotlin.formver.uniqueness.plugin.ConstructionRecord
import org.jetbrains.kotlin.formver.uniqueness.plugin.ConstructionUse

/**
 * The rules that the construction code of [owner] breaks: what it may do with `this` before every property is assigned, and
 * which members it may call on `this` of an open class.
 */
fun constructionDisciplineFailures(owner: FirRegularClassSymbol, session: FirSession): List<LawRule> =
    if (owner.origin != FirDeclarationOrigin.Source) emptyList() else ConstructionDiscipline(owner, session).failures()

@OptIn(SymbolInternals::class)
private class ConstructionDiscipline(private val owner: FirRegularClassSymbol, private val session: FirSession) {
    private val record = ConstructionRecord(owner, session)
    private val isClosed = owner.isClosedForConstruction
    private val failures = linkedSetOf<LawRule>()
    private val inspectedMembers = mutableSetOf<FirCallableSymbol<*>>()

    private fun judge(use: ConstructionUse) {
        when (use) {
            is ConstructionUse.Value -> judgeValue(use)
            is ConstructionUse.Store -> {
                use.operands.forEach(::judge)
                if (use.isPhaseTwo) judgeAccess(use.target)
                else if (!record.storesOwnField(use)) failures += LawRule.CONSTRUCTION_CALL
            }
            is ConstructionUse.Access -> judgeAccess(use)
            is ConstructionUse.Super -> use.operands.forEach(::judge)
        }
    }

    /**
     * Judges `this` as a value. A callee that receives `this` of an open class may dispatch to an override that runs before
     * the subclass's construction, unless `this` is the receiver of a member with [fixedDispatch].
     */
    private fun judgeValue(use: ConstructionUse.Value, fixedDispatch: Boolean = false) {
        if (!use.isPhaseTwo) {
            failures += LawRule.CONSTRUCTION_THIS_USE
            return
        }
        if (!isClosed && !fixedDispatch) failures += LawRule.CONSTRUCTION_VIRTUAL_DISPATCH
        use.operands.forEach(::judge)
    }

    private fun judgeAccess(use: ConstructionUse.Access) {
        if (!use.isPhaseTwo) {
            if (!record.readsAssignedField(use))
                failures += if (use.access is FirFunctionCall) LawRule.CONSTRUCTION_CALL else LawRule.CONSTRUCTION_READ
            return
        }
        val callee = use.access.toResolvedCallableSymbol()
        val fixed = callee != null && !(callee is FirConstructorSymbol && !isClosed) && owner.isFixedConstructionDispatch(callee, session)
        if (callee != null && !fixed) failures += LawRule.CONSTRUCTION_VIRTUAL_DISPATCH
        if (fixed && (callee is FirNamedFunctionSymbol || callee is FirPropertySymbol)) {
            inspectMember(checkNotNull(owner.effectiveConstructionMember(callee, session)) {
                "${owner.classId} has no single member implementing ${callee.callableId} although its dispatch is fixed."
            })
        }
        judgeValue(use.receiver, fixedDispatch = fixed)
        use.operands.forEach(::judge)
    }

    private fun judgeMemberCode(code: FirElement) = record.usesInMember(code).forEach(::judge)

    /**
     * Inspects the body of a member that construction calls on `this`, and the default arguments that a call of it
     * evaluates, so that the members they call on `this` are fixed too. An overridden declaration supplies the default
     * arguments of its overrides. Code without source may call any member.
     */
    private fun inspectMember(member: FirCallableSymbol<*>) {
        if (member.getContainingClassSymbol() !in record.hierarchy || !inspectedMembers.add(member)) return
        if (!isClosed && member.runsUnknownCode()) failures += LawRule.CONSTRUCTION_VIRTUAL_DISPATCH
        val bodies = when (val declaration = member.fir) {
            is FirNamedFunction -> listOf(declaration.body)
            is FirProperty -> listOf(declaration.getter?.body, declaration.setter?.body)
            else -> emptyList()
        }
        bodies.filterNotNull().forEach(::judgeMemberCode)
        for (declaration in owner.constructionMemberFamily(member, session)) {
            val defaults = (declaration.fir as? FirNamedFunction)?.valueParameters.orEmpty().mapNotNull { it.defaultValue }
            if (declaration.origin == FirDeclarationOrigin.Source) defaults.forEach(::judgeMemberCode)
            else if (!isClosed && defaults.isNotEmpty()) failures += LawRule.CONSTRUCTION_VIRTUAL_DISPATCH
        }
    }

    private fun FirCallableSymbol<*>.runsUnknownCode(): Boolean {
        if (origin == FirDeclarationOrigin.Source) return false
        val property = fir as? FirProperty ?: return true
        return listOfNotNull(property.getter, property.setter).any { it !is FirDefaultPropertyGetter && it !is FirDefaultPropertySetter }
    }

    fun failures(): List<LawRule> {
        (record[ConstructionPart.DELEGATION] + record[ConstructionPart.INITIALIZATION]).forEach(::judge)
        if (!record.isFullyAssigned) failures += LawRule.CONSTRUCTION_INCOMPLETE
        return failures.toList()
    }
}
