/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.names

import org.jetbrains.kotlin.formver.viper.AnyName
import org.jetbrains.kotlin.formver.viper.CandidateName
import org.jetbrains.kotlin.formver.viper.SymbolicName

/* This file contains mangled names for constructs introduced during the conversion to Viper.
 *
 * See the NameEmbeddings file for guidelines on good name choices.
 */


sealed interface FreshName : SymbolicName {
    override val nameType: NameType
}

sealed interface NumberedName : FreshName {
    val n: Int
}

/**
 * Marker interface for names which describe a variable.
 */
sealed interface NameTypeIsVariable : FreshName {
    override val nameType
        get() = NameType.Base.Variable
}

/**
 * Representation for names not present in the original source,
 * e.g. storage for the result of subexpressions.
 */
data class AnonymousName(override val n: Int) : NumberedName, NameTypeIsVariable {
    override val inViper: Boolean = true

    override val candidates: List<CandidateName> = nameWithPrefixAndSuffixCandidates("anon", nameType, n.toString())

    override val children: List<AnyName> = listOf(nameType)
}

data class AnonymousBuiltinName(override val n: Int) : NumberedName, NameTypeIsVariable {
    override val inViper: Boolean = true

    override val candidates: List<CandidateName> = buildCandidates {
        candidate {
            +"anon"
        }
        candidate {
            +"anon"
            +"builtin"
        }
        candidate {
            +"anon"
            +"builtin"
            +(if (n < 0) "neg${-n.toLong()}" else n.toString())
        }
    }

    override val children: List<AnyName> = listOf(nameType)
}


/** The operand a bitwise operation binds with `let`; [n] is the binding's nesting depth. */
data class BitwiseOperandName(override val n: Int) : NumberedName, NameTypeIsVariable {
    override val inViper: Boolean = true

    override val candidates: List<CandidateName> = nameWithPrefixAndSuffixCandidates("bits", nameType, n.toString())

    override val children: List<AnyName> = listOf(nameType)
}

/**
 * If you need the name for the return value of a function, use [FunctionResultVariableName] instead.
 */
data class ReturnVariableName(override val n: Int) : NumberedName, NameTypeIsVariable {
    override val inViper: Boolean = true

    override val candidates: List<CandidateName> = nameWithPrefixAndSuffixCandidates("ret", nameType, n.toString())

    override val children: List<AnyName> = listOf(nameType)
}


data object DispatchReceiverName : FreshName, NameTypeIsVariable {
    override val inViper: Boolean = true

    override val candidates: List<CandidateName> = nameWithPrefixCandidates("this", nameType)

    override val children: List<AnyName> = listOf(nameType)
}

/** The object that a member generated for a `by` clause calls. */
data object DelegateName : FreshName, NameTypeIsVariable {
    override val inViper: Boolean = true

    override val candidates: List<CandidateName> = nameWithPrefixCandidates("delegate", nameType)

    override val children: List<AnyName> = listOf(nameType)
}

data object ExtensionReceiverName : FreshName, NameTypeIsVariable {
    override val inViper: Boolean = true

    override val candidates: List<CandidateName> = buildCandidates {
        val shortName = "this"
        val longName = listOf("this", "extension")
        candidate {
            +shortName
        }
        candidate {
            +nameType
            +shortName
        }
        candidate {
            +nameType
            +longName
        }
    }

    override val children: List<AnyName> = listOf(nameType)
}

data class SpecialFieldName(val name: String) : FreshName {
    override val nameType: NameType = NameType.Member.Property
    override val inViper: Boolean = true

    override val candidates: List<CandidateName> = nameWithPrefixCandidates(name, nameType)

    override val children: List<AnyName> = listOf(nameType)
}

sealed class LabelName(val labelString: String) : NumberedName {
    override val nameType: NameType = NameType.Base.Label
    override val inViper: Boolean = true

    override val candidates: List<CandidateName>
        get() = nameWithPrefixAndSuffixCandidates(labelString, nameType, n.toString())

    override val children: List<AnyName> = listOf(nameType)
}

data class ReturnLabelName(override val n: Int) : LabelName("ret")
data class BreakLabelName(override val n: Int) : LabelName("break")
data class ContinueLabelName(override val n: Int) : LabelName("cont")
data class LoopHeadLabelName(override val n: Int) : LabelName("head")
data class LoopEntryLabelName(override val n: Int) : LabelName("entry")
data class CatchLabelName(override val n: Int) : LabelName("catch")
data class TryExitLabelName(override val n: Int) : LabelName("tryExit")
data class ExhaustionLabelName(override val n: Int) : LabelName("exhaustion")
data class CallStateLabelName(override val n: Int) : LabelName("call")
data class InlineEntryLabelName(override val n: Int) : LabelName("inlined")


