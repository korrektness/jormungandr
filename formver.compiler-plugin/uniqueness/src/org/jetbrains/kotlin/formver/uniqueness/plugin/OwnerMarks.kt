/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.uniqueness.plugin

import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.declarations.hasAnnotation
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.fir.unwrapUseSiteSubstitutionOverrides
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name

private val formverPackage = FqName("org.jetbrains.kotlin.formver.plugin")
private val ownerTokenId = ClassId(formverPackage, Name.identifier("OwnerToken"))
private val ownerMarkId = ClassId(formverPackage, Name.identifier("OwnerMark"))

/** Whether [this] class is marked `@OwnerToken`. */
fun FirRegularClassSymbol.isOwnerToken(session: FirSession): Boolean = hasAnnotation(ownerTokenId, session)

/** Whether [this] is the type of an `@OwnerToken` class, nullable or not. */
fun ConeKotlinType.isOwnerTokenType(session: FirSession): Boolean = toRegularClassSymbol(session)?.isOwnerToken(session) == true

/** Whether [this] property is marked `@OwnerMark`. Its value never changes, even when it is a `var`. */
fun FirPropertySymbol.isOwnerMark(session: FirSession): Boolean =
    unwrapUseSiteSubstitutionOverrides().unwrapFakeOverrides().hasAnnotation(ownerMarkId, session)

/** Whether verified code never assigns [this] property of an existing object: it is a `val` or an owner mark. */
fun FirPropertySymbol.isFixed(session: FirSession): Boolean = isVal || isOwnerMark(session)

/** Whether [this] property is a token slot: a `@Unique var` of a class whose type is an `@OwnerToken` class. */
fun FirPropertySymbol.isTokenSlot(session: FirSession): Boolean {
    val slot = unwrapUseSiteSubstitutionOverrides().unwrapFakeOverrides()
    return slot.isVar && !slot.isLocal && slot.getContainingClassSymbol() is FirRegularClassSymbol &&
        slot.resolvedReturnType.scopeUniqueness == Uniqueness.Unique && slot.resolvedReturnType.isOwnerTokenType(session)
}

/** The properties that [this] class declares. */
@OptIn(DirectDeclarationsAccess::class)
val FirRegularClassSymbol.declaredProperties: List<FirPropertySymbol>
    get() = declarationSymbols.filterIsInstance<FirPropertySymbol>()

/** Whether [this] class declares an `@OwnerMark` property. */
fun FirRegularClassSymbol.isMarked(session: FirSession): Boolean =
    classKind == ClassKind.CLASS && declaredProperties.any { it.isOwnerMark(session) }

/** Whether no function owns an object of [this] class: the class has an owner mark or a token slot. */
fun FirRegularClassSymbol.isAlwaysShared(session: FirSession): Boolean =
    classKind == ClassKind.CLASS && declaredProperties.any { it.isOwnerMark(session) || it.isTokenSlot(session) }

/** Whether the object that [this] constructor returns is shared because its class [isAlwaysShared]. */
fun FirConstructorSymbol.constructsAlwaysShared(session: FirSession): Boolean =
    resolvedReturnType.toRegularClassSymbol(session)?.isAlwaysShared(session) == true
