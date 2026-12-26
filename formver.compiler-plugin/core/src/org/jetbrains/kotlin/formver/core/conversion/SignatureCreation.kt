package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.core.embeddings.SourceRole
import org.jetbrains.kotlin.formver.uniqueness.plugin.isArrayType
import org.jetbrains.kotlin.formver.core.embeddings.types.GenericArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.core.embeddings.types.injection
import org.jetbrains.kotlin.formver.core.linearization.pureToViper
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.ast.eq
import org.jetbrains.kotlin.formver.core.embeddings.types.contentsField
import org.jetbrains.kotlin.formver.uniqueness.plugin.isHeldParameter
import org.jetbrains.kotlin.formver.core.parameterArguments
import org.jetbrains.kotlin.formver.core.signatureParameterSymbols
import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.declarations.utils.correspondingValueParameterFromPrimaryConstructor
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.resolvedArgumentMapping
import org.jetbrains.kotlin.fir.references.toResolvedConstructorSymbol
import org.jetbrains.kotlin.fir.references.toResolvedValueParameterSymbol
import org.jetbrains.kotlin.fir.resolve.toClassSymbol
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.*
import org.jetbrains.kotlin.fir.unwrapSubstitutionOverrides
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.isInt
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.core.embeddings.callables.*
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.expression.FirVariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.PlaceholderVariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.properties.BackingFieldGetter
import org.jetbrains.kotlin.formver.core.embeddings.types.buildFunctionPretype
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.FunctionTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.IntTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.PrimitiveArrayEmbedding
import org.jetbrains.kotlin.formver.core.isBorrowed
import org.jetbrains.kotlin.formver.core.isPure
import org.jetbrains.kotlin.formver.core.isUnique
import org.jetbrains.kotlin.formver.core.names.*
import org.jetbrains.kotlin.formver.intrinsics.plugin.isStringBuilder
import org.jetbrains.kotlin.formver.locality.plugin.borrowsDispatchReceiver
import org.jetbrains.kotlin.formver.locality.plugin.leavesDispatchReceiverUnused
import org.jetbrains.kotlin.formver.locality.plugin.ownsDispatchReceiver
import org.jetbrains.kotlin.formver.viper.SymbolicName

data class SignatureWithTarget<out S : FunctionSignature>(
    val signature: S, val returnTarget: ReturnTarget
) {
    /**
     * Refines the signature by applying the given action to the current signature.
     * The return target is preserved.
     *
     * It should be used to make a signature more specific, e.g., to add pre+post conditions to an existing signature
     */
    fun <T : FunctionSignature> refineSignature(action: (SignatureWithTarget<S>) -> T): SignatureWithTarget<T> =
        SignatureWithTarget(action(this), returnTarget)
}

@OptIn(DirectDeclarationsAccess::class)
val FirRegularClassSymbol.propertySymbols: List<FirPropertySymbol>
    get() = declarationSymbols.filterIsInstance<FirPropertySymbol>()

/**
 * The properties of this class's instances that are embedded with the class. A static property, such as an enum's
 * `entries`, is not one, and neither is a property with context parameters, which has no backing field.
 */
val FirRegularClassSymbol.instancePropertySymbols: List<FirPropertySymbol>
    get() = propertySymbols.filter { it.dispatchReceiverType != null && it.contextParameterSymbols.isEmpty() }

private val FirFunctionSymbol<*>.containingPropertyOrSelf
    get() = when (this) {
        is FirPropertyAccessorSymbol -> propertySymbol
        else -> this
    }

val FirFunctionSymbol<*>.receiverType: ConeKotlinType?
    get() = containingPropertyOrSelf.dispatchReceiverType

val FirFunctionSymbol<*>.extensionReceiverType: ConeKotlinType?
    get() = containingPropertyOrSelf.resolvedReceiverTypeRef?.coneType

/** The extension receiver of this function, or of the property this accessor belongs to. */
val FirFunctionSymbol<*>.extensionReceiverSymbol: FirReceiverParameterSymbol?
    get() = containingPropertyOrSelf.receiverParameterSymbol

/** The symbol at which the uniqueness analysis of this function roots paths through `this`. */
context(converter: ProgramConversionContext)
val FirFunctionSymbol<*>.dispatchReceiverRoot: FirClassSymbol<*>?
    get() = receiverType?.toClassSymbol(converter.session)

/** The receivers of [signature], this function's signature, each with the symbol its paths are rooted at. */
context(converter: ProgramConversionContext)
fun FirFunctionSymbol<*>.receiverRoots(signature: FunctionSignature): List<Pair<VariableEmbedding, FirBasedSymbol<*>>> =
    listOfNotNull(
        signature.dispatchReceiver?.let { variable -> dispatchReceiverRoot?.let { variable to it } },
        signature.extensionReceiver?.let { variable -> extensionReceiverSymbol?.let { variable to it } },
    )