data class DomainAssociatedFuncName(val name: String) : FreshName {
    override val nameType: NameType = NameType.Base.DomainFunction
    override val inViper: Boolean = true

    override val candidates: List<CandidateName> = nameWithPrefixCandidates(name, nameType)

    override val children: List<AnyName> = listOf(nameType)
}

/** The function that denotes the singleton instance of [objectClass]. */
data class ObjectInstanceName(val objectClass: SymbolicName) : FreshName {
    override val nameType: NameType = NameType.Base.Function
    override val inViper: Boolean = true
    override val candidates: List<CandidateName> = buildCandidates {
        candidate {
            +"instance"
            +objectClass
        }
    }
    override val children: List<AnyName> = listOf(nameType, objectClass)
}

/** The function standing for the [n]th distinct string literal of a program. */
data class StringLiteralName(override val n: Int) : NumberedName {
    override val nameType: NameType = NameType.Base.Function
    override val inViper: Boolean = true

    override val candidates: List<CandidateName> = nameWithPrefixAndSuffixCandidates("stringLit", nameType, n.toString())

    override val children: List<AnyName> = listOf(nameType)
}

/** The function standing for the [n]th distinct floating point operation of a program, which is a [kind]. */
data class FloatingOperationName(val kind: String, override val n: Int) : NumberedName {
    override val nameType: NameType = NameType.Base.Function
    override val inViper: Boolean = true

    override val candidates: List<CandidateName> = nameWithPrefixAndSuffixCandidates("floating_$kind", nameType, n.toString())

    override val children: List<AnyName> = listOf(nameType)
}

/** The function standing for the unmatched path of an exhaustive `when` of the [n]th distinct type of a program. */
data class UnmatchedWhenName(override val n: Int) : NumberedName {
    override val nameType: NameType = NameType.Base.Function
    override val inViper: Boolean = true

    override val candidates: List<CandidateName> = nameWithPrefixAndSuffixCandidates("unmatchedWhen", nameType, n.toString())

    override val children: List<AnyName> = listOf(nameType)
}

data class PlaceholderArgumentName(override val n: Int) : NumberedName, NameTypeIsVariable {
    override val inViper: Boolean = true

    override val candidates: List<CandidateName> = nameWithPrefixAndSuffixCandidates("arg", nameType, n.toString())

    override val children: List<AnyName> = listOf(nameType)
}

/** The parameter of a Viper function that holds the picture of its parameter [parameter]. */
data class PictureName(val parameter: SymbolicName) : FreshName, NameTypeIsVariable {
    override val inViper: Boolean = true

    override val candidates: List<CandidateName> = buildCandidates {
        candidate {
            +parameter
            +"picture"
        }
        candidate {
            +nameType
            +parameter
            +"picture"
        }
    }

    override val children: List<AnyName> = listOf(nameType, parameter)
}

/** The Viper function that says that every object of a picture tree satisfies its class laws. */
data object LawfulTreeName : FreshName {
    override val nameType: NameType = NameType.Base.Function
    override val inViper: Boolean = true
    override val candidates: List<CandidateName> = nameOnlyCandidates("lawfulTree")
    override val children: List<AnyName> = listOf(nameType)
}

/** The function of the domain of picture trees that gives its [role], such as `child`, for the stored property [property]. */
data class PictureTreeFunctionName(val role: String, val property: SymbolicName) : FreshName {
    override val nameType: NameType = NameType.Base.DomainFunction
    override val inViper: Boolean = false

    override val candidates: List<CandidateName> = buildCandidates {
        candidate {
            +role
            +property
        }
    }

    override val children: List<AnyName> = listOf(nameType, property)
}

/** The parameter of a Viper function that holds the contents of its array parameter [array]. */
data class ArrayContentsName(val array: SymbolicName) : FreshName, NameTypeIsVariable {
    override val inViper: Boolean = true

    override val candidates: List<CandidateName> = buildCandidates {
        candidate {
            +array
            +"contents"
        }
        candidate {
            +nameType
            +array
            +"contents"
        }
    }

    override val children: List<AnyName> = listOf(nameType, array)
}

data class DomainFuncParameterName(val name: String) : FreshName, NameTypeIsVariable {
    override val inViper: Boolean = true

    override val candidates: List<CandidateName> = nameWithPrefixCandidates(name, nameType)

    override val children: List<AnyName> = listOf(nameType)
}

data class SsaVariableName(override val n: Int, val baseName: SymbolicName) : NumberedName, NameTypeIsVariable {
    override val inViper: Boolean = true

