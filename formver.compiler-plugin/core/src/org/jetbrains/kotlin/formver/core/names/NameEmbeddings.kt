/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.names

import org.jetbrains.kotlin.fir.containingClassLookupTag
import org.jetbrains.kotlin.fir.symbols.impl.*
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.core.conversion.ClassPropertyPair
import org.jetbrains.kotlin.formver.core.conversion.ProgramConversionContext
import org.jetbrains.kotlin.formver.core.conversion.exportsContract
import org.jetbrains.kotlin.formver.core.conversion.PropertyKotlinName
import org.jetbrains.kotlin.formver.core.conversion.ScopeIndex
import org.jetbrains.kotlin.formver.core.embeddings.types.FunctionTypeEmbedding
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.name.SpecialNames

/* This file contains classes to mangle names present in the Kotlin source.
 *
 * Name components should be separated by dollar signs.
 * If there is a risk of collision, add a prefix.
 */

/** The callable id of [this], naming its class also when it is a member of a local class. */
val FirCallableSymbol<*>.memberCallableId: CallableId
    get() {
        val id = callableId!!
        if (id.classId != null) return id
        val owner = containingClassLookupTag()?.classId ?: return id
        return CallableId(owner, id.callableName)
    }

fun ClassId.embedLocalName(): ClassKotlinName = ClassKotlinName(relativeClassName)

fun ScopedNameBuilder.embedScope(id: CallableId) {
    packageScope(id.packageName)
    id.classId?.let { classScope(it.embedLocalName()) }
}

fun ScopeBuilder.embedScope(id: ClassId) {
    packageScope(id.packageFqName)
    classScope(id.embedLocalName())
}

fun ClassId.embedName(): ScopedName = buildName {
    packageScope(packageFqName)
    embedLocalName()
}

fun CallableId.embedExtensionGetterName(type: FunctionTypeEmbedding, declaration: DeclarationIdentity): ScopedName = buildName {
    embedScope(this@embedExtensionGetterName)
    ExtensionGetterKotlinName(callableName, type, declaration)
}

fun CallableId.embedExtensionSetterName(type: FunctionTypeEmbedding, declaration: DeclarationIdentity): ScopedName = buildName {
    embedScope(this@embedExtensionSetterName)
    ExtensionSetterKotlinName(callableName, type, declaration)
}

private fun CallableId.embedMemberPropertyScope(
    scopePolicy: MemberEmbeddingPolicy,
): NameScope {
    val id = classId ?: error("Embedding non-member property $callableName as a member.")
    return buildScope {
        when (scopePolicy) {
            MemberEmbeddingPolicy.METHOD -> {
                publicScope()
            }

            MemberEmbeddingPolicy.FUNCTION -> {
                embedScope(id)
            }

            MemberEmbeddingPolicy.BACKING_FIELD -> {
                fakeScope()
            }

            MemberEmbeddingPolicy.PRIVATE_BACKING_FIELD -> {
                embedScope(id)
                privateScope()
            }
        }
    }
}

fun CallableId.embedMemberPropertyNameBase(
    scopePolicy: MemberEmbeddingPolicy,
    action: (Name) -> KotlinName
): ScopedName {
    val scope = embedMemberPropertyScope(scopePolicy)
    return ScopedName(scope, action(callableName))
}

fun CallableId.embedMemberPropertyName(scopePolicy: MemberEmbeddingPolicy): PropertyKotlinName {
    val scope = embedMemberPropertyScope(scopePolicy)
    return PropertyKotlinName(scope, callableName)
}

/** The name of an accessor of a top-level property, scoped by the property's package. */
fun CallableId.embedTopLevelAccessorName(action: (Name) -> KotlinName): ScopedName = buildName {
    embedScope(this@embedTopLevelAccessorName)
    action(callableName)
}

fun CallableId.embedMemberGetterName(scopePolicy: MemberEmbeddingPolicy) =
    embedMemberPropertyNameBase(scopePolicy) { GetterKotlinName(it) }

fun CallableId.embedMemberSetterName(scopePolicy: MemberEmbeddingPolicy) =
    embedMemberPropertyNameBase(scopePolicy) { SetterKotlinName(it) }

fun CallableId.embedMemberBackingFieldName(scopePolicy: MemberEmbeddingPolicy) =
    embedMemberPropertyNameBase(scopePolicy, ::BackingFieldKotlinName)