context(converter: ProgramConversionContext)
fun FirFunctionSymbol<*>.toFunctionSignature(): SignatureWithTarget<FunctionSignature> {
    checkPureCallbackParameters(converter.session)
    val dispatchReceiverType = this.receiverType
    val extensionReceiverType = this.extensionReceiverType

    val returnType = converter.embedCallableResult(this)

    val returnTarget = when {
        this.isPure(converter.session) -> ReturnTarget.createForPureFunction(returnType)
        else -> converter.returnTargetProducer.getFresh(returnType)
    }

    val dispatchVariable = dispatchReceiverType?.let {
        val isUnused = leavesDispatchReceiverUnused(converter.session)
        PlaceholderVariableEmbedding(
            DispatchReceiverName,
            converter.embedType(it),
            isUnique = !isUnused && ownsDispatchReceiver(converter.session),
            isBorrowed = !isUnused && borrowsDispatchReceiver(converter.session),
            isUnused = isUnused,
        )
    }
    val extensionVariable = extensionReceiverType?.let {
        PlaceholderVariableEmbedding(
            ExtensionReceiverName,
            converter.embedType(it),
            context(converter.checkerContext) { extensionReceiverSymbol?.isUnique() ?: false },
            context(converter.checkerContext) { extensionReceiverSymbol?.isBorrowed() ?: false },
        )
    }

    val parameterVariables = this.signatureParameterSymbols.mapIndexed { index, parameter ->
        FirVariableEmbedding(
            parameter.embedName(index),
            converter.embedType(parameter.resolvedReturnType),
            parameter,
            context(converter.checkerContext) { parameter.isUnique() },
            context(converter.checkerContext) { parameter.isBorrowed() },
            isHeld = parameter.isHeldParameter(converter.session),
        )
    }

    val signature = FunctionSignatureImpl(
        converter.embedFunctionPretype(this),
        dispatchVariable,
        extensionVariable,
        parameterVariables,
        returns = returnTarget.variable,
        isPure = this.isPure(converter.session)
    )

    return SignatureWithTarget(signature, returnTarget)
}

context(converter: ProgramConversionContext)
fun FunctionTypeEmbedding.toGenericAccessorSignature(isPure: Boolean): SignatureWithTarget<FunctionSignature> {
    val returnTarget = when (isPure) {
        true -> ReturnTarget.createForPureFunction(returnType)
        false -> converter.returnTargetProducer.getFresh(returnType)
    }
    val extensionVariable = extensionReceiverType?.let { PlaceholderVariableEmbedding(ExtensionReceiverName, it) }
    val dispatchVariable = dispatchReceiverType?.let { PlaceholderVariableEmbedding(DispatchReceiverName, it) }
    val parameterVariables =
        paramTypes.mapIndexed { index, embedding -> PlaceholderVariableEmbedding(PlaceholderArgumentName(index), embedding) }
    val signature = FunctionSignatureImpl(
        this,
        dispatchVariable,
        extensionVariable,
        parameterVariables,
        returnTarget.variable,
        isPure
    )
    return SignatureWithTarget(signature, returnTarget)
}


context(converter: ProgramConversionContext)
fun SignatureWithTarget<FunctionSignature>.toNamedSignature(symbol: FirFunctionSymbol<*>): SignatureWithTarget<NamedFunctionSignature> =
    this.refineSignature { current ->
        NamedFunctionSignatureImpl(current.signature, symbol.embedName(converter), symbol)
    }

fun SignatureWithTarget<FunctionSignature>.toNamedSignature(name: SymbolicName): SignatureWithTarget<NamedFunctionSignature> =
    this.refineSignature { current ->
        NamedFunctionSignatureImpl(current.signature, name, null)
    }


fun SignatureWithTarget<NamedFunctionSignature>.toNonInlineSignature(symbol: FirFunctionSymbol<*>?): SignatureWithTarget<NonInlineCallable> =
    this.refineSignature { current ->
        NonInlineCallableImpl(current.signature, symbol)
    }