    override val candidates: List<CandidateName> = buildCandidates {
        candidate {
            +baseName
        }
        candidate {
            +baseName
            +n.toString()
        }
        candidate {
            +nameType
            +baseName
            +n.toString()
        }
    }

    override val children: List<AnyName> = listOf(nameType, baseName)
}

/** The method that checks that an override refines the contract of the method named [overridden]. */
data class RefinementName(val overridden: SymbolicName) : FreshName {
    override val inViper: Boolean = true
    override val nameType: NameType = NameType.Base.Function

    override val candidates: List<CandidateName> = buildCandidates {
        candidate {
            +"refines"
            +overridden
        }
    }

    override val children: List<AnyName> = listOf(nameType, overridden)
}

/** The method that checks the specification of [subject], a callable or a unique predicate, for contradictions. */
data class VacuityProbeName(val subject: SymbolicName) : FreshName {
    override val inViper: Boolean = true
    override val nameType: NameType = NameType.Base.Function

    override val candidates: List<CandidateName> = buildCandidates {
        candidate {
            +"vacuity"
            +subject
        }
    }

    override val children: List<AnyName> = listOf(nameType, subject)
}

/** The Viper function giving the `throwsOnlyIf` condition of [subject], a function, at its arguments. */
data class ThrowsConditionName(val subject: SymbolicName) : FreshName {
    override val inViper: Boolean = true
    override val nameType: NameType = NameType.Base.Function

    override val candidates: List<CandidateName> = buildCandidates {
        candidate {
            +"throws"
            +subject
        }
    }

    override val children: List<AnyName> = listOf(nameType, subject)
}

/** The Viper function giving what [subject], a function reading an owned collection, gives for an immutable one. */
data class ImmutableTwinName(val subject: SymbolicName) : FreshName {
    override val inViper: Boolean = true
    override val nameType: NameType = NameType.Base.Function

    override val candidates: List<CandidateName> = buildCandidates {
        candidate {
            +"immutable"
            +subject
        }
    }

    override val children: List<AnyName> = listOf(nameType, subject)
}

/** The field holding the values of the property with backing field [field], declared in [owner], on every object. */
data class SharedColumnName(val owner: SymbolicName, val field: SymbolicName) : FreshName {
    override val inViper: Boolean = true
    override val nameType: NameType = NameType.Member.Property

    override val candidates: List<CandidateName> = buildCandidates {
        candidate {
            +"shared"
            +field
        }
        candidate {
            +"shared"
            +owner
            +field
        }
    }

    override val children: List<AnyName> = listOf(nameType, owner, field)
}

/** The field holding the set of the objects that some shared path has reached. */
data object SharedPublishedName : FreshName {
    override val inViper: Boolean = true
    override val nameType: NameType = NameType.Member.Property

    override val candidates: List<CandidateName> = buildCandidates {
        candidate {
            +"shared"
            +"published"
        }
        candidate {
            +"shared"
            +"published"
            +"objects"
        }
    }

    override val children: List<AnyName> = listOf(nameType)
}

/** The field holding the token slot of every object that has one. */
data object SharedTokenName : FreshName {
    override val inViper: Boolean = true
    override val nameType: NameType = NameType.Member.Property

    override val candidates: List<CandidateName> = buildCandidates {
        candidate {
            +"shared"
            +"token"
        }
        candidate {
            +"shared"
            +"token"
            +"slots"
        }
    }

    override val children: List<AnyName> = listOf(nameType)
}

/** The method whose precondition checks that a call of [callee] from [caller] decreases the caller's termination measure. */
data class TerminationCheckName(val caller: SymbolicName, val callee: SymbolicName) : FreshName {
    override val inViper: Boolean = true
    override val nameType: NameType = NameType.Base.Function

    override val candidates: List<CandidateName> = buildCandidates {
        candidate {
            +"decreases"
            +caller
            +callee
        }
    }

    override val children: List<AnyName> = listOf(nameType, caller, callee)
}

/** A member's proof-only signature in a runtime class's verification unit. */
data class InheritedMemberName(val member: SymbolicName, val role: String, val contract: SymbolicName) : FreshName {
    override val inViper: Boolean = true
    override val nameType: NameType = NameType.Base.Function
    override val candidates: List<CandidateName> = buildCandidates {
        candidate {
            +member
            +role
            +contract
        }
    }
    override val children: List<AnyName> = listOf(nameType, member, contract)
}

data class PredicateName(val name: String) : FreshName {
    override val inViper: Boolean = false
    override val nameType: NameType = NameType.Base.Predicate

    override val candidates: List<CandidateName> = nameOnlyCandidates(name)

    override val children: List<AnyName> = listOf(nameType)
}
