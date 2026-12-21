/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.domains

import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain.Companion.isOf
import org.jetbrains.kotlin.formver.core.names.DomainName
import org.jetbrains.kotlin.formver.core.names.QualifiedDomainFuncName
import org.jetbrains.kotlin.formver.core.names.UnqualifiedDomainFuncName
import org.jetbrains.kotlin.formver.viper.ast.*

/** `FieldMap`, a total map from objects to the values one property has on them. */
object FieldMapDomain : BuiltinDomain(DomainName("FieldMap")) {
    val mapType = Type.Domain(DomainName("FieldMap"))

    private val m = domainVar("fieldMap", mapType)
    private val r = domainVar("holder", Type.Ref)
    private val s = domainVar("otherHolder", Type.Ref)
    private val v = domainVar("held", Type.Ref)

    private fun function(name: String, args: List<Var>, result: Type) = DomainFunc(
        QualifiedDomainFuncName(DomainName("FieldMap"), UnqualifiedDomainFuncName(name)),
        DomainName("FieldMap"), args.map { it.decl() }, emptyList(), result, false,
    )

    val select = function("sel", listOf(m, r), Type.Ref)
    val update = function("upd", listOf(m, r, v), mapType)

    override val typeVars: List<Type.TypeVar> = emptyList()
    override val functions: List<DomainFunc> = listOf(select, update)
    override val axioms: List<DomainAxiom> = AxiomListBuilder.build(this) {
        axiom("selectUpdated") {
            Exp.forall(m, r, v) { m, r, v -> select(simpleTrigger { update(m, r, v) }, r) eq v }
        }
        axiom("selectOther") {
            Exp.forall(m, r, v, s) { m, r, v, s ->
                assumption { r ne s }
                simpleTrigger { select(update(m, r, v), s) } eq select(m, s)
            }
        }
    }
}

/**
 * `root()`, the object whose fields hold the shared state, and `coerce(v, t)`, which is `v` when `v` has the runtime
 * type `t`. For each of [types], which must all have values, the result has that type whatever `v` is.
 */
class SharedStateDomain(types: List<Exp>) : BuiltinDomain(domainName) {
    companion object {
        private val domainName = DomainName("SharedState")
        private val v = domainVar("held", Type.Ref)
        private val t = domainVar("heldType", RuntimeTypeDomain.RuntimeType)

        private fun function(name: String, args: List<Var>) = DomainFunc(
            QualifiedDomainFuncName(domainName, UnqualifiedDomainFuncName(name)),
            domainName, args.map { it.decl() }, emptyList(), Type.Ref, false,
        )

        val root = function("sharedRoot", emptyList())
        val coerce = function("coerce", listOf(v, t))
    }

    override val typeVars: List<Type.TypeVar> = emptyList()
    override val functions: List<DomainFunc> = listOf(root, coerce)
    override val axioms: List<DomainAxiom> = AxiomListBuilder.build(this) {
        axiom("coerceIdentity") {
            Exp.forall(v, t) { v, t ->
                assumption { v isOf t }
                simpleTrigger { coerce(v, t) } eq v
            }
        }
        types.forEachIndexed { index, type ->
            axiom("coerceType$index") {
                Exp.forall(v) { v -> simpleTrigger { coerce(v, type) } isOf type }
            }
        }
    }
}
