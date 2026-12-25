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

/** `Published`, a set of objects: those that some shared path has reached. */
object PublishedDomain : BuiltinDomain(DomainName("Published")) {
    val setType = Type.Domain(DomainName("Published"))

    private val p = domainVar("published", setType)
    private val r = domainVar("holder", Type.Ref)

    val contains = DomainFunc(
        QualifiedDomainFuncName(DomainName("Published"), UnqualifiedDomainFuncName("inn")),
        DomainName("Published"), listOf(p.decl(), r.decl()), emptyList(), Type.Bool, false,
    )

    /** Every object of [before] is in [after]. */
    fun grows(before: Exp, after: Exp): Exp = Exp.forall(r) { r ->
        val kept = simpleTrigger { contains(after, r) }
        assumption { contains(before, r) }
        kept
    }

    /** [after] is [before] with [added], if that is not in it already. */
    fun adds(before: Exp, after: Exp, added: Exp): Exp = Exp.forall(r) { r ->
        val holds = simpleTrigger { contains(after, r) }
        simpleTrigger { contains(before, r) }
        holds eq Exp.Or(contains(before, r), r eq added)
    }

    override val typeVars: List<Type.TypeVar> = emptyList()
    override val functions: List<DomainFunc> = listOf(contains)
    override val axioms: List<DomainAxiom> = emptyList()
}

/**
 * `isNew(r)`: [r][isNew] is not a shared object that existed when the method was called. It is uninterpreted, and known of
 * each object that the method has created or owned.
 */
object NewObjectDomain : BuiltinDomain(DomainName("NewObject")) {
    private val r = domainVar("holder", Type.Ref)

    val isNew = DomainFunc(
        QualifiedDomainFuncName(DomainName("NewObject"), UnqualifiedDomainFuncName("isNew")),
        DomainName("NewObject"), listOf(r.decl()), emptyList(), Type.Bool, false,
    )

    override val typeVars: List<Type.TypeVar> = emptyList()
    override val functions: List<DomainFunc> = listOf(isNew)
    override val axioms: List<DomainAxiom> = emptyList()
}

/** `Holder`, the object that holds a held array or a token. It is uninterpreted. */
object HolderDomain : BuiltinDomain(DomainName("Holder")) {
    private val a = domainVar("array", Type.Ref)

    val holder = DomainFunc(
        QualifiedDomainFuncName(DomainName("Holder"), UnqualifiedDomainFuncName("holder")),
        DomainName("Holder"), listOf(a.decl()), emptyList(), Type.Ref, false,
    )

    override val typeVars: List<Type.TypeVar> = emptyList()
    override val functions: List<DomainFunc> = listOf(holder)
    override val axioms: List<DomainAxiom> = emptyList()
}

/** `OwnerMark`, the owner mark of an object. It is `null` for `null` and for a value of one of [unmarked], runtime types without owner marks. */
class OwnerMarkDomain(private val unmarked: List<Exp>) : BuiltinDomain(domainName) {
    companion object {
        private val domainName = DomainName("OwnerMark")
        private val r = domainVar("object", Type.Ref)

        val mark = DomainFunc(
            QualifiedDomainFuncName(domainName, UnqualifiedDomainFuncName("mark")),
            domainName, listOf(r.decl()), emptyList(), Type.Ref, false,
        )
    }

    override val typeVars: List<Type.TypeVar> = emptyList()
    override val functions: List<DomainFunc> = listOf(mark)
    override val axioms: List<DomainAxiom> = AxiomListBuilder.build(this) {
        unmarked.forEachIndexed { index, type ->
            axiom("unmarked$index") {
                Exp.forall(r) { r ->
                    val markOf = simpleTrigger { mark(r) }
                    assumption { r isOf RuntimeTypeDomain.nullable(type) }
                    markOf eq RuntimeTypeDomain.nullValue()
                }
            }
        }
    }
}

/**
 * `ElementMap`, a total map from arrays to the sequence of their elements, boxed for a primitive array. Every map gives
 * an array the same length, [arrayLength], and an update with a sequence of another length is unspecified.
 */
object ElementMapDomain : BuiltinDomain(DomainName("ElementMap")) {
    val mapType = Type.Domain(DomainName("ElementMap"))
    private val elements = Type.Seq(Type.Ref)

    private val m = domainVar("elementMap", mapType)
    private val a = domainVar("array", Type.Ref)
    private val b = domainVar("otherArray", Type.Ref)
    private val s = domainVar("stored", elements)

    private fun function(name: String, args: List<Var>, result: Type) = DomainFunc(
        QualifiedDomainFuncName(DomainName("ElementMap"), UnqualifiedDomainFuncName(name)),
        DomainName("ElementMap"), args.map { it.decl() }, emptyList(), result, false,
    )

    val select = function("els", listOf(m, a), elements)
    val update = function("updE", listOf(m, a, s), mapType)
    val arrayLength = function("arrayLength", listOf(a), Type.Int)

    override val typeVars: List<Type.TypeVar> = emptyList()
    override val functions: List<DomainFunc> = listOf(select, update, arrayLength)
    override val axioms: List<DomainAxiom> = AxiomListBuilder.build(this) {
        axiom("elementCount") {
            Exp.forall(m, a) { m, a -> Exp.SeqLength(simpleTrigger { select(m, a) }) eq arrayLength(a) }
        }
        axiom("elementsUpdated") {
            Exp.forall(m, a, s) { m, a, s ->
                assumption { Exp.SeqLength(s) eq arrayLength(a) }
                select(simpleTrigger { update(m, a, s) }, a) eq s
            }
        }
        axiom("elementsOther") {
            Exp.forall(m, a, s, b) { m, a, s, b ->
                assumption { a ne b }
                simpleTrigger { select(update(m, a, s), b) } eq select(m, b)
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
