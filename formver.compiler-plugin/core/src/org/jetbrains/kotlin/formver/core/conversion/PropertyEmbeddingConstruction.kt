/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.uniqueness.plugin.isFixed

import org.jetbrains.kotlin.fir.unwrapSubstitutionOverrides
import org.jetbrains.kotlin.fir.resolve.toClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.types.*
import org.jetbrains.kotlin.formver.common.externalSpecificationSymbol
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.core.*
import org.jetbrains.kotlin.formver.core.embeddings.callables.*
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.VariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.properties.*
import org.jetbrains.kotlin.formver.core.embeddings.types.*
import org.jetbrains.kotlin.formver.core.names.*
import org.jetbrains.kotlin.utils.addToStdlib.ifTrue

/**
 * This function embeds properties. Depending on the behavior of the property, it can be handled differently.
 *
 *
 * * Closed `val` (No Getter): Maps to a pure function. This can be done because the value cannot be changed.
 * * `@Pure val`: Maps to a pure function with the getter's body when present.
 * * Closed `val` (With Getter): Maps to an impure function for an unannotated custom getter.
 * * Closed `var`: Maps to a backing field. This value needs permissions and can be changed.
 * * Open `val` / `var`: Maps to an impure method. Abstracted because subclasses can override the behavior, introduce side effects, or turn a `val` into a `var`.
 * * Extension properties are handled like open properties.
 *
 * A property with context parameters calls its accessors. A property read through a type argument, or
 * inherited from a generic class, embeds as its original declaration, whose accessors state the declared type;
 * each read states the substituted type itself.
 */
internal fun ProgramConverter.buildPropertyEmbedding(symbol: FirPropertySymbol): PropertyEmbedding {
    val declared = symbol.unwrapSubstitutionOverrides()
    if (declared != symbol) return embedProperty(declared)
    val model = symbol.externalSpecificationSymbol(session)
    if (model != symbol) return embedProperty(model).also { trust.recordBinding(symbol) }
    trust.recordAccessorOptOuts(symbol)
    if (symbol.receiverParameterSymbol != null || symbol.dispatchReceiverType == null || symbol.contextParameterSymbols.isNotEmpty()) {
        return embedCallableProperty(symbol)
    } else {
        val name = symbol.embedMemberPropertyName(this)
        return typeResolver.getOrPutProperty(name) {
            // Check if the symbol should receive a special treatment
            with(typeResolver) {
                with(session) {
                    SpecialProperties.lookup(symbol)?.let { return@getOrPutProperty it }
                }
            }

            val classSymbol = symbol.dispatchReceiverType?.toClassSymbol(session)

            val regularClass = classSymbol as? FirRegularClassSymbol ?: throw SnaktInternalException(
                symbol.source, "Properties dispatch receiver is not a regular class"
            )

            val isDefaultProperty = isGuaranteedDefaultProperty(symbol)
            val isImmutable = symbol.isFixed(session)
            val isUnique = context(checkerContext) { symbol.isUnique() }

            val returnType = embedType(symbol.resolvedReturnType)

            val implementations = symbol.storedSealedImplementations(session)
            val (getter, setter) = when {
                implementations != null -> Pair(CustomGetter(
                    embedAccessorFunction(symbol, propertyGetterType(embedType(symbol.dispatchReceiverType!!), returnType), true) { args, result ->
                        sealedGetterFact(implementations, args.first(), result)
                    }), null
                )
                symbol.isMapEntryObserver(session) -> Pair(
                    CustomGetter(embedAccessorFunction(symbol, propertyGetterType(buildType { nullableAny() }, returnType), true)), null
                )
                symbol.isPure(session) && !isDefaultProperty -> {
                    val accessor = symbol.getterSymbol ?: error("Pure property has no getter")
                    val callable = embedAnyFunction(accessor) as NamedCallableEmbedding
                    Pair(CustomGetter(fullSignatures.getValue(callable.name) as NonInlineFunctionSignature), null)
                }

                isDefaultProperty && (!isImmutable || symbol.isManual(session)) -> {
                    // use a backing field
                    val field = embedBackingField(symbol, regularClass)
                    Pair(BackingFieldGetter(field), BackingFieldSetter(field))
                }

                isDefaultProperty -> {
                    // use pure function
                    val functionType = propertyGetterType(embedType(symbol.dispatchReceiverType!!), returnType)
                    val getter = embedAccessorFunction(symbol, functionType, defaultBehaviour = true) { args, result ->
                        immutableGetterFact(symbol, regularClass, args.first(), result)
                    }
                    Pair(
                        if (isUnique) UniqueValGetter(UniqueValStep(symbol, returnType, embedClass(regularClass), getter))
                        else CustomGetter(getter),
                        null,
                    )
                }

                else -> {
                    // The property could be overridden by anything, or has a custom getter/setter.
                    // use impure function
                    Pair(
                        CustomGetter(embedAccessorFunction(symbol, memberGetterType(), defaultBehaviour = false)),
                        symbol.isVar.ifTrue {
                            embedSetter(symbol, memberSetterType())
                        })
                }
            }

            return@getOrPutProperty PropertyEmbedding(
                getter, setter, isDefaultProperty, isUnique, isImmutable, returnType
            )

        }
    }
}

