/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.fir.declarations.utils.isFinal
import org.jetbrains.kotlin.fir.declarations.utils.isOverride
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirLiteralExpression
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.expressions.unwrapArgument
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertyAccessorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.unwrapUseSiteSubstitutionOverrides
import org.jetbrains.kotlin.formver.common.UnsupportedReason
import org.jetbrains.kotlin.formver.core.boundDispatchReceiver
import org.jetbrains.kotlin.formver.core.domains.PictureDomain
import org.jetbrains.kotlin.formver.core.domains.PictureTreeDomain
import org.jetbrains.kotlin.formver.core.domains.ElementMapDomain
import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain
import org.jetbrains.kotlin.formver.core.domains.domainVar
import org.jetbrains.kotlin.formver.core.embeddings.expression.VariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.carriesObject
import org.jetbrains.kotlin.formver.core.names.LawfulTreeName
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.viper.ast.Declaration
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.viper.ast.Function
import org.jetbrains.kotlin.formver.viper.ast.Type
import org.jetbrains.kotlin.formver.viper.ast.UserFunction
import org.jetbrains.kotlin.formver.viper.ast.eq
import org.jetbrains.kotlin.formver.core.embeddings.callables.CompleteFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.callables.NamedFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.callables.NonInlineCallable
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.properties.FieldEmbedding
import org.jetbrains.kotlin.formver.core.names.PictureName
import org.jetbrains.kotlin.formver.core.purity.checkReadOnlyVarReads
import org.jetbrains.kotlin.formver.core.parameterArguments
import org.jetbrains.kotlin.formver.core.signatureParameterSymbols
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.core.domains.FieldMapDomain
import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain.Companion.isOf
import org.jetbrains.kotlin.formver.core.embeddings.SourceRole
import org.jetbrains.kotlin.formver.core.embeddings.asInfo
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.linearization.mapSubExps
import org.jetbrains.kotlin.formver.core.names.sourceSpelling
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.Domain
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.ast.Position

/**
 * The parameters through which the `@Pure` functions of a program read `var` properties of objects that they do not own.
 * For each such parameter the Viper function takes a *picture* of the object, the values of these properties in one
 * state, so its value depends on no state. A call passes the picture that the state of the call gives. A parameter
 * through which the function also reads held arrays or further objects has a picture of another kind, a tree.
 *
 * [reads] holds, for each function, the properties it reads through the parameter at each position, itself or in a
 * function to which it passes the parameter or an object it reaches from it. [trees] holds the positions whose picture is
 * a tree, and [tree] what the trees of the program contain. [laws] are the class laws of shared objects that a function in
 * [reads] requires of the objects in its pictures that are not trees. The functions in [requiresLawfulTrees] require
 * [treeLaws] of every object in their trees.
 *
 * [readsSharedState] says whether a call reads the whole shared state; see [TypeResolver.readsSharedState].
 */
