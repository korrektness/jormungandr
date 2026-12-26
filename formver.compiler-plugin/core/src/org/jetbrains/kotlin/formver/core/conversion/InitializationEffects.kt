/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.declarations.FirDeclaration
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.FirFile
import org.jetbrains.kotlin.fir.declarations.FirRegularClass
import org.jetbrains.kotlin.fir.extensions.FirExtensionSessionComponent
import org.jetbrains.kotlin.fir.moduleData
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.types.lowerBoundIfFlexible
import org.jetbrains.kotlin.formver.uniqueness.plugin.constructorMayUse
import org.jetbrains.kotlin.formver.uniqueness.plugin.runtimePackages

/**
 * Whether a call of [this] constructor is known to write only new objects: construction of its class, and of the source classes above
 * it, only computes values, creates such objects and arrays, and stores them in the object under construction. An initializer that a
 * first use of a file, an object or an enum runs is not considered.
 */
internal fun FirConstructorSymbol.onlyInitializes(session: FirSession): Boolean = NewObjects(session, raisesNothing = false).allows(this)

/**
 * The files, objects and enums in the source of a module, with that of the modules it depends on by `dependsOn`, whose initializers
 * are not known to write only new objects and to raise no exception. Every program assumes both of the initializers that a first use
 * runs. A file is given by its path.
 */
class UncheckedInitializers(session: FirSession) : FirExtensionSessionComponent(session) {
    val names: List<String> by lazy {
        val sessions = listOf(session) + session.moduleData.allDependsOnDependencies.map { it.session }
        sessions.flatMap { it.sourceFiles() }.flatMap(::uncheckedIn)
    }

    @OptIn(DirectDeclarationsAccess::class)
    private fun uncheckedIn(file: FirFile): List<String> {
        val path = (file.sourceFile?.path ?: file.name).takeUnless { file.declarations.hasPlainInitialization(NewObjects(session, raisesNothing = true).rules(null), null) }
        return listOfNotNull(path) + file.declarations.flatMap(::uncheckedIn)
    }

    @OptIn(DirectDeclarationsAccess::class)
    private fun uncheckedIn(declaration: FirDeclaration): List<String> {
        if (declaration !is FirRegularClass) return emptyList()
        val runsOnFirstUse = declaration.classKind == ClassKind.OBJECT || declaration.classKind == ClassKind.ENUM_CLASS
        val name = declaration.symbol.classId.asSingleFqName().asString()
            .takeIf { runsOnFirstUse && !declaration.symbol.hasPlainConstruction(NewObjects(session, raisesNothing = true).rules(declaration.symbol)) }
        return listOfNotNull(name) + declaration.declarations.flatMap(::uncheckedIn)
    }
}

val FirSession.uncheckedInitializers: UncheckedInitializers by FirSession.sessionComponentAccessor()

/**
 * Whether a call of the constructor [this] of a library class is known to run no code of the program. The call creates an object of that
 * class, or initializes an object of its source subclass [constructed].
 */
internal fun FirConstructorSymbol.runsNoProgramCode(constructed: FirClassSymbol<*>?, session: FirSession): Boolean {
    val owner = resolvedReturnType.toRegularClassSymbol(session) ?: return false
    return owner.classId.packageFqName in runtimePackages &&
        valueParameterSymbols.all { it.resolvedReturnType.lowerBoundIfFlexible().isPlainValue } &&
        (constructed == null || !owner.constructorMayUse(constructed, session))
}

/** Decides which constructors write only new objects and, with [raisesNothing], are also known to raise no exception. */
private class NewObjects(private val session: FirSession, private val raisesNothing: Boolean) {
    private val visited = mutableSetOf<Pair<FirRegularClassSymbol, FirRegularClassSymbol>>()

    /** The rules for code that constructs an object of the class [constructed], or for the initializers of a file when it is `null`. */
    fun rules(constructed: FirRegularClassSymbol?) = ConstructionRules(session, createsArrays = true, raisesNothing) { constructor, delegated ->
        allows(constructor, constructed.takeIf { delegated })
    }

    /** Decides on a call of [constructor] that creates an object, or that initializes one of its subclass [constructed]. */
    fun allows(constructor: FirConstructorSymbol, constructed: FirRegularClassSymbol? = null): Boolean {
        val owner = constructor.resolvedReturnType.toRegularClassSymbol(session) ?: return false
        if (owner.origin != FirDeclarationOrigin.Source) return constructor.runsNoProgramCode(constructed, session)
        val created = constructed ?: owner
        return owner.classKind == ClassKind.CLASS && (!visited.add(owner to created) || owner.hasPlainConstruction(rules(created)))
    }
}