/** The nullary function [name] of a singleton of [type]. [onlyInstance] states that every value of [type] is its result. */
context(converter: ProgramConversionContext)
internal fun singletonSignature(
    name: SymbolicName, type: ConeKotlinType, source: KtSourceElement?, onlyInstance: Boolean,
): NonInlineFunctionSignature =
    buildFunctionPretype { withReturnType(converter.embedType(type)) }
        .toGenericAccessorSignature(isPure = true).toNamedSignature(name).toNonInlineSignature(symbol = null)
        .toCompleteSignature(source) {
            postconditions {
                returns { provenInvariants() }
                if (onlyInstance) relation { _, result ->
                    val value = converter.freshAnonBuiltinVar(result.type)
                    ForAllEmbedding(value, listOf(EqCmp(value, result)))
                }
            }
        }.signature

context(converter: ProgramConversionContext)
fun SignatureWithTarget<NonInlineCallable>.toCompleteSignature(symbol: FirFunctionSymbol<*>): SignatureWithTarget<NonInlineFunctionSignature> {
    return when {
        symbol is FirConstructorSymbol && symbol.resolvedReturnType.isStringBuilder(converter.session) ->
            this.toStringBuilderConstructorSignature(symbol)
        symbol is FirConstructorSymbol -> this.toConstructorSignature(symbol)
        else -> this.toNormalSignature(symbol)
    }
}

context(converter: ProgramConversionContext)
fun SignatureWithTarget<NonInlineCallable>.toCompleteSignature(
    declarationSource: KtSourceElement?, action: FunctionConditionBuilder.() -> Unit
): SignatureWithTarget<NonInlineFunctionSignature> = refineSignature { current ->
    val (preconditions, postconditions) = current.signature.buildConditions(converter.typeResolver, action)
    NonInlineFunctionSignature(current.signature, preconditions, postconditions, declarationSource)
}


/**
 * The class whose object a call of this function returns open. The caller folds the returned representation into the
 * object's predicates.
 * `null` for every other function, including a constructor whose construction lets `this` escape: it returns the
 * object shared and promises none of the permissions it gave away.
 */
val NamedFunctionSignature.constructedOpen: ClassTypeEmbedding?
    get() = (this as? NonInlineFunctionSignature)?.openConstructedClass ?: (returns.type.pretype as? ClassTypeEmbedding)
        ?.takeIf { symbol is FirConstructorSymbol && callableType.returnsUnique && !it.hasBuiltinPredicate }

/**
 * The properties that this primary constructor initializes with each of its parameters: those the parameter declares,
 * and those it initializes as an argument of the superclass constructor.
 */
@OptIn(SymbolInternals::class)
private fun FirConstructorSymbol.initializedProperties(session: FirSession): Map<FirValueParameterSymbol, List<FirPropertySymbol>> {
    val declared = resolvedReturnType.toRegularClassSymbol(session)?.propertySymbols.orEmpty().mapNotNull { property ->
        property.correspondingValueParameterFromPrimaryConstructor?.let { it to property }
    }
    val delegation = fir.delegatedConstructor
    val parent = delegation?.calleeReference?.toResolvedConstructorSymbol()
    val inherited = parent?.initializedProperties(session).orEmpty()
    val passedOn = parent?.let { delegation.parameterArguments(it) }.orEmpty().flatMap { (superParameter, argument) ->
        val parameter = (argument as? FirPropertyAccessExpression)?.calleeReference?.toResolvedValueParameterSymbol()
            ?: return@flatMap emptyList()
        inherited[superParameter].orEmpty().map { parameter to it }
    }
    return (declared + passedOn).groupBy({ it.first }, { it.second })
}

private data class RetainedConstructorPredicate(val parameter: FirVariableEmbedding, val name: SymbolicName)

/**
 * The signature of a constructor. It ensures that each property a parameter initializes equals the parameter,
 * unless the rest of the construction may change the property, or the property is a `var` and the object is returned shared.
 * When the class is [constructedOpen], the object is returned with its predicates unfolded. Stored unique parameters
 * retain their predicates when construction cannot reach them and there are no representation laws. Other stored
 * predicates are taken by the constructor and returned inside the open representation.
 */