class Pictures private constructor(
    private val reads: Map<SymbolicName, Map<Int, List<FieldEmbedding>>>,
    private val trees: Map<SymbolicName, Set<Int>> = emptyMap(),
    private val tree: PictureTree? = null,
    private val laws: Map<SymbolicName, List<SharedLaw>> = emptyMap(),
    private val treeLaws: List<SharedLaw> = emptyList(),
    private val requiresLawfulTrees: Set<SymbolicName> = emptySet(),
    val readsSharedState: (ExpEmbedding) -> Boolean = { false },
) {
    /** The properties in a picture that is not a tree, which are the same for every object. */
    val fields: List<FieldEmbedding> = (reads.flatMap { (function, byPosition) -> byPosition.filterKeys { !takesTree(function, it) }.values.flatten() } +
        laws.values.flatten().flatMap { it.fields }).distinctBy { it.columnName }

    /** The properties that pictures of either kind hold. */
    val allFields: List<FieldEmbedding>
        get() = (fields + tree?.fields.orEmpty()).distinctBy { it.columnName }

    /** The classes of the objects whose trees the functions of the program take or read. */
    val treeRoots: List<ClassTypeEmbedding>
        get() = tree?.objects.orEmpty()

    /** The columns of the held arrays whose elements a tree holds, with the types that they are read as. */
    val elements: Map<ElementColumn, Set<TypeEmbedding>>
        get() = tree?.elements.orEmpty()

    /** Whether [function] requires that the objects in the trees it takes satisfy their class laws. */
    fun requiresLawfulTree(function: SymbolicName): Boolean = function in requiresLawfulTrees

    /** Whether a function requires that objects in its pictures satisfy class laws. */
    val requiresLaws: Boolean
        get() = requiresLawfulTrees.isNotEmpty() || laws.values.any { it.isNotEmpty() }

    /** Whether [function] takes a tree at [position]. */
    fun takesTree(function: SymbolicName, position: Int): Boolean = position in trees[function].orEmpty()

    /**
     * These pictures, where each function with one of [signatures] requires the class laws in [columns] of the objects in its
     * pictures: those that read no array elements for a picture that is not a tree, and [lawfulTree] for a tree. A class
     * law, and a function that a law of its own class or one of these laws expands, requires none, since it says whether a
     * law holds.
     */
    fun requiring(columns: SharedColumns, signatures: Map<SymbolicName, CompleteFunctionSignature>, session: FirSession): Pictures {
        val classLaws = columns.laws.filter { it.symbol != null }
        val sharedObservers = classLaws.flatMap { it.symbol!!.lawObservers() }.toSet()
        val overProperties = classLaws.filter { it.held.isEmpty() }
        val overTrees = tree?.let { tree -> classLaws.filter { law -> tree.objects.any { columns.mayBeInstance(it, law.owner) } } }.orEmpty()
        val requiring = reads.keys.filter { name ->
            val function = signatures.getValue(name).symbol?.unwrapUseSiteSubstitutionOverrides()
            val owner = function?.getContainingClassSymbol() as? FirRegularClassSymbol
            val observers = sharedObservers + owner?.ownClassLaws(session).orEmpty().flatMap { it.lawObservers() }
            observers.none { it.unwrapUseSiteSubstitutionOverrides() == function }
        }
        return Pictures(
            reads, trees, tree?.with(overProperties.flatMap { it.fields } + overTrees.flatMap { it.fields }, overTrees.flatMap { it.held }),
            reads.keys.filter { flatParametersOf(it).isNotEmpty() }.associateWith { if (it in requiring) overProperties else emptyList() },
            overTrees, if (overTrees.isEmpty()) emptySet() else requiring.filter { it in trees }.toSet(), readsSharedState,
        )
    }

    /**
     * The function that says that the class laws hold for the root of a tree and for every object that the tree leads to, or
     * `null` if no class law is about such an object.
     */
    val lawfulTree: UserFunction?
        get() {
            if (treeLaws.isEmpty()) return null
            val value = Exp.LocalVar(lawfulArgument, PictureTreeDomain.treeType)
            val root = PictureTreeDomain.root(value)
            val laws = treeLaws.map { law -> Exp.Implies(root isOf law.owner.runtimeType, law.condition.overPicture(root, value.asTree())) }
            val children = tree!!.forChildren(value, ::lawful)
            return UserFunction(
                LawfulTreeName, listOf(Declaration.LocalVarDecl(value.name, value.type)), Type.Bool, listOf(Exp.DecreasesWildcard()),
                (laws + children).map { Exp.Implies(Exp.Result(Type.Bool), it) }, body = null,
            )
        }

    /** That the tree of each object that a shared path has reached is lawful in the state of [columns], or `null` without [lawfulTree]. */
    fun lawfulTrees(columns: SharedColumns): Exp? = if (treeLaws.isEmpty()) null else Exp.forall(SharedColumns.lawSubject) { value ->
        val whole = simpleTrigger { tree!!.of(value, columns, Position.NoPosition) }
        assumption { columns.isPublished(value) }
        lawful(whole)
    }

    private fun flatParametersOf(function: SymbolicName): Set<Int> = readsOf(function).keys - trees[function].orEmpty()

    /** That the objects in the pictures that [signature] takes satisfy the laws it requires. A failure names the law, if it is about one. */
    fun lawConditions(signature: NamedFunctionSignature, holdsForAll: (SharedLaw, TypeEmbedding) -> Boolean): List<Exp> {
        val pictures = variablesOf(signature)
        fun subject(parameter: VariableEmbedding) = "'${parameter.name.sourceSpelling ?: "this"}' of '${signature.labelName}'"
        val overTrees = trees[signature.name].orEmpty().filter { signature.name in requiresLawfulTrees }.map { signature.formalArgs[it] }.map { parameter ->
            val value = parameter.toLocalVarUse()
            Exp.Implies(
                Exp.NeCmp(value, RuntimeTypeDomain.nullValue()), lawful(pictures.getValue(parameter.name)),
                info = SourceRole.Proof(
                    KotlinCondition.ProofClause.CLASS_LAW, subject = "every object that ${subject(parameter)} leads to",
                ).asInfo,
            )
        }
        return overTrees + flatParametersOf(signature.name).map { signature.formalArgs[it] }.flatMap { parameter ->
            laws[signature.name].orEmpty().filter { holdsForAll(it, parameter.type) }.map { law ->
                val value = parameter.toLocalVarUse()
                Exp.Implies(
                    value isOf law.owner.runtimeType, law.condition.overPicture(value, pictures.getValue(parameter.name).asFlatPicture()),
                    info = SourceRole.Proof(KotlinCondition.ProofClause.CLASS_LAW, law.symbol!!, subject = subject(parameter)).asInfo,
                )
            }
        }
    }

    private val domain = PictureDomain(fields.map { it.columnName })

    val domains: List<Domain>
        get() = listOfNotNull(domain.takeIf { fields.isNotEmpty() }) + tree?.domains.orEmpty()

    /** [function] with the fact that it gives the fixed value of its property, if it is the getter of a `val` that a tree goes through. */
    fun withFixedValue(function: Function): Function =
        if (tree == null || function !is UserFunction || function.name !in tree.fixedGetters) function
        else function.copy(posts = function.posts +
            (Exp.Result(Type.Ref) eq PictureTreeDomain.fixedValue(function.name, function.formalArgs.single().let { Exp.LocalVar(it.name, it.type) })))

    /** The properties that [function] reads through the parameter at each position that has a picture. */
    fun readsOf(function: SymbolicName): Map<Int, List<FieldEmbedding>> = reads[function].orEmpty()

    /** The variables of the pictures that [signature] takes, by the name of the parameter each belongs to. */
    fun variablesOf(signature: NamedFunctionSignature): Map<SymbolicName, Exp.LocalVar> =
        readsOf(signature.name).keys.associate { position ->
            val parameter = signature.formalArgs[position].name
            parameter to Exp.LocalVar(PictureName(parameter), if (takesTree(signature.name, position)) PictureTreeDomain.treeType else PictureDomain.pictureType)
        }

    /** That each tree that [signature] takes is the tree of its parameter. */
    fun rootConditions(signature: NamedFunctionSignature): List<Exp> {
        val pictures = variablesOf(signature)
        return trees[signature.name].orEmpty().sorted().map { position ->
            val parameter = signature.formalArgs[position]
            PictureTreeDomain.root(pictures.getValue(parameter.name)) eq parameter.toLocalVarUse()
        }
    }

    /** The names of the parameters of [signature] that have a picture. */
    fun parametersOf(signature: NamedFunctionSignature): Set<SymbolicName> =
        readsOf(signature.name).keys.map { signature.formalArgs[it].name }.toSet()

    /** The picture in which each property has the value that [value] gives. */
    fun picture(pos: Position, value: (FieldEmbedding) -> Exp): Exp = domain.of(fields.map(value), pos)

    /** The picture of the root of [tree], which is not a tree itself. */
    fun pictureOfRoot(tree: Exp, pos: Position): Exp = picture(pos) { PictureTreeDomain.valueIn(tree, it.columnName, pos) }

    /** The tree of the shared object [root] in the current state if [function] takes a tree at [position], and `null` otherwise. */
    fun treeFor(function: SymbolicName, position: Int, root: Exp, columns: SharedColumns, pos: Position): Exp? =
        if (takesTree(function, position)) tree!!.of(root, columns, pos) else null

    companion object {
        val NONE = Pictures(emptyMap())

        private val lawfulArgument = domainVar("picture", PictureTreeDomain.treeType).name

        private fun lawful(tree: Exp): Exp = Exp.FuncApp(LawfulTreeName, listOf(tree), Type.Bool)

        /** The pictures that the functions with [signatures] take, given the converted [body] of each, and [readsSharedState]. */
        fun of(
            signatures: Collection<CompleteFunctionSignature>, readsSharedState: (ExpEmbedding) -> Boolean, body: (SymbolicName) -> ExpEmbedding?,
        ): Pictures {
            val functions = signatures.filter { it.isPure && it.symbol?.hasOneBody == true }
                .map { PicturedFunction(it, it.preconditions + it.postconditions, body(it.name)) }.associateBy { it.signature.name }
            do {
                val changed = functions.values.map { it.addReads(functions) }.any { it }
            } while (changed)
            val pictured = functions.filterValues { it.readsByParameter().isNotEmpty() }
            val trees = pictured.mapValues { (_, function) -> function.trees }.filterValues { it.isNotEmpty() }
            val reads = pictured.mapValues { (_, function) -> function.readsByParameter() }
            val tree = if (trees.isEmpty()) null else PictureTree.of(reads, pictured.values.flatMap { it.uses(pictured) })
            return Pictures(reads, trees, tree, readsSharedState = readsSharedState)
        }
    }
}

