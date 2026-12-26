/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.uniqueness.plugin

import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.declarations.FirCallableDeclaration
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.FirField
import org.jetbrains.kotlin.fir.declarations.utils.isOverride
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.name.StandardClassIds

/** The packages whose constructors are assumed to run no code of the program other than members of their arguments and overrides. */
val runtimePackages: Set<FqName> = listOf("kotlin", "kotlin.collections", "java.lang", "java.util").map(::FqName).toSet()

/** The abstract collection classes of the standard library, whose constructors are assumed not to use `this`. */
val abstractCollections: Set<ClassId> = listOf("Collection", "List", "Set", "Map")
    .flatMap { listOf("Abstract$it", "AbstractMutable$it") }.map { ClassId.topLevel(FqName("kotlin.collections.$it")) }.toSet()

/** The library classes whose constructors are assumed to throw nothing and to use `this` only to store their arguments. */
val plainSuperclasses: Set<ClassId> = abstractCollections + StandardClassIds.Any + StandardClassIds.Enum

private val throwableClassIds = setOf(StandardClassIds.Throwable, ClassId.topLevel(FqName("java.lang.Throwable")))
private val FILL_IN_STACK_TRACE = Name.identifier("fillInStackTrace")

private fun FirClassSymbol<*>.superclass(session: FirSession): FirRegularClassSymbol? =
    resolvedSuperTypes.firstNotNullOfOrNull { type -> type.toRegularClassSymbol(session)?.takeIf { it.classKind != ClassKind.INTERFACE } }

/** Whether [this] class is `Throwable` or a subclass of it. */
fun FirRegularClassSymbol.isThrowableClass(session: FirSession): Boolean =
    generateSequence(this) { it.superclass(session) }.any { it.classId in throwableClassIds }

/** The source classes from [this] class up to its first superclass that is not in the source. */
private fun FirClassSymbol<*>.sourceClasses(session: FirSession): Sequence<FirClassSymbol<*>> =
    generateSequence(this) { it.superclass(session) }.takeWhile { it.origin == FirDeclarationOrigin.Source }

/**
 * Whether a constructor of the library class [this] may use the object of the source class [constructed] that it initializes: it
 * may call an override on it, or pass it to other code. A `Throwable` of the [runtimePackages] calls only `fillInStackTrace`. A
 * superinterface delegate may implement any member.
 */
@OptIn(SymbolInternals::class, DirectDeclarationsAccess::class)
fun FirRegularClassSymbol.constructorMayUse(constructed: FirClassSymbol<*>, session: FirSession): Boolean {
    if (classId in plainSuperclasses) return false
    if (classId.packageFqName !in runtimePackages) return true
    val throwable = isThrowableClass(session)
    return constructed.sourceClasses(session).flatMap { it.fir.declarations }.any { member ->
        member is FirField || member is FirCallableDeclaration && member.isOverride &&
            (!throwable || member.symbol.name == FILL_IN_STACK_TRACE)
    }
}

/** Whether the constructor of the library superclass of the source class [this], if it has one, may use the object that it initializes. */
fun FirClassSymbol<*>.librarySuperclassMayUseThis(session: FirSession): Boolean {
    val library = sourceClasses(session).lastOrNull()?.superclass(session) ?: return false
    return library.constructorMayUse(this, session)
}
