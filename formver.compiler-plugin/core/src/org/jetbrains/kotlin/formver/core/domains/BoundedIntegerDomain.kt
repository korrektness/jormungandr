/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.domains

import org.jetbrains.kotlin.formver.core.embeddings.expression.IntegerKind
import org.jetbrains.kotlin.formver.core.names.DomainName
import org.jetbrains.kotlin.formver.core.names.QualifiedDomainFuncName
import org.jetbrains.kotlin.formver.core.names.UnqualifiedDomainFuncName
import org.jetbrains.kotlin.formver.viper.ast.*

/**
 * The Kotlin result of an integer operation as a function of its mathematical result, for each of [kinds]: the
 * mathematical result where the type can represent it, and otherwise an unknown value of the type.
 */
class BoundedIntegerDomain(kinds: Collection<IntegerKind>) : BuiltinDomain(domainName) {
    companion object {
        private val domainName = DomainName("BoundedInteger")
        private val v = domainVar("v", Type.Int)

        private val boundedFunctions: Map<IntegerKind, DomainFunc> = IntegerKind.entries.associateWith { kind ->
            DomainFunc(
                QualifiedDomainFuncName(domainName, UnqualifiedDomainFuncName("bounded${kind.name}")),
                domainName, listOf(v.decl()), emptyList(), Type.Int, false,
            )
        }

        fun bounded(kind: IntegerKind): DomainFunc = boundedFunctions.getValue(kind)
    }

    override val typeVars: List<Type.TypeVar> = emptyList()
    override val functions: List<DomainFunc> = kinds.map { bounded(it) }
    override val axioms: List<DomainAxiom> = AxiomListBuilder.build(this) {
        for (kind in kinds) axiom("bounded${kind.name}Value") {
            Exp.forall(v) { v ->
                val result = simpleTrigger { bounded(kind)(v) }
                Exp.And(kind.range(result), Exp.Implies(kind.range(v), result eq v))
            }
        }
    }
}
