/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.domains

import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain.Companion.isOf
import org.jetbrains.kotlin.formver.core.names.DomainAssociatedFuncName
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.*
import org.jetbrains.kotlin.formver.viper.ast.Function

/** A fixed `equals` other than reference equality, of the instances of runtime type [type]. */
sealed interface ClassEquality {
    val type: Exp
}

/** The generated `equals` of a data class whose [components] are all `val`s of fixed equality. */
data class StructuralEquality(override val type: Exp, val components: List<Component>) : ClassEquality {
    /** A component read by the function [getter]; compared by reference when [equality] is null. */
    data class Component(val getter: SymbolicName, val equality: ClassEquality?)
}

/** The `equals` that a `@LawfulEquality` class declares, given by the pure function [equals]. */
data class DeclaredEquality(override val type: Exp, val equals: SymbolicName) : ClassEquality

/**
 * The values whose `==` is known and never changes: `null`, values compared by value, instances of classes with
 * identity equality or `@LawfulEquality`, and instances of data classes over those. The functions hold only for types that are built in
 * here or registered, so neither is provable for any other value.
 */
class FixedEquality {
    companion object {
        private val fixedName = DomainAssociatedFuncName("hasFixedEquality")
        private val unequalName = DomainAssociatedFuncName("fixedUnequal")

        val names: Set<SymbolicName> = setOf(fixedName, unequalName)

        fun hasFixedEquality(value: Exp, pos: Position = Position.NoPosition): Exp =
            Exp.FuncApp(fixedName, listOf(value), Type.Bool, pos)

        /** Both values have fixed equality and `left == right` is false. */
        fun fixedUnequal(left: Exp, right: Exp, pos: Position = Position.NoPosition): Exp =
            Exp.FuncApp(unequalName, listOf(left, right), Type.Bool, pos)
    }

    private val referenceTypes = linkedSetOf<Exp>(
        RuntimeTypeDomain.intType(), RuntimeTypeDomain.longType(), RuntimeTypeDomain.shortType(),
        RuntimeTypeDomain.byteType(), RuntimeTypeDomain.boolType(), RuntimeTypeDomain.charType(),
        RuntimeTypeDomain.stringType(), RuntimeTypeDomain.unitType(),
    )
    private val classes = linkedMapOf<Exp, ClassEquality>()

    /** Registers [type], on whose values `==` is reference equality. */
    fun registerReference(type: Exp) {
        referenceTypes += type
    }

    fun registerClass(equality: ClassEquality) {
        classes[equality.type] = equality
    }

    fun functions(): List<Function> = listOf(
        FunctionBuilder.build(fixedName) {
            val value = argument(Type.Ref)
            returns(Type.Bool)
            body {
                (referenceTypes + classes.keys).fold<Exp, Exp>(value eq RuntimeTypeDomain.nullValue()) { acc, type ->
                    acc or (value isOf type)
                }
            }
        },
        FunctionBuilder.build(unequalName) {
            val left = argument(Type.Ref)
            val right = argument(Type.Ref)
            returns(Type.Bool)
            body {
                val equal = classes.values.fold<ClassEquality, Exp>(left eq right) { acc, equality -> acc or equal(equality, left, right) }
                hasFixedEquality(left) and hasFixedEquality(right) and Exp.Not(equal)
            }
        },
    )

    private fun equal(equality: ClassEquality, left: Exp, right: Exp): Exp {
        val sameClass = (left isOf equality.type) and (right isOf equality.type)
        return when (equality) {
            is DeclaredEquality ->
                sameClass and RuntimeTypeDomain.boolInjection.fromRef(Exp.FuncApp(equality.equals, listOf(left, right), Type.Ref))
            is StructuralEquality -> equality.components.fold(sameClass) { acc, component ->
                val l = Exp.FuncApp(component.getter, listOf(left), Type.Ref)
                val r = Exp.FuncApp(component.getter, listOf(right), Type.Ref)
                acc and (component.equality?.let { (l eq r) or equal(it, l, r) } ?: (l eq r))
            }
        }
    }
}
