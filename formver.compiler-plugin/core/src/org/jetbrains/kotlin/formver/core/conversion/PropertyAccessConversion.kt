/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.declarations.utils.isFinal
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.expressions.*
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.*
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.properties.BackingFieldGetter
import org.jetbrains.kotlin.formver.core.embeddings.properties.CustomGetter
import org.jetbrains.kotlin.formver.core.embeddings.properties.BackingFieldSetter
import org.jetbrains.kotlin.formver.core.embeddings.properties.ClassPropertyAccess
import org.jetbrains.kotlin.formver.core.embeddings.properties.AccessorCallPropertyAccess
import org.jetbrains.kotlin.formver.core.embeddings.properties.PropertyAccessEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.properties.PropertyEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.properties.asPropertyAccess
import org.jetbrains.kotlin.formver.uniqueness.plugin.isCustom
import org.jetbrains.kotlin.formver.core.linearization.*
import org.jetbrains.kotlin.utils.addToStdlib.ifTrue
import org.jetbrains.kotlin.utils.filterIsInstanceAnd

val FirIntersectionOverridePropertySymbol.propertyIntersections
    get() = intersections.filterIsInstanceAnd<FirPropertySymbol> { it.isVal == isVal }

/**
 * Tries to find final property symbol actually declared in some class instead of
 * (potentially) fake property symbol.
 * Note that if some property is found it is fixed since
 * 1. there can't be two non-abstract properties which don't subsume each other
 * in the hierarchy (kotlin disallows that) and final properties can't be abstract;
 * 2. final property can't subsume other final property as that means final property
 * is overridden.
 * //TODO: decide if we leave this lookup or consider it unsafe.
 */
fun FirPropertySymbol.findFinalParentProperty(): FirPropertySymbol? =
    if (this !is FirIntersectionOverridePropertySymbol)
        (isFinal && !isCustom).ifTrue { this }
    else propertyIntersections.firstNotNullOfOrNull { it.findFinalParentProperty() }


private fun StmtConversionContext.accessorArguments(
    access: FirPropertyAccessExpression, symbol: FirPropertySymbol,
    convertOperand: StmtConversionContext.(FirExpression, ConeKotlinType?) -> ExpEmbedding,
): List<ExpEmbedding> {
    check(access.contextArguments.size == symbol.contextParameterSymbols.size) {
        "Property ${symbol.callableId} takes ${symbol.contextParameterSymbols.size} context arguments, got ${access.contextArguments.size}"
    }
    return listOfNotNull(
        access.dispatchReceiver?.let { convertOperand(it, symbol.dispatchReceiverType) },
        access.extensionReceiver?.let { convertOperand(it, symbol.resolvedReceiverType) },
    ) + access.contextArguments.zip(symbol.contextParameterSymbols) { argument, parameter ->
        convertOperand(argument, parameter.resolvedReturnType)
    }
}

/** The capture or the constructor parameter that [access] stands for in the code being converted. */
private fun StmtConversionContext.substitutedAccess(access: FirPropertyAccessExpression): PropertyAccessEmbedding? =
    access.calleeReference.symbol?.let { capturedAccess(it) }
        ?: constructorParameterReadBy(access)?.let { embedParameter(it).asPropertyAccess() }

/**
 * This is a key function when looking up properties.
 * It translates a kotlin `receiver.field` expression to an `ExpEmbedding`.
 *
 * Note that in FIR this `field` may be represented as `FirIntersectionOverridePropertySymbol`
 * which is necessary when the property could hypothetically inherit from multiple sources.
 * However, we don't register such symbols in the context when traversing the class.
 * Hence, some advanced logic is needed here.
 *
 * First, we try to find an actual backing field somewhere in the parents of the field with a
 * dfs-like algorithm on `FirIntersectionOverridePropertySymbol`s (it also should be final).
 *
 * If final backing field is not found, we lazily create a getter/setter pair for this
 * `FirIntersectionOverrideProperty`.
 *
 * An explicit receiver is converted by [convertReceiver] where Kotlin expects the type the property declares for it.
 */
