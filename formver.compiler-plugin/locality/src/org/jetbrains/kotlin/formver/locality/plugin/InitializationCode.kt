/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.locality.plugin

import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.declarations.FirAnonymousInitializer
import org.jetbrains.kotlin.fir.declarations.FirClassLikeDeclaration
import org.jetbrains.kotlin.fir.declarations.FirConstructor
import org.jetbrains.kotlin.fir.declarations.FirDeclaration
import org.jetbrains.kotlin.fir.declarations.FirEnumEntry
import org.jetbrains.kotlin.fir.declarations.FirField
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.ControlFlowGraph
import org.jetbrains.kotlin.fir.resolve.dfa.controlFlowGraph

/** The kinds of code that a class or a file runs outside the body of a function or accessor. */
enum class InitializationKind {
    /** The initializer of a property of a class, an object or a file. */
    PROPERTY_INITIALIZER,

    /** The expression after `by` of a property, or the initializer of an explicit backing field. */
    PROPERTY_DELEGATE,

    /** The expression after `by` of a superinterface, which FIR stores as the initializer of a field. */
    INTERFACE_DELEGATE,

    /** The body of an `init` block. */
    INIT_BLOCK,

    /** The `super(...)` or `this(...)` call of a constructor, with its arguments. */
    CONSTRUCTOR_DELEGATION,

    /** The body of a constructor. */
    CONSTRUCTOR_BODY,

    /** The default value of a constructor parameter, which runs at each call that omits the argument. */
    DEFAULT_VALUE,

    /** The initializer of an enum entry, which constructs the entry when the enum class is first used. */
    ENUM_ENTRY,

    /** A declaration of a kind that this list does not know. The code is the declaration, which no analysis accepts. */
    UNKNOWN,
}

/** One piece of [code] of [kind] that [declaration] runs outside the body of a function or accessor. */
data class InitializationCode(val declaration: FirDeclaration, val kind: InitializationKind, val code: FirElement)

/**
 * Every piece of code that [this] member of a class or a file runs outside the body of a function or accessor, in the
 * order of the source.
 */
val FirDeclaration.initializationCode: List<InitializationCode>
    get() {
        fun piece(kind: InitializationKind, code: FirElement?) = code?.let { InitializationCode(this, kind, it) }
        return when (this) {
            is FirProperty -> listOfNotNull(
                piece(InitializationKind.PROPERTY_INITIALIZER, initializer), piece(InitializationKind.PROPERTY_DELEGATE, unconvertedInitializer),
            )
            is FirField -> listOfNotNull(piece(InitializationKind.INTERFACE_DELEGATE, initializer))
            is FirAnonymousInitializer -> listOfNotNull(piece(InitializationKind.INIT_BLOCK, body))
            is FirConstructor -> valueParameters.mapNotNull { piece(InitializationKind.DEFAULT_VALUE, it.defaultValue) } + listOfNotNull(
                piece(InitializationKind.CONSTRUCTOR_DELEGATION, delegatedConstructor), piece(InitializationKind.CONSTRUCTOR_BODY, body),
            )
            is FirEnumEntry -> listOfNotNull(piece(InitializationKind.ENUM_ENTRY, initializer))
            is FirFunction, is FirClassLikeDeclaration -> emptyList()
            else -> listOfNotNull(piece(InitializationKind.UNKNOWN, this))
        }
    }

/**
 * The pieces that initialize a member where it is declared: property initializers and delegates, superinterface delegates
 * and `init` blocks, and declarations of an unknown kind.
 */
val FirDeclaration.memberInitializers: List<FirElement>
    get() = initializationCode.filter {
        when (it.kind) {
            InitializationKind.PROPERTY_INITIALIZER, InitializationKind.PROPERTY_DELEGATE, InitializationKind.INTERFACE_DELEGATE,
            InitializationKind.INIT_BLOCK, InitializationKind.UNKNOWN -> true
            InitializationKind.CONSTRUCTOR_DELEGATION, InitializationKind.CONSTRUCTOR_BODY, InitializationKind.DEFAULT_VALUE,
            InitializationKind.ENUM_ENTRY -> false
        }
    }.map { it.code }

/** The control-flow graph of the initialization of [this] property, superinterface delegate or `init` block; `null` for another declaration. */
val FirDeclaration.initializationGraph: ControlFlowGraph?
    get() = when (this) {
        is FirProperty -> controlFlowGraphReference?.controlFlowGraph
        is FirField -> controlFlowGraphReference?.controlFlowGraph
        is FirAnonymousInitializer -> controlFlowGraphReference?.controlFlowGraph
        else -> null
    }