/** Reports at [source] each read in the [body] of the `@Pure` function with [signature] that neither a predicate nor a picture covers. */
internal fun ProgramConverter.checkPureVarReads(signature: NamedFunctionSignature, body: ExpEmbedding, source: KtSourceElement) {
    val own = typeResolver.pictures.parametersOf(signature)
    body.checkReadOnlyVarReads(source, this, pictures = typeResolver.pictures, reached = PicturedObjects(own, body), allowsStateReaders = true)
    val overridden = signature.symbol?.let { context(checkerContext) { it.overriddenOutsideSharedState() } }
    if (overridden != null && signature.name in typeResolver.stateReaders) reportUnsupportedFeature(
        source, "an override of `${overridden.callableId}` that calls a `@Pure` function which may read shared state",
        UnsupportedReason.KOTLIN_CONSTRUCT,
    )
    if (own.isNotEmpty() && signature.callableType.returnType.carriesObject) reportUnsupportedFeature(
        source, "a `@Pure` function that reads a `var` of a shared object and returns a reference", UnsupportedReason.KOTLIN_CONSTRUCT,
    )
}

/**
 * Whether the arguments of the current call, which calls [callable], are `Unique` before it, by position. An argument
 * that [callable] takes as owned or as a value has no entry, nor has one that [passedOrDefault] does not find.
 */
