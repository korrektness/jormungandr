package org.jetbrains.kotlin.formver.common

import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassLikeSymbol

/** A requirement on the declaration or use of a class with an owner mark or a token slot. */
enum class OwnerMarkRule {
    TOKEN_CLASS, MARK_PLACEMENT, MARK_DECLARATION, SEVERAL_MARKS, SLOT_DECLARATION, SEVERAL_SLOTS, CLASS, SUPERCLASS, CONSTRUCTION, STORAGE,
    MARK_ASSIGNMENT, UNIQUE_OBJECT, CONSTRUCTOR_REFERENCE,
}

/** The text of a failure of [this] requirement, where [spell] gives the name of a member. */
internal fun KotlinCondition.OwnerMark.message(spell: (FirCallableSymbol<*>) -> String): String {
    val name = when (val symbol = subject) {
        is FirCallableSymbol<*> -> "'${spell(symbol)}'"
        is FirClassLikeSymbol<*> -> "'${symbol.name}'"
        else -> error("An owner mark rule is about a property or a class")
    }
    return when (rule) {
        OwnerMarkRule.TOKEN_CLASS -> "@OwnerToken on $name, which is not a class whose objects have an identity."
        OwnerMarkRule.MARK_PLACEMENT -> "Owner mark $name is declared at top level or in an object, an enum or an interface."
        OwnerMarkRule.MARK_DECLARATION ->
            "Owner mark $name is not of an @OwnerToken class type, or is @Unique, late-initialized, delegated, volatile, synchronized, @Manual, an override or without default accessors."
        OwnerMarkRule.SEVERAL_MARKS -> "Class $name has several @OwnerMark properties."
        OwnerMarkRule.SLOT_DECLARATION ->
            "Token slot $name is nullable, late-initialized, volatile, synchronized, @Manual, an override or without default accessors."
        OwnerMarkRule.SEVERAL_SLOTS -> "Class $name has several token slots."
        OwnerMarkRule.CLASS ->
            "Class $name has an owner mark or a token slot, and is open, local, inner, a data class, a value class or @Manual."
        OwnerMarkRule.SUPERCLASS -> "Class $name has an owner mark or a token slot, and a superclass that may use the object before it is complete or declare its own state."
        OwnerMarkRule.CONSTRUCTION ->
            "Class $name has an owner mark or a token slot, and its construction uses 'this' for more than access to its stored properties."
        OwnerMarkRule.STORAGE ->
            "Property $name of a class with an owner mark is late-initialized, delegated, volatile, synchronized, @Manual, an override, a nullable @Unique array or without default accessors."
        OwnerMarkRule.MARK_ASSIGNMENT -> "Assignment to the @OwnerMark property $name."
        OwnerMarkRule.UNIQUE_OBJECT -> "Object of class $name, which has an owner mark or a token slot, declared unique."
        OwnerMarkRule.CONSTRUCTOR_REFERENCE -> "Reference to a constructor of class $name, which has an owner mark or a token slot."
    }
}
