/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.declarations.utils.hasExplicitBackingField
import org.jetbrains.kotlin.formver.core.embeddings.callables.parameterVariables
import org.jetbrains.kotlin.formver.core.signatureParameterSymbols
import org.jetbrains.kotlin.formver.core.parameterArguments
import org.jetbrains.kotlin.formver.intrinsics.plugin.primitiveArrayClassIds
import org.jetbrains.kotlin.descriptors.isInterface
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.*
import org.jetbrains.kotlin.fir.expressions.*
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.isByte
import org.jetbrains.kotlin.fir.types.isInt
import org.jetbrains.kotlin.fir.types.isLong
import org.jetbrains.kotlin.fir.types.isShort
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.references.toResolvedConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.*
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.formver.core.isLaw
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.common.LawRule
import org.jetbrains.kotlin.formver.core.isPure
import org.jetbrains.kotlin.formver.core.embeddings.callables.NonInlineCallable
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.properties.BackingFieldGetter
import org.jetbrains.kotlin.formver.core.names.DispatchReceiverName
import org.jetbrains.kotlin.formver.plugin.Borrowed
import org.jetbrains.kotlin.formver.plugin.Unique

@OptIn(DirectDeclarationsAccess::class)
fun FirRegularClassSymbol.ownClassLaws(session: FirSession): List<FirNamedFunctionSymbol> =
    if (classKind.isInterface) emptyList() else declarationSymbols.filterIsInstance<FirNamedFunctionSymbol>().filter { it.isLaw(session) }

/** Whether a superclass contributes a representation law. */
fun FirRegularClassSymbol.hasSuperclassLaws(session: FirSession): Boolean {
    val visited: @Unique HierarchyVisits<FirRegularClassSymbol> = HierarchyVisits()
    visited.mark(this)
    return hasLawInSuperTypes(session, visited)
}

private fun FirRegularClassSymbol.hasLawInSuperTypes(
    session: FirSession,
    visited: @Unique @Borrowed HierarchyVisits<FirRegularClassSymbol>,
): Boolean {
    for (type in resolvedSuperTypes) {
        val parent = type.toRegularClassSymbol(session) ?: continue
        if (!visited.mark(parent)) continue
        if (parent.ownClassLaws(session).isNotEmpty() || parent.hasLawInSuperTypes(session, visited)) return true
    }
    return false
}

private fun ConeKotlinType.isSignedInteger(): Boolean = isByte || isShort || isInt || isLong

fun FirQualifiedAccessExpression.isLawValueOperation(): Boolean = toResolvedCallableSymbol()?.callableId?.let {
    val classes = setOf("Boolean", "Byte", "Short", "Int", "Long", "Float", "Double", "Char", "String", "UByte", "UShort", "UInt", "ULong")
    val operations = setOf(
        "plus", "minus", "times", "div", "rem", "unaryMinus", "unaryPlus", "not", "compareTo", "equals", "get",
        "and", "or", "xor", "inv", "shl", "shr", "ushr",
        "toByte", "toShort", "toInt", "toLong", "toFloat", "toDouble", "toChar", "toUByte", "toUShort", "toUInt", "toULong",
    )
    (it.packageName.asString() == "org.jetbrains.kotlin.formver.plugin" &&
            ((it.className?.asString() == "IterationSequence" && it.callableName.asString() in setOf("size", "get", "take", "contains")) ||
                    (it.className == null && it.callableName.asString() in setOf("forAll", "exists", "implies")))) ||
    it.packageName.asString() == "kotlin" &&
            ((this is FirFunctionCall && it.className?.asString() in classes && it.callableName.asString() in operations) ||
                    (this is FirFunctionCall && it.className == null && it.callableName.asString() in setOf("floorDiv", "mod") &&
                            listOfNotNull(extensionReceiver, arguments.singleOrNull()).let { operands ->
                                operands.size == 2 && operands.all { operand -> operand.resolvedType.isSignedInteger() }
                            }) ||
                    (it.className?.asString() == "String" && it.callableName.asString() == "length") ||
                    (it.className == null && it.callableName.asString() in setOf("countOneBits", "takeLowestOneBit") &&
                            extensionReceiver?.resolvedType?.isInt == true) ||
                    (it.className == null && it.callableName.asString() == "countLeadingZeroBits" &&
                            extensionReceiver?.resolvedType?.let { type -> type.isInt || type.isLong } == true) ||
                    ((it.classId in primitiveArrayClassIds || it.className?.asString() == "Array") &&
                            it.callableName.asString() == "size"))
} == true

private fun FirQualifiedAccessExpression.isAllowedInitializerAccess(
    parameters: Set<FirValueParameterSymbol>, session: FirSession,
): Boolean = when (val callee = toResolvedCallableSymbol()) {
    is FirValueParameterSymbol -> callee in parameters
    is FirPropertySymbol -> callee.resolvedStatus.isConst || isLawValueOperation()
    else -> isLawValueOperation() || (this is FirFunctionCall && callee?.isPure(session) == true)
}

