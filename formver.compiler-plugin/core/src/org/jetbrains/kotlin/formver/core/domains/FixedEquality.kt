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

/** The `equals` and `hashCode` that a `@LawfulEquality` class declares, given by the pure functions [equals] and [hashCode]. */
data class DeclaredEquality(override val type: Exp, val equals: SymbolicName, val hashCode: SymbolicName) : ClassEquality

/** The `equals` of the boxed values of the floating-point type [type], which [EqualsRelationDomain] gives. */
data class FloatingEquality(override val type: Exp) : ClassEquality

/**
 * The generated `equals` of a data class, of the instances of runtime type [type]. Two instances are unequal when one of
 * [components], the `val`s that can be told apart, differs. Nothing is known about the other components.
 */
data class GeneratedEquality(val type: Exp, val components: List<Component>) {
    /** A component read by the function [getter]. */
    data class Component(val getter: SymbolicName, val difference: Difference)

    sealed interface Difference {
        /** Values that differ as references are unequal. */
        data object Reference : Difference
        data class Fixed(val equality: ClassEquality) : Difference
        data class Nested(val equality: GeneratedEquality) : Difference
    }
}

/**
 * The values whose `equals` is known and never changes: `null`, values compared by value, boxed floating-point values,
 * instances of classes with identity equality or `@LawfulEquality`, and instances of data classes over those other than
 * the floating-point values. The functions hold only for types that are built in here or registered, so neither is
 * provable for any other value.
 *
 * `knownUnequal` and `equalsItself` hold for more values: those of registered data classes whose other components may
 * have any `equals`.
 *
 * `lawfulEquals` is `==` on the values of a `@LawfulEquality` type parameter. It is an equivalence relation because it
 * compares the representatives that `equalityClass` gives, and it agrees with the `equals` of each registered type.
 * `lawfulHash` is `hashCode` on these values. It depends only on the representative, so equal values share it, and it agrees
 * with the `hashCode` of each registered `@LawfulEquality` class.
 */
