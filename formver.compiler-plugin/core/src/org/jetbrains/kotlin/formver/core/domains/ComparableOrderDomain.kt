/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.domains

import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain.Companion.isOf
import org.jetbrains.kotlin.formver.core.embeddings.expression.IntegerKind
import org.jetbrains.kotlin.formver.core.names.DomainName
import org.jetbrains.kotlin.formver.core.names.QualifiedDomainFuncName
import org.jetbrains.kotlin.formver.core.names.UnqualifiedDomainFuncName
import org.jetbrains.kotlin.formver.viper.ast.*

/**
 * A stable Int-valued comparison whose sign induces a total preorder on references. On two boxed values of one signed
 * integer type, or two boxed `Char`s, the preorder is the numeric order.
 */
internal object ComparableOrderDomain : BuiltinDomain(DomainName("ComparableOrder")) {
    private val a = domainVar("a", Type.Ref)
    private val b = domainVar("b", Type.Ref)
    private val c = domainVar("c", Type.Ref)
    private val zero = Exp.IntLit(0)

    val compare = DomainFunc(
        QualifiedDomainFuncName(name, UnqualifiedDomainFuncName("compare")),
        name, listOf(a.decl(), b.decl()), emptyList(), Type.Int, false,
    )

    private val numericInjections = listOf(
        RuntimeTypeDomain.intInjection, RuntimeTypeDomain.longInjection, RuntimeTypeDomain.shortInjection,
        RuntimeTypeDomain.byteInjection, RuntimeTypeDomain.charInjection,
    )

    override val typeVars: List<Type.TypeVar> = emptyList()
    override val functions: List<DomainFunc> = listOf(compare)
    override val axioms: List<DomainAxiom> = AxiomListBuilder.build(this) {
        axiom("rangeAndReverseSign") {
            Exp.forall(a, b) { a, b ->
                val ab = simpleTrigger { compare(a, b) }
                val ba = compare(b, a)
                IntegerKind.Int.range(ab) and ((ab gt zero) eq (ba lt zero))
            }
        }
        axiom("transitive") {
            Exp.forall(a, b, c) { a, b, c ->
                compoundTrigger {
                    subTrigger { compare(a, b) }
                    subTrigger { compare(b, c) }
                    subTrigger { compare(a, c) }
                }
                ((compare(a, b) le zero) and (compare(b, c) le zero)) implies (compare(a, c) le zero)
            }
        }
        numericInjections.forEach { injection ->
            axiom {
                Exp.forall(a, b) { a, b ->
                    assumption { a isOf injection.typeFunction() }
                    assumption { b isOf injection.typeFunction() }
                    (simpleTrigger { compare(a, b) } le zero) eq (injection.fromRef(a) le injection.fromRef(b))
                }
            }
        }
    }
}
