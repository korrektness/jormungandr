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
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.types.lowerBoundIfFlexible
import org.jetbrains.kotlin.name.FqName

/**
 * Whether a call of [this] constructor is known to write only new objects: construction of its class, and of the source classes above
 * it, only computes values, creates such objects and arrays, and stores them in the object under construction. An initializer that a
 * first use of a file, an object or an enum runs is not considered.
 */
internal fun FirConstructorSymbol.onlyInitializes(session: FirSession): Boolean = NewObjects(session).allows(this)

/**
 * The files, objects and enums in the source of a module, with that of the modules it depends on by `dependsOn`, whose initializers
 * are not known to write only new objects. A `changes` clause, and a caller that keeps shared facts at a constructor call, assume that
 * they do. A file is given by its path.
 */
class UncheckedInitializers(session: FirSession) : FirExtensionSessionComponent(session) {
    val names: List<String> by lazy {
        val sessions = listOf(session) + session.moduleData.allDependsOnDependencies.map { it.session }
        sessions.flatMap { it.sourceFiles() }.flatMap(::uncheckedIn)
    }

    @OptIn(DirectDeclarationsAccess::class)
    private fun uncheckedIn(file: FirFile): List<String> {
        val path = (file.sourceFile?.path ?: file.name).takeUnless { file.declarations.hasPlainInitialization(NewObjects(session).rules, null) }
        return listOfNotNull(path) + file.declarations.flatMap(::uncheckedIn)
    }

    @OptIn(DirectDeclarationsAccess::class)
    private fun uncheckedIn(declaration: FirDeclaration): List<String> {
        if (declaration !is FirRegularClass) return emptyList()
        val runsOnFirstUse = declaration.classKind == ClassKind.OBJECT || declaration.classKind == ClassKind.ENUM_CLASS
        val name = declaration.symbol.classId.asSingleFqName().asString()
            .takeIf { runsOnFirstUse && !declaration.symbol.hasPlainConstruction(NewObjects(session).rules) }
        return listOfNotNull(name) + declaration.declarations.flatMap(::uncheckedIn)
    }
}

val FirSession.uncheckedInitializers: UncheckedInitializers by FirSession.sessionComponentAccessor()

/** Decides which constructors write only new objects. */
private class NewObjects(private val session: FirSession) {
    private val visited = mutableSetOf<FirRegularClassSymbol>()

    val rules = ConstructionRules(session, createsArrays = true) { constructor, _ -> allows(constructor) }

    fun allows(constructor: FirConstructorSymbol): Boolean {
        val owner = constructor.resolvedReturnType.toRegularClassSymbol(session) ?: return false
        return when {
            owner.classId.packageFqName in runtimePackages ->
                constructor.valueParameterSymbols.all { it.resolvedReturnType.lowerBoundIfFlexible().isPlainValue }
            owner.origin != FirDeclarationOrigin.Source || owner.classKind != ClassKind.CLASS -> false
            else -> !visited.add(owner) || owner.hasPlainConstruction(rules)
        }
    }
}

private val runtimePackages = listOf("kotlin", "kotlin.collections", "java.lang", "java.util").map(::FqName).toSet()