/** The name of a function of this id and [type]. Without a [declaration] it matches any such function. */
fun CallableId.embedFunctionName(type: FunctionTypeEmbedding, declaration: DeclarationIdentity? = null): ScopedName = buildName {
    embedScope(this@embedFunctionName)
    FunctionKotlinName(callableName, type, declaration)
}

fun Name.embedScopedLocalName(scope: ScopeIndex) = buildName {
    when (scope) {
        is ScopeIndex.Indexed -> localScope(scope.index)
        // If we're in the context where creating locals is not permitted
        // an error would be reported down the stream (most likely, when we convert
        // ExpEmbedding to Viper)
        // For extra safety, we produce a name for such a variable that does not compile
        // TODO: make reporting more transparent here
        ScopeIndex.NoScope -> badScope()
    }
    SimpleKotlinName(this@embedScopedLocalName)
}

fun Name.embedParameterName() = buildName {
    parameterScope()
    SimpleKotlinName(this@embedParameterName)
}

fun FirValueParameterSymbol.embedName(index: Int): ScopedName =
    if (name == SpecialNames.UNDERSCORE_FOR_UNUSED_VAR) ScopedName(ParameterScope, PlaceholderArgumentName(index))
    else name.embedParameterName()

fun FirPropertySymbol.embedGetterName(ctx: ProgramConversionContext): ScopedName =
    if (receiverParameterSymbol != null || contextParameterSymbols.isNotEmpty()) {
        callableId!!.embedExtensionGetterName(ctx.embedFunctionPretype(getterSymbol!!), DeclarationIdentity.of(this))
    } else if (callableId!!.classId == null) {
        callableId!!.embedTopLevelAccessorName { GetterKotlinName(it, DeclarationIdentity.of(this)) }
    } else {
        memberCallableId.embedMemberGetterName(scopePolicy(this, ctx))
    }

fun FirPropertySymbol.embedSetterName(ctx: ProgramConversionContext): ScopedName =
    if (receiverParameterSymbol != null || contextParameterSymbols.isNotEmpty()) {
        callableId!!.embedExtensionSetterName(
            ctx.embedFunctionPretype(
                setterSymbol ?: error("Embedding setter of read-only extension property.")
            ),
            DeclarationIdentity.of(this),
        )
    } else if (callableId!!.classId == null) {
        callableId!!.embedTopLevelAccessorName { SetterKotlinName(it, DeclarationIdentity.of(this)) }
    } else {
        val policy = if (setterSymbol?.exportsContract(ctx.session) == true) MemberEmbeddingPolicy.FUNCTION else scopePolicy(this, ctx)
        memberCallableId.embedMemberSetterName(policy)
    }

/**
 * Returns a pair that uniquely identifies the property.
 * The first element is the name of the class that contains the property, and the second is the name of the property itself.
 */
fun FirPropertySymbol.embedMemberPropertyName(ctx: ProgramConversionContext): ClassPropertyPair {
    val callable = memberCallableId
    if (callable.classId?.shortClassName == SpecialNames.ANONYMOUS) {
        throw UnsupportedFeatureException(source, "property of an anonymous object")
    }
    val className =
        callable?.classId?.embedName() ?: throw SnaktInternalException(source, "Property is not part of a class")
    val propertyName = callable.embedMemberPropertyName(scopePolicy(this, ctx))
    return ClassPropertyPair(className, propertyName)
}


fun FirConstructorSymbol.embedName(ctx: ProgramConversionContext): ScopedName = buildName {
    embedScope(memberCallableId)
    ConstructorKotlinName(ctx.embedFunctionPretype(this@embedName))
}

fun FirFunctionSymbol<*>.embedName(ctx: ProgramConversionContext): ScopedName = when (this) {
    is FirPropertyAccessorSymbol -> if (isGetter) propertySymbol.embedGetterName(ctx) else propertySymbol.embedSetterName(
        ctx
    )

    is FirConstructorSymbol -> embedName(ctx)
    else -> memberCallableId.embedFunctionName(ctx.embedFunctionPretype(this), DeclarationIdentity.of(this))
}

/** The name of [this] without its declaration, as built-in functions and local declarations are looked up. */
fun FirFunctionSymbol<*>.embedNameByShape(ctx: ProgramConversionContext): ScopedName =
    if (this is FirNamedFunctionSymbol) memberCallableId.embedFunctionName(ctx.embedFunctionPretype(this)) else embedName(ctx)