class FixedEquality {
    companion object {
        private val fixedName = DomainAssociatedFuncName("hasFixedEquality")
        private val unequalName = DomainAssociatedFuncName("fixedUnequal")
        private val knownUnequalName = DomainAssociatedFuncName("knownUnequal")
        private val equalsItselfName = DomainAssociatedFuncName("equalsItself")

        private val lawfulName = DomainAssociatedFuncName("lawfulEquals")
        private val equalityClassName = DomainAssociatedFuncName("equalityClass")
        private val lawfulHashName = DomainAssociatedFuncName("lawfulHash")
        private val classHashName = DomainAssociatedFuncName("equalityClassHash")

        val names: Set<SymbolicName> = setOf(
            fixedName, unequalName, knownUnequalName, equalsItselfName, lawfulName, equalityClassName, lawfulHashName, classHashName,
        )

        fun hasFixedEquality(value: Exp, pos: Position = Position.NoPosition): Exp =
            Exp.FuncApp(fixedName, listOf(value), Type.Bool, pos)

        /** Both values have fixed equality and `left == right` is false. */
        fun fixedUnequal(left: Exp, right: Exp, pos: Position = Position.NoPosition): Exp =
            Exp.FuncApp(unequalName, listOf(left, right), Type.Bool, pos)

        /** `left == right` is false, whichever other components of the values are equal. */
        fun knownUnequal(left: Exp, right: Exp, pos: Position = Position.NoPosition): Exp =
            Exp.FuncApp(knownUnequalName, listOf(left, right), Type.Bool, pos)

        /** `value == value` is true. */
        fun equalsItself(value: Exp, pos: Position = Position.NoPosition): Exp =
            Exp.FuncApp(equalsItselfName, listOf(value), Type.Bool, pos)

        /** `left == right` for values of a `@LawfulEquality` type parameter. */
        fun lawfulEquals(left: Exp, right: Exp, pos: Position = Position.NoPosition): Exp =
            Exp.FuncApp(lawfulName, listOf(left, right), Type.Bool, pos)

        /** `value.hashCode()`, a boxed `Int`, for a value of a `@LawfulEquality` type parameter. */
        fun lawfulHash(value: Exp, pos: Position = Position.NoPosition): Exp =
            Exp.FuncApp(lawfulHashName, listOf(value), Type.Ref, pos)

        /** The representative of the values equal to [value]. */
        private fun equalityClass(value: Exp): Exp = Exp.FuncApp(equalityClassName, listOf(value), Type.Ref)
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

    private val generated = linkedMapOf<Exp, GeneratedEquality>()

    fun registerGenerated(equality: GeneratedEquality) {
        generated[equality.type] = equality
    }

    private val generatedFamilies = linkedSetOf<Exp>()

    /** Registers the sealed class of runtime type [type], every instance of which has a registered generated `equals`. */
    fun registerGeneratedFamily(type: Exp) {
        generatedFamilies += type
    }

    private fun isGenerated(value: Exp): Exp =
        (generated.keys + generatedFamilies).fold<Exp, Exp>(Exp.BoolLit(false)) { acc, type -> acc or (value isOf type) }

    /** The functions, given the function that stands for `hashCode` on values compared by reference, if the program has it. */
    fun functions(referenceHash: Function?): List<Function> = listOf(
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
        FunctionBuilder.build(knownUnequalName) {
            val left = argument(Type.Ref)
            val right = argument(Type.Ref)
            returns(Type.Bool)
            body {
                val differ = generated.values.fold<GeneratedEquality, Exp>(isGenerated(left) and isGenerated(right)) { acc, equality ->
                    acc and (((left isOf equality.type) and (right isOf equality.type)) implies differs(equality, left, right))
                }
                fixedUnequal(left, right) or differ
            }
        },
        FunctionBuilder.build(equalsItselfName) {
            val value = argument(Type.Ref)
            returns(Type.Bool)
            body { hasFixedEquality(value) or isGenerated(value) }
        },
        FunctionBuilder.build(equalityClassName) {
            val value = argument(Type.Ref)
            val representative = returns(Type.Ref)
            val nullValue = RuntimeTypeDomain.nullValue()
            postcondition(RuntimeTypeDomain.typeOf(representative) eq RuntimeTypeDomain.typeOf(value))
            postcondition((representative eq nullValue) eq (value eq nullValue))
            postcondition(referenceTypes.map { value isOf it }.reduce { left, right -> left or right } implies (representative eq value))
        },
        FunctionBuilder.build(lawfulName) {
            val left = argument(Type.Ref)
            val right = argument(Type.Ref)
            val equal = returns(Type.Bool)
            postcondition(equal eq (equalityClass(left) eq equalityClass(right)))
            classes.values.forEach { postcondition((left isOf it.type) implies (equal eq equal(it, left, right))) }
        },
        FunctionBuilder.build(classHashName) {
            argument(Type.Ref)
            val hash = returns(Type.Ref)
            postcondition(hash isOf RuntimeTypeDomain.intType())
        },
        FunctionBuilder.build(lawfulHashName) {
            val value = argument(Type.Ref)
            val hash = returns(Type.Ref)
            val isNull = value eq RuntimeTypeDomain.nullValue()
            postcondition(hash isOf RuntimeTypeDomain.intType())
            postcondition(hash eq Exp.FuncApp(classHashName, listOf(equalityClass(value)), Type.Ref))
            postcondition(isNull implies (hash eq RuntimeTypeDomain.intInjection.toRef(Exp.IntLit(0))))
            referenceHash?.let { function ->
                val byReference = referenceTypes.fold<Exp, Exp>(isNull) { acc, type -> acc or (value isOf type) }
                postcondition(byReference implies (hash eq Exp.FuncApp(function.name, listOf(value), Type.Ref)))
            }
            classes.values.filterIsInstance<DeclaredEquality>().forEach {
                postcondition((value isOf it.type) implies (hash eq Exp.FuncApp(it.hashCode, listOf(value), Type.Ref)))
            }
        },
    )

    private fun equal(equality: ClassEquality, left: Exp, right: Exp): Exp {
        val sameClass = (left isOf equality.type) and (right isOf equality.type)
        return when (equality) {
            is FloatingEquality -> ((left isOf equality.type) or (right isOf equality.type)) and EqualsRelationDomain.relation(left, right)
            is DeclaredEquality ->
                sameClass and RuntimeTypeDomain.boolInjection.fromRef(Exp.FuncApp(equality.equals, listOf(left, right), Type.Ref))
            is StructuralEquality -> equality.components.fold(sameClass) { acc, component ->
                val l = Exp.FuncApp(component.getter, listOf(left), Type.Ref)
                val r = Exp.FuncApp(component.getter, listOf(right), Type.Ref)
                acc and (component.equality?.let { (l eq r) or equal(it, l, r) } ?: (l eq r))
            }
        }
    }

    /** Whether a component tells [left] and [right], instances of the class of [equality], apart. */
    private fun differs(equality: GeneratedEquality, left: Exp, right: Exp): Exp =
        equality.components.fold<GeneratedEquality.Component, Exp>(Exp.BoolLit(false)) { acc, component ->
            val l = Exp.FuncApp(component.getter, listOf(left), Type.Ref)
            val r = Exp.FuncApp(component.getter, listOf(right), Type.Ref)
            acc or when (val difference = component.difference) {
                GeneratedEquality.Difference.Reference -> l ne r
                is GeneratedEquality.Difference.Fixed -> Exp.Not((l eq r) or equal(difference.equality, l, r))
                is GeneratedEquality.Difference.Nested -> {
                    val type = difference.equality.type
                    val both = (l isOf type) and (r isOf type)
                    ((l isOf type) ne (r isOf type)) or (both and differs(difference.equality, l, r))
                }
            }
        }
}
