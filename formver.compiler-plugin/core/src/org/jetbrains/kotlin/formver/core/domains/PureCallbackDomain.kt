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

/** Deterministic application of a checked unary callback. */
internal object PureCallbackDomain : BuiltinDomain(DomainName("PureCallback")) {
    private val reference = domainVar("callback", Type.Ref)
    private val argument = domainVar("argument", Type.Ref)

    private fun application(label: String, result: Type) = DomainFunc(
        QualifiedDomainFuncName(name, UnqualifiedDomainFuncName(label)), name,
        listOf(reference.decl(), argument.decl()), emptyList(), result, false,
    )

    val applyRef = application("applyRef", Type.Ref)
    val applyInt = application("applyInt", Type.Int)
    val applyBool = application("applyBool", Type.Bool)

    override val typeVars: List<Type.TypeVar> = emptyList()
    override val functions: List<DomainFunc> = listOf(applyRef, applyInt, applyBool)
    override val axioms: List<DomainAxiom> = AxiomListBuilder.build(this) {
        axiom("callbackIntRange") {
            Exp.forall(reference, argument) { reference, argument ->
                IntegerKind.Int.range(simpleTrigger { applyInt(reference, argument) })
            }
        }
    }
}