@OptIn(SymbolInternals::class, DirectDeclarationsAccess::class)
private fun unconvertedPropertyFailures(symbol: FirClassSymbol<*>): List<KotlinCondition.Law> =
    symbol.fir.declarations.filterIsInstance<FirProperty>().mapNotNull {
        when {
            it.delegate != null -> KotlinCondition.Law(LawRule.DELEGATED_PROPERTY, it.symbol)
            it.hasExplicitBackingField -> KotlinCondition.Law(LawRule.EXPLICIT_BACKING_FIELD, it.symbol)
            else -> null
        }
    }

/** Why the construction of [symbol], including that of its source superclasses and its enum entries, cannot be converted. */
fun constructionFailures(symbol: FirRegularClassSymbol, session: FirSession): List<KotlinCondition.Law> {
    val failures: @Unique MutableSet<KotlinCondition.Law> = mutableSetOf()
    val visited: @Unique HierarchyVisits<FirClassSymbol<*>> = HierarchyVisits()
    collectConstructionFailures(symbol, session, visited, failures)
    return failures.toList()
}

private fun collectConstructionFailures(
    current: FirClassSymbol<*>,
    session: FirSession,
    visited: @Unique @Borrowed HierarchyVisits<FirClassSymbol<*>>,
    failures: @Unique @Borrowed MutableSet<KotlinCondition.Law>,
) {
    if (current.origin != FirDeclarationOrigin.Source || !visited.mark(current)) return
    for (failure in unconvertedPropertyFailures(current)) recordConstructionFailure(failure, failures)
    for (rule in constructionDisciplineFailures(current, session)) {
        recordConstructionFailure(KotlinCondition.Law(rule, current), failures)
    }
    for (type in current.resolvedSuperTypes) {
        val parent = type.toRegularClassSymbol(session) ?: continue
        if (!parent.classKind.isInterface) collectConstructionFailures(parent, session, visited, failures)
    }
    for (entry in current.entryObjects) collectConstructionFailures(entry, session, visited, failures)
}

private fun recordConstructionFailure(
    failure: KotlinCondition.Law,
    failures: @Unique @Borrowed MutableSet<KotlinCondition.Law>,
) {
    if (failure in failures) return
    failures.add(failure)
}

/**
 * Whether the constructor headers of [owner] may carry synthesized field facts: its construction is verified, or this
 * program proves it. A constructor from another module keeps its header as a bodiless contract.
 */
fun ProgramConversionContext.constructorFactsJustified(owner: FirRegularClassSymbol): Boolean =
    owner.origin != FirDeclarationOrigin.Source || owner == provenConstruction ||
        session.constructionVerdicts?.verifies(owner, checkerContext) == true

context(program: ProgramConversionContext)
private fun isStableInitializer(initializer: FirExpression, parameters: Set<FirValueParameterSymbol>): Boolean {
    var stable = true
    initializer.accept(object : FirVisitorVoid() {
        override fun visitElement(element: FirElement) {
            val hasClosure = element is FirAnonymousFunctionExpression || element is FirNamedFunction || element is FirAnonymousObjectExpression
            val unsupportedAccess = element is FirQualifiedAccessExpression &&
                !element.isAllowedInitializerAccess(parameters, program.session)
            val hasStateAccess = element is FirVariableAssignment || element is FirThisReceiverExpression
            if (hasStateAccess || hasClosure || unsupportedAccess) stable = false
            if (element is FirVarargArgumentsExpression) stable = false
            element.acceptChildren(this)
        }
    })
    return stable
}

private fun sourceDelegatedArguments(
    delegation: FirDelegatedConstructorCall?, constructor: FirConstructorSymbol?,
): List<Pair<FirValueParameterSymbol, FirExpression>> =
    if (delegation != null && constructor != null && constructor.origin == FirDeclarationOrigin.Source) {
        delegation.parameterArguments(constructor)
    } else emptyList()

/**
 * Stable initializer equalities exported by constructor contracts. Those of `var` properties need the permissions that a
 * constructor gives its caller only when it [returnsOpen] the object.
 */