fun StmtConversionContext.embedPropertyAccess(
    accessExpression: FirPropertyAccessExpression,
    accessElement: FirElement = accessExpression,
    convertReceiver: StmtConversionContext.(FirExpression, ConeKotlinType?) -> ExpEmbedding = { receiver, expected ->
        evaluateNext(operand(receiver, expected))
    },
): PropertyAccessEmbedding {
    substitutedAccess(accessExpression)?.let {
        executionAudit.evaluate(accessExpression.dispatchReceiver)
        return it
    }
    return when (val calleeSymbol = accessExpression.calleeReference.symbol) {
        is FirValueParameterSymbol -> embedParameter(calleeSymbol).asPropertyAccess()
        is FirEnumEntrySymbol -> embedEnumEntry(calleeSymbol).asPropertyAccess()
        is FirPropertySymbol -> {
            val type = embedType(accessExpression.resolvedType)
            when {
                calleeSymbol.contextParameterSymbols.isNotEmpty() ||
                        accessExpression.dispatchReceiver != null && accessExpression.extensionReceiver != null -> {
                    val arguments = accessorArguments(accessExpression, calleeSymbol, convertReceiver)
                    val property = embedProperty(calleeSymbol)
                    val receivers = listOfNotNull(accessExpression.dispatchReceiver, accessExpression.extensionReceiver)
                    AccessorCallPropertyAccess(
                        arguments, property, type, calleeSymbol.accessEffect(session),
                        ownedArguments((property.getter as CustomGetter).getterMethod, accessElement, receivers + accessExpression.contextArguments),
                    )
                }

                accessExpression.dispatchReceiver != null -> {
                    val property = calleeSymbol.findFinalParentProperty()?.let {
                        embedProperty(it)
                    } ?: embedProperty(calleeSymbol)
                    val receiver = accessExpression.dispatchReceiver!!
                    val field = (property.getter as? BackingFieldGetter)?.field?.takeUnless { it.isLibraryState }
                    val constructing = constructionReceiver as? VariableEmbedding
                    val hasConstructionStorage = field != null || property.hasDefaultBehaviour && property.isVal
                    val uncast = receiver.withoutCasts()
                    val converted = if (constructing != null && hasConstructionStorage && uncast is FirThisReceiverExpression)
                        evaluateNext(CallOperand(receiver, convertConstructionStorageReceiver(receiver)))
                    else convertReceiver(receiver, calleeSymbol.dispatchReceiverType)
                    val usesConstructionStorage = hasConstructionStorage && constructionPhases?.phaseTwoBefore(accessElement) != true
                    val access = ClassPropertyAccess(
                        converted, property, type, ownsFor(accessElement, receiver, property),
                        sharedAccess(accessElement, receiver, property, calleeSymbol),
                        storedRead(accessElement, receiver, property, calleeSymbol),
                    )
                    if (constructing != null && converted.ignoringCastsAndMetaNodes() == constructing && usesConstructionStorage) {
                        object : PropertyAccessEmbedding {
                            override fun getValue(ctx: StmtConversionContext): ExpEmbedding = when {
                                field == null -> property.getter!!.getValue(converted, ctx.typeResolver, receiverOwned = true)
                                constructionShared -> access.getValue(ctx)
                                else -> PrimitiveFieldAccess(converted, field)
                            }
                            override fun setValue(value: ExpEmbedding, ctx: StmtConversionContext): ExpEmbedding =
                                constructionStore(constructing, property, value, ctx::storeUses)
                        }
                    } else access
                }

                accessExpression.extensionReceiver != null -> {
                    val property = embedProperty(calleeSymbol)
                    val receiver = accessExpression.extensionReceiver!!
                    val converted = convertReceiver(receiver, calleeSymbol.resolvedReceiverType)
                    ClassPropertyAccess(converted, property, type, ownsFor(accessElement, receiver, property),
                        sharedAccess(accessElement, receiver, property, calleeSymbol))
                }

                else -> topLevelAccess(calleeSymbol, accessExpression.source) ?: embedLocalProperty(calleeSymbol).let { variable ->
                    sharedLocalFlag(calleeSymbol)?.let { SharedLocalAccess(variable, it) } ?: variable
                }
            }.withThreadEffect(calleeSymbol, this)
        }

        is FirBackingFieldSymbol -> {
            if (calleeSymbol.propertySymbol.dispatchReceiverType == null) {
                throw UnsupportedFeatureException(accessExpression.source, "the backing field of a top-level property")
            }
            executionAudit.evaluate(accessExpression.dispatchReceiver)
            val field = embedBackingField(calleeSymbol.propertySymbol)
            val property = PropertyEmbedding(
                BackingFieldGetter(field), BackingFieldSetter(field), hasDefaultBehaviour = true,
                isUnique = field.isUnique, isVal = calleeSymbol.propertySymbol.isVal, type = field.type,
            )
            val receiver = resolveAccessorReceiver(calleeSymbol.propertySymbol)
                ?: calleeSymbol.propertySymbol.getContainingClassSymbol()?.let(::capturedAccess)?.getValue(this)
                ?: throw UnsupportedFeatureException(accessExpression.source, "`field` in a function or class nested in its accessor")
            ClassPropertyAccess(receiver, property, embedType(calleeSymbol.resolvedReturnType),
                sharedAccess = sharedBackingFieldAccess(calleeSymbol.propertySymbol, field))
        }

        is FirDelegateFieldSymbol -> delegateAccess(accessExpression, calleeSymbol)

        is FirFieldSymbol -> javaFieldAccess(accessExpression, calleeSymbol, convertReceiver)

        else ->
            error("Property access symbol $calleeSymbol has unsupported type.")
    }
}