context(converter: ProgramConversionContext)
fun SignatureWithTarget<NonInlineCallable>.toConstructorSignature(symbol: FirFunctionSymbol<*>): SignatureWithTarget<NonInlineFunctionSignature> =
    refineSignature { current ->
        require(symbol is FirConstructorSymbol)
        val typeResolver = converter.typeResolver
        val result = returnTarget.variable
        val constructed = current.signature.constructedOpen
        val initialized = symbol.initializedProperties(converter.session)
        val owner = symbol.resolvedReturnType.toRegularClassSymbol(converter.session)
            ?: throw SnaktInternalException(symbol.source, "A constructor does not construct a class.")
        val writes = owner.constructionWrites(converter.session)
        val parameterProperties = current.signature.params.flatMap { param ->
            require(param is FirVariableEmbedding) { "Constructor parameters must be represented by FirVariableEmbeddings" }
            initialized[param.symbol].orEmpty().mapNotNull { property ->
                typeResolver.lookupDefaultBehavingProperties(property.embedMemberPropertyName(converter))
                    ?.let { Triple(param, it, property) }
            }
        }
        val factsJustified = converter.constructorFactsJustified(owner)
        val fieldPostconditions = parameterProperties.filter { (_, property, firProperty) ->
            factsJustified && !writes.mayChange(firProperty) && (constructed != null || property.getter !is BackingFieldGetter)
        }.map { (param, property, _) ->
            val getter = property.getter!!
            val value = if (getter is BackingFieldGetter) PrimitiveFieldAccess(result, getter.field)
            else getter.getValueSimple(result, typeResolver)
            EqCmp(value, param)
        }

        val initializerPostconditions = constructorInitializerConditions(symbol, current.signature, result, returnsOpen = constructed != null)
        val verifiedConstruction = symbol.origin == FirDeclarationOrigin.Source && constructed != null &&
            (owner.ownClassLaws(converter.session).isNotEmpty() || owner.hasSuperclassLaws(converter.session) ||
                owner == converter.provenConstruction)
        val contract = current.signature.buildConditions(typeResolver) {
            val retained = if (constructed != null && !verifiedConstruction) {
                parameterProperties.mapNotNull { (param, property, firProperty) ->
                    val step = property.ownedStep
                    if (step != null && param.isUnique && !writes.mayReach(firProperty)) RetainedConstructorPredicate(param, step.name)
                    else null
                }
            } else null
            userFunctionPreconditions { param -> retained?.none { it.parameter == param } ?: true }
            addPreconditions(converter.embedContract(symbol, current.signature, returnTarget).preconditions)
            userFunctionPostcondition(resultFolded = constructed == null)
            if (constructed != null) {
                val omitted = retained?.mapTo(mutableSetOf()) { it.name } ?: emptySet()
                addPostconditions(listOf(with(typeResolver) { constructed.openPredicateChain(result, omitted) }))
            }
            addPostconditions(initializerPostconditions)
            addPostconditions(fieldPostconditions)
            if (verifiedConstruction && current.signature.sharesConstructed) addPostconditions(
                parameterProperties.filter { (param, property, firProperty) ->
                    param.isUnique && property.ownedStep != null && firProperty.resolvedReturnType.isArrayType && !writes.mayChange(firProperty) &&
                        (!writes.mayReach(firProperty) || (symbol as? FirConstructorSymbol)?.markedConstructionEffect(converter.session)?.keepsSharedState == true)
                }.map { (param, property, _) -> keptContents(param, property.ownedStep!!.valueOf(result), typeResolver) },
            )
            val size = current.signature.params.singleOrNull()?.takeIf { it.type.pretype == IntTypeEmbedding }
            if (size != null) PrimitiveArrayEmbedding.of(symbol.resolvedReturnType.toRegularClassSymbol(converter.session)?.classId)?.let { kind ->
                addPreconditions(listOf(OperatorExpEmbeddings.GeIntInt(
                    size, IntLit(0), SourceRole.Proof(KotlinCondition.ProofClause.PRECONDITION, symbol),
                )))
                addPostconditions(listOf(EqCmp(PrimitiveArraySize(result), size), PrimitiveArrayAllZero(kind, result)))
            }
        }

        val exceptionFree = converter.exceptionFreeByDefault(symbol, current.signature.isPure)
        // The open predicate bodies restate the result's type.
        NonInlineFunctionSignature(current.signature, contract.preconditions, contract.postconditions.distinct(), symbol.source,
            throwsOnlyIf = BooleanLit(false).takeIf { exceptionFree }, exceptionFree = exceptionFree)
    }

/** That the array [stored] in a new object has the elements that [argument], which is that array, had on entry. */
private fun keptContents(argument: VariableEmbedding, stored: ExpEmbedding, typeResolver: TypeResolver): ExpEmbedding {
    val boolean = buildType { boolean() }
    val primitive = PrimitiveArrayEmbedding.of(argument.type.pretype)
    fun contentsOf(array: Exp) = Exp.Unfolding(
        primitive?.uniquePredicateAccess(array) ?: GenericArrayEmbedding.uniquePredicateAccess(array),
        array.fieldAccess(if (primitive == null) GenericArrayEmbedding.contentsField else contentsField),
    )
    return ExpWrapper.deferred(boolean) {
        val after = contentsOf(stored.pureToViper(toBuiltin = false, typeResolver))
        boolean.injection.toRef(after eq Exp.Old(contentsOf(argument.toLocalVarUse())))
    }
}

