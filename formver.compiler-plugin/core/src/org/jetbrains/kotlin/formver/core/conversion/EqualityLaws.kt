/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.common.KotlinCondition.ProofClause
import org.jetbrains.kotlin.formver.core.asPosition
import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain
import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain.Companion.isOf
import org.jetbrains.kotlin.formver.core.embeddings.SourceRole
import org.jetbrains.kotlin.formver.core.embeddings.asInfo
import org.jetbrains.kotlin.formver.core.embeddings.callables.NonInlineFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.callables.toFuncApp
import org.jetbrains.kotlin.formver.core.embeddings.expression.PlaceholderVariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.asTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.core.embeddings.types.nullableAny
import org.jetbrains.kotlin.formver.core.linearization.pureToViper
import org.jetbrains.kotlin.formver.core.names.PlaceholderArgumentName
import org.jetbrains.kotlin.formver.core.names.PredicateName
import org.jetbrains.kotlin.formver.core.names.ScopedName
import org.jetbrains.kotlin.formver.core.names.asScope
import org.jetbrains.kotlin.formver.viper.ast.*

/** The proof obligations of a `@LawfulEquality` class [type] with the pure members [equals] and [hashCode]. */
internal class EqualityLaws(
    private val type: ClassTypeEmbedding,
    private val equals: NonInlineFunctionSignature,
    private val hashCode: NonInlineFunctionSignature,
) {
    /** One method per law, so that a failed law does not hide the others. */
    fun toMethods(typeResolver: TypeResolver): List<Method> {
        val instance = type.asTypeEmbedding()
        val parameters = listOf(instance, instance, instance, buildType { nullableAny() })
            .mapIndexed { index, type -> PlaceholderVariableEmbedding(PlaceholderArgumentName(index), type) }
        val assumptions = parameters.flatMap { it.provenInvariants() }.pureToViper(toBuiltin = true, typeResolver)
        val (x, y, z, other) = parameters.map { it.toLocalVarUse() }
        fun law(clause: ProofClause, member: NonInlineFunctionSignature, condition: Exp): Method {
            val position = member.declarationSource.asPosition
            return EqualityLawMethod(
                ScopedName(type.name.asScope(), PredicateName(clause.name.lowercase())), position,
                parameters.map { it.toLocalVarDecl() }, assumptions,
                Stmt.Assert(condition, position, SourceRole.Proof(clause, member.symbol, position).asInfo),
            )
        }
        return listOf(
            law(ProofClause.EQUALITY_REFLEXIVE, equals, equal(x, x)),
            law(ProofClause.EQUALITY_SYMMETRIC, equals, equal(x, y) eq equal(y, x)),
            law(ProofClause.EQUALITY_TRANSITIVE, equals, (equal(x, y) and equal(y, z)) implies equal(x, z)),
            law(ProofClause.EQUALITY_SAME_CLASS, equals, equal(x, other) implies (other isOf type.runtimeType)),
            law(ProofClause.EQUALITY_HASH_CODE, hashCode, equal(x, y) implies (hash(x) eq hash(y))),
        )
    }

    private fun equal(left: Exp, right: Exp): Exp = RuntimeTypeDomain.boolInjection.fromRef(equals.toFuncApp(listOf(left, right)))

    private fun hash(value: Exp): Exp = RuntimeTypeDomain.intInjection.fromRef(hashCode.toFuncApp(listOf(value)))
}

private class EqualityLawMethod(
    name: ScopedName,
    position: Position,
    override val formalArgs: List<Declaration.LocalVarDecl>,
    override val pres: List<Exp>,
    assertion: Stmt.Assert,
) : Method(name, position) {
    override val formalReturns = emptyList<Declaration.LocalVarDecl>()
    override val body = Stmt.Seqn(listOf(assertion))
}
