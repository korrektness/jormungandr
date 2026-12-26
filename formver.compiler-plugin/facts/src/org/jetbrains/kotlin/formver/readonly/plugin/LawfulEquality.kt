/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.readonly.plugin

import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.hasAnnotation
import org.jetbrains.kotlin.fir.declarations.utils.isActual
import org.jetbrains.kotlin.fir.declarations.utils.isExpect
import org.jetbrains.kotlin.fir.declarations.utils.isFinal
import org.jetbrains.kotlin.fir.declarations.utils.isInlineOrValue
import org.jetbrains.kotlin.fir.declarations.utils.isOverride
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirTypeParameterSymbol
import org.jetbrains.kotlin.fir.types.isNullableAny
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.fir.unwrapUseSiteSubstitutionOverrides
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.types.Variance
import org.jetbrains.kotlin.util.OperatorNameConventions
import org.jetbrains.kotlin.formver.common.externalSpecificationSymbol

private val lawfulEqualityId = ClassId(FqName("org.jetbrains.kotlin.formver.plugin"), Name.identifier("LawfulEquality"))

/** The overrides that a `@LawfulEquality` class declares. Both are pure and prove the equality laws. */
data class LawfulEquality(val equals: FirNamedFunctionSymbol, val hashCode: FirNamedFunctionSymbol)

fun FirRegularClassSymbol.isMarkedLawfulEquality(session: FirSession): Boolean = hasAnnotation(lawfulEqualityId, session)

/** Whether `@LawfulEquality` can apply to this class: a final source class of kind `class` that is not a value class. */
val FirRegularClassSymbol.canDeclareLawfulEquality: Boolean
    get() = origin == FirDeclarationOrigin.Source && classKind == ClassKind.CLASS && isFinal && !isExpect && !isInlineOrValue

/** The equality that this class declares lawful; `null` without a valid `@LawfulEquality`. */
@OptIn(DirectDeclarationsAccess::class)
fun FirRegularClassSymbol.lawfulEquality(session: FirSession): LawfulEquality? {
    if (!isMarkedLawfulEquality(session) || !canDeclareLawfulEquality) return null
    val overrides = declarationSymbols.filterIsInstance<FirNamedFunctionSymbol>()
    return LawfulEquality(
        overrides.firstOrNull { it.overridesEquals } ?: return null,
        overrides.firstOrNull { it.overridesHashCode } ?: return null,
    )
}

/** Whether this is the `equals` or `hashCode` of a [lawfulEquality]. */
fun FirBasedSymbol<*>.isLawfulEqualityMember(session: FirSession): Boolean {
    val member = (this as? FirNamedFunctionSymbol)?.unwrapFakeOverrides() ?: return false
    if (!member.overridesEquals && !member.overridesHashCode) return false
    return (member.getContainingClassSymbol() as? FirRegularClassSymbol)?.lawfulEquality(session) != null
}

private val FirNamedFunctionSymbol.overridesEquals: Boolean
    get() = isOverride && receiverParameterSymbol == null && name == OperatorNameConventions.EQUALS &&
            valueParameterSymbols.singleOrNull()?.resolvedReturnType?.isNullableAny == true

private val FirNamedFunctionSymbol.overridesHashCode: Boolean
    get() = isOverride && receiverParameterSymbol == null && name == OperatorNameConventions.HASH_CODE && valueParameterSymbols.isEmpty()

/** Whether this type parameter promises that its type arguments have known equality. */
fun FirTypeParameterSymbol.isLawfulEquality(session: FirSession): Boolean =
    isMarkedLawfulEquality(session) && when (val owner = containingDeclarationSymbol) {
        is FirNamedFunctionSymbol -> true
        is FirRegularClassSymbol -> owner.classKind == ClassKind.CLASS && owner.isFinal &&
            !owner.isExpect && !owner.isActual && !owner.isInlineOrValue && variance == Variance.INVARIANT
        else -> false
    }

fun FirTypeParameterSymbol.isMarkedLawfulEquality(session: FirSession): Boolean = hasAnnotation(lawfulEqualityId, session)

/** The indices of the type parameters of this function, or of its model, that are [isLawfulEquality]. */
fun FirFunctionSymbol<*>.lawfulTypeParameters(session: FirSession): List<Int> {
    if (this !is FirNamedFunctionSymbol || typeParameterSymbols.isEmpty()) return emptyList()
    val declaration = externalSpecificationSymbol(session).unwrapUseSiteSubstitutionOverrides().unwrapFakeOverrides()
    return declaration.typeParameterSymbols.indices.filter { declaration.typeParameterSymbols[it].isLawfulEquality(session) }
}