internal fun StmtConversionContext.ownedArguments(callable: NonInlineCallable): Map<Int, Boolean> {
    val call = callSite as? FirFunctionCall ?: return emptyMap()
    val callee = call.toResolvedCallableSymbol() as? FirFunctionSymbol<*> ?: return emptyMap()
    if (callable.symbol?.unwrapUseSiteSubstitutionOverrides() != callee.unwrapUseSiteSubstitutionOverrides()) return emptyMap()
    val passed = call.parameterArguments(callee).toMap()
    return ownedArguments(callable, call,
        listOfNotNull(call.boundDispatchReceiver, call.extensionReceiver) + callee.signatureParameterSymbols.map { passedOrDefault(it, passed) })
}

/**
 * The expression in the caller that gives the value of [parameter]: its argument in [passed], a literal default, or what
 * gives the value of the parameter that its default names. `null` for any other default.
 */
@OptIn(SymbolInternals::class)
private fun passedOrDefault(parameter: FirValueParameterSymbol, passed: Map<FirValueParameterSymbol, FirExpression>): FirExpression? =
    passed[parameter] ?: when (val default = parameter.fir.defaultValue) {
        is FirLiteralExpression -> default
        is FirPropertyAccessExpression -> (default.toResolvedCallableSymbol() as? FirValueParameterSymbol)?.let { passedOrDefault(it, passed) }
        else -> null
    }