@OptIn(SymbolInternals::class, DirectDeclarationsAccess::class)
context(program: ProgramConversionContext)
fun constructorInitializerConditions(
    symbol: FirConstructorSymbol, signature: NonInlineCallable, result: ExpEmbedding, returnsOpen: Boolean,
): List<ExpEmbedding> {
    val owner = symbol.resolvedReturnType.toRegularClassSymbol(program.session) ?: return emptyList()
    if (owner.origin != FirDeclarationOrigin.Source || !program.constructorFactsJustified(owner)) return emptyList()
    val receiver = PlaceholderVariableEmbedding(DispatchReceiverName, result.type, isUnique = true)
    val substitutions = signature.parameterVariables(symbol).associate { (symbol, value) ->
        SubstitutedArgument.ValueParameter(symbol) to value
    } + (SubstitutedArgument.DispatchThis to receiver)
    val fields = linkedMapOf<FirPropertySymbol, ExpEmbedding>()
    val initializers = linkedMapOf<FirPropertySymbol, () -> ExpEmbedding>()
    val writes = owner.constructionWrites(program.session)
    fun collect(constructor: FirConstructorSymbol, arguments: Map<SubstitutedArgument, ExpEmbedding>) {
        val declaringClass = constructor.resolvedReturnType.toRegularClassSymbol(program.session) ?: return
        val target = program.returnTargetProducer.getFresh(signature.callableType.returnType)
        val resolver = InlineParameterResolver(arguments, null, target)
        val context = MethodConverter(
            program, signature, resolver, program.scopeIndexProducer.getFresh(), OwnershipFrame.root(null, emptyList()),
        ).statementCtxt()
        val delegation = constructor.fir.delegatedConstructor
        val superConstructor = delegation?.calleeReference?.toResolvedConstructorSymbol()
        val delegatedArguments = sourceDelegatedArguments(delegation, superConstructor)
        val superArgumentsStable = superConstructor != null && superConstructor.origin == FirDeclarationOrigin.Source &&
            delegatedArguments.all { (_, argument) ->
                isStableInitializer(argument, constructor.signatureParameterSymbols.toSet())
            } &&
            superConstructor.signatureParameterSymbols.all { parameter ->
                delegatedArguments.any { it.first == parameter } ||
                    parameter.fir.defaultValue?.let { isStableInitializer(it, superConstructor.signatureParameterSymbols.toSet()) } == true
            }
        if (superConstructor != null && superArgumentsStable) {
            val superArguments = delegatedArguments.map { (parameter, argument) ->
                SubstitutedArgument.ValueParameter(parameter) to context.convertExpecting(argument, parameter.resolvedReturnType)
            }.toMap().toMutableMap<SubstitutedArgument, ExpEmbedding>()
            superArguments[SubstitutedArgument.DispatchThis] = receiver
            for (parameter in superConstructor.signatureParameterSymbols) {
                val key = SubstitutedArgument.ValueParameter(parameter)
                if (key in superArguments) continue
                val defaultValue = parameter.fir.defaultValue ?: error("Missing superclass constructor argument")
                val defaultContext = MethodConverter(program, signature,
                    InlineParameterResolver(superArguments.toMap(), null, target),
                    program.scopeIndexProducer.getFresh(), OwnershipFrame.root(null, emptyList()),
                ).statementCtxt()
                superArguments[key] = defaultContext.convert(defaultValue)
            }
            collect(superConstructor, superArguments)
        }
        declaringClass.fir.declarations.filterIsInstance<FirProperty>().forEach { property ->
            property.initializer?.let { initializer ->
                if (!isStableInitializer(initializer, constructor.signatureParameterSymbols.toSet())) return@let
                initializers[property.symbol] = {
                    context.convert(initializer)
                }
            }
        }
    }
    collect(symbol, substitutions)
    fun initializedField(property: FirPropertySymbol): ExpEmbedding? =
        fields[property] ?: initializers[property]?.invoke()?.also { fields[property] = it }
    initializers.keys.forEach { initializedField(it) }
    val postconditions = fields.mapNotNull { (property, initializer) ->
        if (writes.mayChange(property)) return@mapNotNull null
        if (initializer.readsOwnedState()) return@mapNotNull null
        val embedded = program.embedProperty(property)
        if (!embedded.hasDefaultBehaviour) return@mapNotNull null
        val getter = embedded.getter ?: return@mapNotNull null
        if (getter is BackingFieldGetter && !returnsOpen) return@mapNotNull null
        val value = if (getter is BackingFieldGetter) PrimitiveFieldAccess(result, getter.field)
        else getter.getValueSimple(result, program.typeResolver)
        EqCmp(value, initializer)
    }
    return postconditions
}

private fun ExpEmbedding.readsOwnedState(): Boolean = subtree().any { expression ->
    when (expression) {
        is FieldAccess, is PrimitiveFieldAccess, is PrimitiveArrayGet, is GenericArrayGet, is ArrayIndexOf -> true
        is FunctionCall -> expression.function.formalArgs.any { it.isUnique }
        is RepresentationObserverCall, is Invocation, is InlineCall, is PureCallbackApplication,
        is LemmaCall, is OpaqueExpression, is ObjectEquality -> false
        is WriteNode, is ForgetNode, is PlainNode -> false
    }
}
