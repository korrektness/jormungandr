/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.common

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.extensions.FirExtensionSessionComponent
import org.jetbrains.kotlin.fir.resolve.providers.firProvider
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassLikeSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertyAccessorSymbol
import java.nio.file.FileSystems
import java.nio.file.Path

/** The source files that match one of [patterns], glob patterns over whole paths; every file when there are none. */
class SelectedFiles(val patterns: List<String>) {
    private val matchers = patterns.map { it to FileSystems.getDefault().getPathMatcher("glob:$it") }

    operator fun contains(path: String): Boolean =
        matchers.isEmpty() || Path.of(path).let { file -> matchers.any { (_, matcher) -> matcher.matches(file) } }

    /** The patterns that match none of [paths]. */
    fun unmatchedPatterns(paths: List<String>): List<String> {
        val files = paths.map { Path.of(it) }
        return matchers.filter { (_, matcher) -> files.none(matcher::matches) }.map { it.first }
    }

    companion object {
        val ALL = SelectedFiles(emptyList())

        fun requireValidPattern(pattern: String) {
            require(pattern.isNotBlank()) { "A file pattern is blank." }
            FileSystems.getDefault().getPathMatcher("glob:$pattern")
        }
    }
}

/** Gives the declarations of a session the file selection of the compilation. */
class SelectedFilesComponent(session: FirSession, val files: SelectedFiles) : FirExtensionSessionComponent(session)

private val FirSession.selectedFilesComponent: SelectedFilesComponent? by FirSession.nullableSessionComponentAccessor()

/** Whether [this] is declared in a source file of the compilation that is not selected for verification. */
fun FirBasedSymbol<*>.isInUnselectedFile(session: FirSession): Boolean {
    val files = session.selectedFilesComponent?.files?.takeIf { it.patterns.isNotEmpty() } ?: return false
    if (origin !is FirDeclarationOrigin.Source) return false
    val provider = moduleData.session.firProvider
    val file = when (this) {
        is FirPropertyAccessorSymbol -> provider.getFirCallableContainerFile(propertySymbol)
        is FirCallableSymbol<*> -> provider.getFirCallableContainerFile(this)
        is FirClassLikeSymbol<*> -> provider.getFirClassifierContainerFileIfAny(this)
        else -> null
    }
    val path = file?.sourceFile?.path ?: return false
    return path !in files && !session.isExternalSpecificationFile(path)
}