/**
 * Whether the [arguments] that [access] passes to [callable] are `Unique` before it, by position. A missing argument is
 * `null`. An argument that is [Ownership.OneOf] has no entry, as neither answer holds of it.
 */
internal fun StmtConversionContext.ownedArguments(
    callable: NonInlineCallable, access: FirElement, arguments: List<FirExpression?>,
): Map<Int, Boolean> {
    if (constructionReceiver != null || arguments.size != callable.formalArgs.size) return emptyMap()
    return callable.formalArgs.zip(arguments).withIndex().mapNotNull { (index, operand) ->
        val (formal, argument) = operand
        if (argument == null || formal.isUnique || !formal.type.carriesObject) null
        else {
            val ownership = if (argument is FirLiteralExpression) Ownership.NotOwned
                else ownershipBefore(access, argument.unwrapArgument())
            when (ownership) {
                Ownership.Owned -> index to true
                Ownership.NotOwned -> index to false
                Ownership.OneOf -> null
            }
        }
    }.toMap()
}

/** Whether a call of [this] function always runs its own body. */
private val FirFunctionSymbol<*>.hasOneBody: Boolean
    get() = when (this) {
        is FirPropertyAccessorSymbol -> propertySymbol.isFinal && !propertySymbol.isOverride
        else -> !isOpenOrOverride
    }

/** What a picture says about its object: the value of the property with a column, and the elements of a held array. */
private data class PictureReads(val value: (SymbolicName, Position) -> Exp, val elements: (PictureTreeDomain.Property, Position) -> Exp)

private fun Exp.asFlatPicture() = PictureReads(
    value = { column, pos -> PictureDomain.valueIn(this, column, pos) },
    elements = { property, _ -> throw SnaktInternalException(null, "A picture without the elements of ${property.name}") },
)

private fun Exp.asTree() = PictureReads(
    value = { column, pos -> PictureTreeDomain.valueIn(this, column, pos) },
    elements = { property, pos -> PictureTreeDomain.elementsIn(this, property.name, pos) },
)

/**
 * [this] condition of a [SharedLaw] as a statement about [subject], whose properties and elements [picture] gives. [arrays]
 * are the properties whose arrays the variables that are bound here stand for.
 */
private fun Exp.overPicture(
    subject: Exp, picture: PictureReads, arrays: Map<SymbolicName, PictureTreeDomain.Property> = emptyMap(),
): Exp {
    fun Exp.translated() = overPicture(subject, picture, arrays)
    fun List<Exp.Trigger>.translated() = map { trigger -> Exp.Trigger(trigger.exps.map { it.translated() }, trigger.pos, trigger.info) }
    return when {
        this is Exp.DomainFuncApp && function == FieldMapDomain.select ->
            picture.value((args.first() as Exp.FieldAccess).field.name, pos)
        this is Exp.DomainFuncApp && function == ElementMapDomain.select -> {
            val array = args.last()
            val property = (array as? Exp.LocalVar)?.let { arrays[it.name] } ?: array.storedProperty()
                ?: throw SnaktInternalException(null, "A class law that reads elements of an array that its object does not hold")
            picture.elements(property, pos)
        }
        this is Exp.LetBinding -> {
            val inBody = varExp.storedProperty()?.let { arrays + (variable.name to it) } ?: arrays
            copy(varExp = varExp.translated(), body = body.overPicture(subject, picture, inBody))
        }
        this is Exp.LocalVar && name == SharedColumns.lawSubject.name -> subject
        this is Exp.Forall -> copy(triggers = triggers.translated(), exp = exp.translated())
        this is Exp.Exists -> copy(triggers = triggers.translated(), exp = exp.translated())
        else -> mapSubExps { it.translated() }
    }
}