/**
 * The signature of a `StringBuilder` constructor. The builder is empty unless the constructor takes initial contents:
 * every parameter is an `Int` capacity.
 */
context(converter: ProgramConversionContext)
fun SignatureWithTarget<NonInlineCallable>.toStringBuilderConstructorSignature(symbol: FirConstructorSymbol): SignatureWithTarget<NonInlineFunctionSignature> =
    refineSignature { current ->
        val contract = current.signature.buildConditions(converter.typeResolver) {
            userFunctionContract()
            if (symbol.valueParameterSymbols.all { it.resolvedReturnType.isInt }) {
                addPostconditions(listOf(EqCmp(StringBuilderToString(returnTarget.variable, receiverOwned = true), StringLit(""))))
            }
        }
        NonInlineFunctionSignature(current.signature, contract.preconditions, contract.postconditions, symbol.source)
    }

@OptIn(SymbolInternals::class)
context(converter: ProgramConversionContext)
private fun generatedCopyConditions(
    symbol: FirFunctionSymbol<*>, signature: NonInlineCallable, result: VariableEmbedding,
): List<ExpEmbedding> {
    val original = symbol.unwrapSubstitutionOverrides()
    if (!original.isGeneratedCopy) return emptyList()
    val owner = original.resolvedReturnType.toRegularClassSymbol(converter.session) ?: return emptyList()
    if (owner.origin != FirDeclarationOrigin.Source || !converter.constructorFactsJustified(owner)) return emptyList()
    val arguments = original.valueParameterSymbols.map { it.name }.zip(signature.params).toMap()
    return owner.propertySymbols.mapNotNull { property ->
        if (!property.isVal || property.correspondingValueParameterFromPrimaryConstructor == null) return@mapNotNull null
        val argument = arguments[property.name] ?: return@mapNotNull null
        val resolver = converter.typeResolver
        val embedding = resolver.lookupDefaultBehavingProperties(property.embedMemberPropertyName(converter)) ?: return@mapNotNull null
        if (embedding.isUnique) return@mapNotNull null
        val getter = embedding.getter?.takeUnless { it is BackingFieldGetter } ?: return@mapNotNull null
        EqCmp(getter.getValueSimple(result, resolver), argument)
    }
}

context(converter: ProgramConversionContext)
fun SignatureWithTarget<NonInlineCallable>.toNormalSignature(symbol: FirFunctionSymbol<*>): SignatureWithTarget<NonInlineFunctionSignature> =
    refineSignature { current ->
        val contract = current.signature.buildConditions(converter.typeResolver) {
            userFunctionContract()
            val (preconditions, postconditions) = converter.embedContract(
                symbol, current.signature, returnTarget
            )
            addPreconditions(preconditions)
            addPostconditions(postconditions)
            addPostconditions(generatedCopyConditions(symbol, current.signature, returnTarget.variable))
        }
        val throwsOnlyIf = converter.embedThrowsCondition(symbol, current.signature, returnTarget)
        val exceptionFree = throwsOnlyIf == null && converter.exceptionFreeByDefault(symbol, current.signature.isPure)
        NonInlineFunctionSignature(current.signature, contract.preconditions, contract.postconditions, symbol.source,
            throwsOnlyIf = throwsOnlyIf ?: BooleanLit(false).takeIf { exceptionFree }, exceptionFree = exceptionFree)
    }

@OptIn(SymbolInternals::class)
context(converter: ProgramConversionContext)
fun SignatureWithTarget<NamedFunctionSignature>.toInlineSignature(symbol: FirFunctionSymbol<*>): SignatureWithTarget<InlineNamedFunction> =
    this.refineSignature { current ->
        val body = symbol.fir.body ?: throw SnaktInternalException(symbol.source, "Expected function body, got null")
        val contract = current.signature.buildConditions(converter.typeResolver) {
            val (precondition, postcondition) = converter.embedContract(
                symbol, current.signature, current.returnTarget
            )
            userFunctionContract()
            addPreconditions(precondition)
            addPostconditions(postcondition)
        }

        val throwsOnlyIf = converter.embedThrowsCondition(symbol, current.signature, current.returnTarget)
        val exceptionFree = throwsOnlyIf == null && converter.exceptionFreeByDefault(symbol, current.signature.isPure)
        InlineNamedFunction(
            current.signature, body, contract.preconditions, contract.postconditions, symbol,
            throwsOnlyIf = throwsOnlyIf ?: BooleanLit(false).takeIf { exceptionFree }, exceptionFree = exceptionFree,
        )
    }