/**
 * Construct and register the field embedding for this property's backing field, if any exists.
 */
internal fun ProgramConverter.embedBackingField(
    symbol: FirPropertySymbol, classSymbol: FirRegularClassSymbol
): FieldEmbedding {
    val embedding = embedClass(classSymbol)
    val scopedName = symbol.memberCallableId.embedMemberBackingFieldName(scopePolicy(symbol, this))
    val backingField = UserFieldEmbedding(
        scopedName,
        embedType(symbol.resolvedReturnType),
        symbol,
        context(checkerContext) { symbol.isUnique() },
        embedding,
        isManual = symbol.isManual(session) && isGuaranteedDefaultProperty(symbol),
    )
    return backingField
}

private fun ProgramConverter.embedSetter(symbol: FirPropertySymbol, type: FunctionTypeEmbedding): CustomSetter =
    customSetter(symbol, session) { embedAccessorFunction(symbol, type, defaultBehaviour = false) }

/** [resultFact] states a fact over the accessor's formal arguments and its result, when it states one. */
private fun ProgramConverter.embedAccessorFunction(
    symbol: FirPropertySymbol, functionType: FunctionTypeEmbedding, defaultBehaviour: Boolean,
    resultFact: (args: List<VariableEmbedding>, result: VariableEmbedding) -> ExpEmbedding? = { _, _ -> null },
): NonInlineFunctionSignature = with(this) {
    val name = if (functionType.paramTypes.isEmpty()) symbol.embedGetterName(this) else symbol.embedSetterName(this)
    val accessor = if (functionType.paramTypes.isEmpty()) symbol.getterSymbol else symbol.setterSymbol
    if (accessor != null && accessor.hasTypedHeader(session)) return@with accessor.typedHeader(name)
    functionType.toGenericAccessorSignature(defaultBehaviour).toNamedSignature(name)
        .also { trust.recordLibraryContract(symbol, it.signature) }
        .toNonInlineSignature(symbol = null).toCompleteSignature(symbol.source) {
            preconditions {
                args {
                    provenInvariants()
                }
            }
            postconditions {
                returns {
                    provenInvariants()
                }
                relation(resultFact)
                stdLib()
            }
        }
}.let { it.copy(signature = withAccessorThrowsCondition(symbol, it.signature.copy(accessedProperty = symbol))) }.also {
    fullSignatures.putIfAbsent(it.signature.name, it.signature)
    accessorReturnTargets.putIfAbsent(it.signature.name, it.returnTarget)
}.signature

/** A property read and written through calls of its accessors rather than through storage. */
private fun ProgramConverter.embedCallableProperty(symbol: FirPropertySymbol): PropertyEmbedding {
    if (symbol.isPure(session)) {
        val callable = embedAnyFunction(symbol.getterSymbol ?: error("Pure property has no getter")) as NamedCallableEmbedding
        return PropertyEmbedding(
            CustomGetter(fullSignatures.getValue(callable.name) as NonInlineFunctionSignature),
            setter = null, hasDefaultBehaviour = false, isUnique = false,
            isVal = symbol.isVal, type = embedType(symbol.resolvedReturnType),
        )
    }
    val (getterType, setterType) = callablePropertyTypes(symbol.receiverParameterSymbol != null, symbol.dispatchReceiverType != null)
    val getter = embedAccessorFunction(symbol, getterType, defaultBehaviour = false)
    val setter = symbol.isVar.ifTrue { embedSetter(symbol, setterType) }

    return PropertyEmbedding(
        CustomGetter(getter),
        setter,
        hasDefaultBehaviour = false,
        isUnique = false,
        isVal = symbol.isVal,
        type = embedType(symbol.resolvedReturnType)
    )
}
