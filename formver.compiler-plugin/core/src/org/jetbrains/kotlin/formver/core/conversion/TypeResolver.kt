package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.viper.ast.PermExp

import org.jetbrains.kotlin.formver.core.embeddings.callables.NonInlineFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.properties.BackingFieldGetter
import org.jetbrains.kotlin.formver.core.embeddings.properties.FieldEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.properties.PathStep
import org.jetbrains.kotlin.formver.core.embeddings.properties.PropertyEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.FamilyTransfer
import org.jetbrains.kotlin.formver.core.embeddings.types.ObserverBinding
import org.jetbrains.kotlin.formver.core.embeddings.types.PretypeEmbedding
import org.jetbrains.kotlin.formver.core.domains.ArraySearches
import org.jetbrains.kotlin.formver.core.domains.EqualsRelationDomain
import org.jetbrains.kotlin.formver.core.domains.FixedEquality
import org.jetbrains.kotlin.formver.core.domains.stringLiteralFunction
import org.jetbrains.kotlin.formver.core.domains.FloatingFact
import org.jetbrains.kotlin.formver.core.domains.floatingOperationFunction
import org.jetbrains.kotlin.formver.core.names.FloatingOperationName
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.domains.unmatchedWhenFunction
import org.jetbrains.kotlin.formver.core.embeddings.expression.FloatingOperation
import org.jetbrains.kotlin.formver.core.names.DispatchReceiverName
import org.jetbrains.kotlin.formver.core.names.NameMatcher
import org.jetbrains.kotlin.formver.core.names.NameScope
import org.jetbrains.kotlin.formver.core.names.ScopedName
import org.jetbrains.kotlin.formver.core.names.StringLiteralName
import org.jetbrains.kotlin.formver.core.names.UnmatchedWhenName
import org.jetbrains.kotlin.formver.core.embeddings.types.NothingTypeEmbedding
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.Declaration
import org.jetbrains.kotlin.formver.viper.ast.Type
import org.jetbrains.kotlin.formver.viper.ast.Method
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.ast.Function
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirAnonymousObjectSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.formver.core.names.ClassKotlinName
import org.jetbrains.kotlin.formver.core.names.FakeScope
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName

/**
 * Name used to look up properties.
 */
data class PropertyKotlinName(val scope: NameScope, val name: Name)
data class ClassPropertyPair(val className : ScopedName, val propertyName : PropertyKotlinName)

class TypeResolver {
    /**
     * Collection of all ClassTypeEmbeddings and InterfaceTypeEmbeddings
     */
    private val classEmbedding = mutableMapOf<SymbolicName, ClassTypeEmbedding>()
    private val interfaceEmbedding = mutableMapOf<SymbolicName, ClassTypeEmbedding>()

    /** Nominal class chains, most general class first, excluding `Any`. */
    internal val nominalClassChains = linkedMapOf<SymbolicName, List<SymbolicName>>()

    /** Direct inheritor tags for sealed declarations whose entire inheritor list resolves. */
    internal val sealedInheritors = linkedMapOf<SymbolicName, List<SymbolicName>>()

    internal val inhabitedNominalClasses = linkedSetOf<SymbolicName>()
    internal val collectionElementTypes = linkedSetOf<TypeEmbedding>()

    /** The result of a typed read can be projected only if the result type has a witness independent of the read. */
    internal fun canProjectCollectionElement(type: TypeEmbedding): Boolean = type.otherComponents.isEmpty() &&
        if (type.isNullable) type.pretype.name in nominalClassChains else type.pretype.name in inhabitedNominalClasses

    /**
     * Supertype relation. Key is a subtype, value is a set of supertypes.
     * The transitive closure is not included.
     */
    private val superTypes = mutableMapOf<SymbolicName, MutableSet<SymbolicName>>()

    /**
     * All the properties. Key is the pair of the class name and the field name.
     */
    private val properties = mutableMapOf<ClassPropertyPair, PropertyEmbedding>()

    internal val constructorDepthGetters = mutableSetOf<SymbolicName>()
    internal var usesReferenceDepth = false

    private val enumEntryNameNumbers = mutableMapOf<Name, Int>()
    private val enumEntryNumbers = mutableMapOf<SymbolicName, Int>()

    /** Registers [function] as the function that denotes an enum entry called [entryName]. */
    internal fun registerEnumEntry(function: SymbolicName, entryName: Name) {
        enumEntryNumbers[function] = enumEntryNameNumbers.getOrPut(entryName) { enumEntryNameNumbers.size }
    }

    /** The number of the name of the enum entry that [function] denotes, or `null` if it denotes none. Equal names share a number. */
    internal fun enumEntryNumber(function: SymbolicName): Int? = enumEntryNumbers[function]

    /**
     * Names of classes marked `@Manual`.
     */
    private val manualClassNames = mutableSetOf<SymbolicName>()

    /**
     * Whether the program embeds `Multiset`. The multiset type and its operations are declared only then, so that
     * Silicon sets up its multiset theory only for programs that use it.
     */
    var usesIterationSequence: Boolean = false
        private set

    fun markIterationSequenceUsed() {
        usesIterationSequence = true
    }

    /** Whether a specification states the relation of an `==` whose `equals` is neither identity nor value equality. */
    var usesEqualsRelation: Boolean = false
        private set

    fun markEqualsRelationUsed() {
        usesEqualsRelation = true
    }

    /** The columns that hold the `var` properties of the objects the program does not own. */
    val sharedColumns = SharedColumns(::isSubtype)

    /** The `changes` clauses of the functions of the program. */
    val changes = ChangesClauses()

    /** The pictures that the `@Pure` functions of the program take. */
    var pictures: Pictures = Pictures.NONE

    /** The classes that the program embeds, by the name of their embedding. */
    val classSymbols = mutableMapOf<SymbolicName, FirRegularClassSymbol>()

    private val pureArgumentTypes = mutableMapOf<Pair<SymbolicName, Int>, MutableSet<TypeEmbedding>>()

    /** Records that a call of the `@Pure` function [name] passes [args]. */
    fun recordPureArguments(name: SymbolicName, args: List<ExpEmbedding>) = args.forEachIndexed { position, arg ->
        pureArgumentTypes.getOrPut(name to position, ::linkedSetOf) += arg.ignoringCastsAndMetaNodes().type
    }

    /** The static types of the arguments that the recorded calls of the `@Pure` function [name] pass at [position]. */
    fun pureArgumentTypes(name: SymbolicName, position: Int): Set<TypeEmbedding> = pureArgumentTypes[name to position].orEmpty()

    /** The `@Pure` functions whose value depends on the whole shared state; see [sharedStateReaders]. */
    var stateReaders: Set<SymbolicName> = emptySet()

    /** The classes whose instances use identity for `equals`: those whose exact class does not override it. */
    val identityEqualityClasses = linkedSetOf<ClassTypeEmbedding>()

    /** The types whose values have known and unchanging `==`. */
    val fixedEquality = FixedEquality()

    /** The functions that search the elements of an array. */
    val arraySearches = ArraySearches()

    private val lawfulHashCodes = linkedSetOf<FirNamedFunctionSymbol>()
    private var usesLawfulHash = false

    /** Registers [hashCode] of a `@LawfulEquality` class and returns the members whose bodies the program needs because of it. */
    internal fun registerLawfulHashCode(hashCode: FirNamedFunctionSymbol): List<FirNamedFunctionSymbol> =
        if (lawfulHashCodes.add(hashCode) && usesLawfulHash) listOf(hashCode) else emptyList()

    /**
     * Marks that the program takes the `hashCode` of a value of a `@LawfulEquality` type parameter, and returns the members
     * given to [registerLawfulHashCode] whose bodies the program needs because of it.
     */
    internal fun markLawfulHashUsed(): List<FirNamedFunctionSymbol> =
        if (usesLawfulHash) emptyList() else lawfulHashCodes.toList().also { usesLawfulHash = true }

    internal val activeAnonymousConstruction = mutableSetOf<FirAnonymousObjectSymbol>()
    private val anonymousTypes = linkedMapOf<FirAnonymousObjectSymbol, ClassTypeEmbedding>()
    private val anonymousSuperclasses = mutableMapOf<FirAnonymousObjectSymbol, AnonymousConstructionPlan?>()

    internal fun anonymousSuperclass(symbol: FirAnonymousObjectSymbol, resolve: () -> AnonymousConstructionPlan?): AnonymousConstructionPlan? =
        if (anonymousSuperclasses.containsKey(symbol)) anonymousSuperclasses[symbol]
        else resolve().also { anonymousSuperclasses[symbol] = it }

    internal fun embedAnonymousClass(symbol: FirAnonymousObjectSymbol, supertypeName: (ConeKotlinType) -> SymbolicName): ClassTypeEmbedding {
        anonymousTypes[symbol]?.let { return it }
        val name = ScopedName(FakeScope, ClassKotlinName(FqName("AnonymousObject${anonymousTypes.size}")))
        val type = ClassTypeEmbedding(name)
        anonymousTypes[symbol] = type
        register(type, isInterface = false)
        symbol.resolvedSuperTypes.forEach { addSubtypeRelation(name, supertypeName(it)) }
        return type
    }

    /** The domain of the `==` relation, if a specification states it. */
    fun equalsRelationDomain(): EqualsRelationDomain? =
        EqualsRelationDomain(
            identityEqualityClasses.map { it.runtimeType }, floatingTypes.keys.map { it.pretype.runtimeType },
        ).takeIf { usesEqualsRelation }

    val castDefinednessFunctions = linkedSetOf<Function>()

    private val unmatchedWhens = linkedMapOf<TypeEmbedding, Function>()

    /** The value of an exhaustive `when` of [type] where no branch matches; `when`s of one type share it. */
    fun unmatchedWhen(type: TypeEmbedding): Function =
        unmatchedWhens.getOrPut(type) {
            val inhabited = type.pretype != NothingTypeEmbedding || type.flags.nullable
            unmatchedWhenFunction(UnmatchedWhenName(unmatchedWhens.size), type.runtimeType.takeIf { inhabited })
        }

    val unmatchedWhenFunctions: Collection<Function>
        get() = unmatchedWhens.values

    private val floatingOperations = linkedMapOf<Pair<String, FloatingFact?>, Function>()

    /** The function standing for the operation of [application]; equal operations with equal facts share one. */
    fun floatingOperation(application: FloatingOperation): Function =
        floatingOperations.getOrPut(application.operation to application.fact) {
            val name = FloatingOperationName(application.operation.takeWhile { it != ' ' }, floatingOperations.size)
            floatingOperationFunction(name, application.args.size, application.type.runtimeType, application.fact)
        }

    /** The function standing for `hashCode` on values that are compared by reference, if the program uses it. */
    val referenceHashFunction: Function?
        get() = floatingOperations[REFERENCE_HASH to null]

    val floatingOperationFunctions: Collection<Function>
        get() = floatingOperations.values

    /** Whether a floating point operation of the program states a fact about the order of floating point values. */
    val usesFloatingOrder: Boolean
        get() = floatingOperations.keys.any { (_, fact) -> fact != null }

    /** The types of `Double` and `Float`, whose boxed `equals` is reflexive, with their classes. */
    val floatingTypes = linkedMapOf<TypeEmbedding, ClassId>()

    private val stringLiterals = linkedMapOf<String, Function>()

    /** The function standing for the string literal [value]; equal literals share one. */
    fun stringLiteral(value: String): Function =
        stringLiterals.getOrPut(value) { stringLiteralFunction(StringLiteralName(stringLiterals.size), value) }

    val stringLiteralFunctions: Collection<Function>
        get() = stringLiterals.values

    var usesMultiset: Boolean = false
        private set

    fun markMultisetUsed() {
        usesMultiset = true
    }

    /**
     * Register a class or interface type embedding.
     * This is needed to know which classes were already registered.
     */
    fun register(typeEmbedding: ClassTypeEmbedding, isInterface: Boolean) = when (isInterface) {
        true -> interfaceEmbedding.putIfAbsent(typeEmbedding.name, typeEmbedding)
        false -> classEmbedding.putIfAbsent(typeEmbedding.name, typeEmbedding)
    }

    fun markManual(name: SymbolicName) {
        manualClassNames.add(name)
    }

    val ClassTypeEmbedding.isManual: Boolean
        get() = name in manualClassNames

    private fun toBackingField(property: PropertyEmbedding): FieldEmbedding? =
        (property.getter as? BackingFieldGetter)?.field


    fun isInterface(type: ClassTypeEmbedding): Boolean = type.name in interfaceEmbedding

    fun isImmutableField(name: SymbolicName): Boolean = properties.values.any { property ->
        val field = toBackingField(property)
        property.isVal && field != null && (field.name == name || field.toViper().name == name)
    }

    fun isSubtype(subtype: ClassTypeEmbedding, supertype: ClassTypeEmbedding): Boolean {
        fun reaches(name: SymbolicName): Boolean =
            name == supertype.name || superTypes[name].orEmpty().any { reaches(it) }
        return reaches(subtype.name)
    }

    private val captureFacts = linkedMapOf<SymbolicName, List<Exp>>()

    fun setCaptureFacts(type: ClassTypeEmbedding, facts: List<Exp>) {
        captureFacts[type.name] = facts
    }

    fun captureFactAssertion(type: ClassTypeEmbedding, receiver: Exp): Exp = Exp.LetBinding(
        Declaration.LocalVarDecl(DispatchReceiverName, Type.Ref), receiver,
        captureFacts[type.name].orEmpty().fold<Exp, Exp>(Exp.BoolLit(true)) { acc, fact -> Exp.And(acc, fact) },
    )

    fun hasCaptureFacts(type: ClassTypeEmbedding) = captureFacts[type.name]?.isNotEmpty() == true

    fun captureFacts(type: ClassTypeEmbedding, receiver: Exp): List<Exp> = captureFacts[type.name].orEmpty().map {
        it.rewriteCaptureValues(mapOf(listOf(DispatchReceiverName) to receiver))
    }

    private val classLawBodies = linkedMapOf<SymbolicName, List<Pair<FirBasedSymbol<*>, Exp>>>()
    var classLawExpansion: ClassLawExpansion? = null

    fun registerClassLaws(type: ClassTypeEmbedding) {
        classLawBodies.putIfAbsent(type.name, emptyList())
    }

    fun setClassLaws(type: ClassTypeEmbedding, laws: List<Pair<FirBasedSymbol<*>, Exp>>) {
        classLawBodies[type.name] = laws
    }

    private val sharedLawClasses = mutableSetOf<SymbolicName>()

    fun registerSharedLaws(type: ClassTypeEmbedding) {
        sharedLawClasses += type.name
    }

    /** Whether [type] has a law that holds for its shared objects, whichever program verifies the code that shares them. */
    fun hasSharedLaws(type: ClassTypeEmbedding) = type.name in sharedLawClasses

    fun hasClassLaws(type: ClassTypeEmbedding) = type.name in classLawBodies

    fun classLawAssertion(type: ClassTypeEmbedding, receiver: Exp, openSuperclasses: Set<ClassTypeEmbedding> = emptySet()): Exp =
        classLawScope(type, receiver, openSuperclasses,
            classLawBodies[type.name].orEmpty().fold<Pair<FirBasedSymbol<*>, Exp>, Exp>(Exp.BoolLit(true)) { acc, (_, law) -> Exp.And(acc, law) })

    /** Each own class law of [type] for [receiver], so that a failure names the law. */
    fun classLawAssertions(type: ClassTypeEmbedding, receiver: Exp): List<Pair<FirBasedSymbol<*>, Exp>> =
        classLawBodies[type.name].orEmpty().map { (law, body) -> law to classLawScope(type, receiver, emptySet(), body) }

    private fun classLawScope(type: ClassTypeEmbedding, receiver: Exp, openSuperclasses: Set<ClassTypeEmbedding>, body: Exp): Exp =
        Exp.LetBinding(
            Declaration.LocalVarDecl(DispatchReceiverName, Type.Ref), receiver,
            generateSequence(superClass(type), ::superClass).filter { it !in openSuperclasses }.toList().foldRight(body) { parent, law ->
                Exp.Unfolding(Exp.PredicateAccess(parent.uniquePredicateName,
                    listOf(Exp.LocalVar(DispatchReceiverName, Type.Ref)), PermExp.FullPerm()), law)
            },
        )

    private val interfaceLawBodies = linkedMapOf<SymbolicName, List<Exp>>()

    fun setInterfaceLaws(type: ClassTypeEmbedding, laws: List<Exp>) {
        interfaceLawBodies[type.name] = laws
    }

    fun interfaceLaws(type: ClassTypeEmbedding) = interfaceLawBodies[type.name].orEmpty()

    private val observerBindings = linkedMapOf<SymbolicName, MutableMap<SymbolicName, ObserverBinding>>()
    private val observerImplementations = linkedMapOf<SymbolicName, MutableMap<SymbolicName, ObserverBinding>>()

    fun bindObserver(
        type: ClassTypeEmbedding,
        observer: SymbolicName,
        binding: NonInlineFunctionSignature,
        dynamicDispatch: Boolean = false,
        hasImplementation: Boolean = true,
    ) {
        observerBindings.getOrPut(type.name) { linkedMapOf() }[observer] =
            ObserverBinding(type, binding, this, abstractDispatch = isInterface(type) || dynamicDispatch)
        if (!isInterface(type) && hasImplementation) {
            observerImplementations.getOrPut(type.name) { linkedMapOf() }[observer] = ObserverBinding(type, binding, this)
        }
    }

    private fun bindingIn(
        bindings: Map<SymbolicName, MutableMap<SymbolicName, ObserverBinding>>,
        view: ClassTypeEmbedding,
        observer: SymbolicName,
    ): ObserverBinding? = bindings[view.name]?.let {
        it[observer] ?: it.values.firstOrNull { binding -> binding.signature.name == observer }
    }

    /** The calls whose fresh results become immutable collections. */
    val frozenCalls = mutableSetOf<FirFunctionCall>()

    /** The functions reading immutable collections. */
    val immutableTwins = ImmutableTwins(this)

    /** The functions giving the observers of [view]. */
    fun observerFunctions(view: ClassTypeEmbedding): List<SymbolicName> =
        observerBindings[view.name].orEmpty().values.map { it.functionName }.distinct()

    /** The functions giving, in the interfaces that [view] extends, the observer that [function] gives in [view]. */
    fun inheritedObservers(view: ClassTypeEmbedding, function: SymbolicName): List<SymbolicName> {
        val observers = observerBindings[view.name].orEmpty().filterValues { it.functionName == function }.keys
        val supertypes = generateSequence(lookupSuperTypes(view.name).toSet()) { level ->
            level.flatMap { lookupSuperTypes(it.name) }.toSet().takeIf { it.isNotEmpty() }
        }.flatten().distinct().filter { interfaceEmbedding.containsKey(it.name) }
        return supertypes.flatMap { supertype ->
            observerBindings[supertype.name].orEmpty().filterKeys { it in observers }.values.map { it.functionName }
        }.distinct().filter { it != function }.toList()
    }

    /** An observation through the caller's ownership presentation. */
    fun observerBinding(view: ClassTypeEmbedding, observer: SymbolicName): ObserverBinding? =
        bindingIn(observerBindings, view, observer)

    /** The concrete body selected by a runtime class, for implementation proof obligations. */
    fun observerImplementation(runtimeClass: ClassTypeEmbedding, observer: SymbolicName): ObserverBinding? =
        bindingIn(observerImplementations, runtimeClass, observer)

    private val classFamilyViews = mutableSetOf<SymbolicName>()

    fun markClassFamilyView(name: SymbolicName) {
        classFamilyViews += name
    }

    fun isFamilyView(type: ClassTypeEmbedding): Boolean = isInterface(type) || type.name in classFamilyViews

    fun observerBindings(from: ClassTypeEmbedding, to: ClassTypeEmbedding) =
        observerBindings[to.name].orEmpty().map { (observer, target) ->
            val source = observerBindings[from.name]?.get(observer)
                ?: error("Missing observer binding for ${from.name}: $observer")
            source to target
        }.distinctBy { it.second.functionName }

    fun hasRuntimeObserverDispatch(type: ClassTypeEmbedding): Boolean = !isInterface(type) &&
        observerBindings[type.name].orEmpty().values.any { it.functionName != it.signature.name }

    fun observerViewFunctions() = observerBindings.values.flatMap { it.values }
        .mapNotNull { it.function() }.distinctBy { it.name }

    private val familyTransfers = linkedMapOf<Pair<ClassTypeEmbedding, ClassTypeEmbedding>, FamilyTransfer>()

    fun familyTransfer(from: ClassTypeEmbedding, to: ClassTypeEmbedding): FamilyTransfer {
        require(isFamilyView(to) && isSubtype(from, to) && from != to)
        return familyTransfers.getOrPut(from to to) { FamilyTransfer(from, to, this) }
    }

    private val familyRestores = linkedSetOf<Pair<ClassTypeEmbedding, ClassTypeEmbedding>>()

    fun familyRestore(from: ClassTypeEmbedding, to: ClassTypeEmbedding): Method {
        val transfer = familyTransfer(from, to)
        familyRestores += from to to
        return transfer.restore
    }

    fun familyTransferMethods() = familyTransfers.values.map { it.method } +
        familyRestores.map { familyTransfers.getValue(it).restore }

    fun classTypeEmbeddings() = (classEmbedding.values.toList() + interfaceEmbedding.values.toList()).distinctBy { it.name }

    fun predicates() = classTypeEmbeddings().flatMap { listOfNotNull(it.footprintPredicate(), it.uniquePredicate()) }

    fun getEmbeddingOrExecute(name: ScopedName, action: () -> ClassTypeEmbedding) = classEmbedding[name] ?: action()

    fun lookupClassTypeEmbedding(name: SymbolicName) = classEmbedding[name] ?: interfaceEmbedding[name]

    /**
     * Extends the subtype relation with [subtype] <: [supertype]
     */
    fun addSubtypeRelation(subtype: SymbolicName, supertype: SymbolicName) = superTypes.getOrPut(subtype) {
        mutableSetOf()
    }.add(supertype)


    private val runtimeSuperTypes = mutableMapOf<SymbolicName, MutableSet<SymbolicName>>()
    private val modelHierarchies = mutableSetOf<SymbolicName>()

    /** Whether this is the first request to record the Kotlin supertypes of the model [name]. */
    fun markModelHierarchy(name: SymbolicName): Boolean = modelHierarchies.add(name)

    private val modelledSequences = mutableSetOf<SymbolicName>()

    /** Records that the model [name] is of a list or iterator type of the library. */
    fun markModelledSequence(name: SymbolicName) {
        modelledSequences += name
    }

    /**
     * Whether [type] is a list or iterator type of the library with a model. A value of it that a function owns or has owned
     * is an object of a library class, about which the shared state says nothing: an object of a class of the program that
     * has a supertype with a model is always shared.
     */
    fun isModelledSequence(type: TypeEmbedding): Boolean = type.pretype.name in modelledSequences

    /** Records that values of [subtype] also have the runtime type [supertype], without relating their ownership. */
    fun addRuntimeSubtypeRelation(subtype: SymbolicName, supertype: SymbolicName) {
        if (subtype != supertype) runtimeSuperTypes.getOrPut(subtype) { mutableSetOf() }.add(supertype)
    }

    /** The embedded types recorded by [addRuntimeSubtypeRelation] for values of [name]. */
    fun lookupRuntimeSuperTypes(name: SymbolicName) =
        runtimeSuperTypes[name].orEmpty().mapNotNull { lookupClassTypeEmbedding(it) }

    /**
     * Returns the set of super types of a given class or interface.
     * These are only the direct super types, transitive closure is not included.
     */
    fun lookupSuperTypes(name: SymbolicName) =
        superTypes.getOrDefault(name, emptySet()).mapNotNull { lookupClassTypeEmbedding(it) }

    /**
     * Get or Put a property to the class.
     */
    fun getOrPutProperty(name: ClassPropertyPair, create: () -> PropertyEmbedding) = properties.getOrPut(name, create)


    /**
     * Returns all the fields belonging directly to a class.
     */
    fun lookupClassBackingFields(name: SymbolicName) =
        properties.filterKeys { it.className == name }.values.mapNotNull { toBackingField(it) }

    fun lookupBackingField(name: ClassPropertyPair): FieldEmbedding? = properties[name]?.let { toBackingField(it) }

    fun lookupClassDefaultBehavingProperties(name: SymbolicName): List<PropertyEmbedding> =
        lookupClassProperties(name).filter { it.hasDefaultBehaviour }

    fun lookupClassProperties(name: SymbolicName): List<PropertyEmbedding> =
        properties.filterKeys { it.className == name }.values.toList()

    fun lookupDefaultBehavingProperties(name: ClassPropertyPair): PropertyEmbedding? =
        properties[name]?.takeIf { it.hasDefaultBehaviour }


    fun backingFields(): List<FieldEmbedding> = properties.values.mapNotNull { toBackingField(it) }


    /**
     * Collects all the fields belonging to a class and its super types.
     * They are unique with regard to their name.
     */
    private fun collectFields(className: SymbolicName): List<FieldEmbedding> {
        return lookupSuperTypes(className).fold(lookupClassBackingFields(className)) { acc, type ->
            acc + collectFields(type.name)
        }.distinctBy { it.name }
    }

    fun <R> flatMapUniqueFields(
        className: SymbolicName,
        action: (FieldEmbedding) -> List<R>
    ): List<R> = collectFields(className).flatMap { action(it) }


    /** The direct superclass of [classType], `null` when it has none or is an interface. */
    fun superClass(classType: ClassTypeEmbedding): ClassTypeEmbedding? =
        lookupSuperTypes(classType.name).firstOrNull { !interfaceEmbedding.containsKey(it.name) }

    /** Whether [field] is declared in [classType] or one of its superclasses. */
    fun declaresOnChain(classType: ClassTypeEmbedding, field: PathStep): Boolean =
        generateSequence(classType, ::superClass).any { it.name == field.containingClass?.name }

    /**
     * Returns the sequence of class types that are between the [typeEmbedding] and the [field].
     */
    fun hierarchyPathTo(
        typeEmbedding: PretypeEmbedding,
        field: PathStep
    ): Sequence<ClassTypeEmbedding> = sequence {
        val classType = (typeEmbedding as? ClassTypeEmbedding) ?: return@sequence
        val className = field.containingClass?.name
        require(className != null) { "Cannot find hierarchy unfold path of a field with no class information" }
        if (className == typeEmbedding.name) {
            yield(classType)
        } else {
            val sup = superClass(classType) ?: throw IllegalArgumentException("Reached top of the hierarchy without finding the field")

            yield(classType)
            yieldAll(hierarchyPathTo(sup, field))
        }
    }

    /**
     * Returns true if the [pretypeEmbedding] is a subtype of Collection with [name]
     */
    fun isInheritorOfCollectionTypeNamed(pretypeEmbedding: PretypeEmbedding, name: String): Boolean {
        val classEmbedding = pretypeEmbedding as? ClassTypeEmbedding ?: return false
        return classEmbedding.isCollectionTypeNamed(name) || lookupSuperTypes(classEmbedding.name).any {
            isInheritorOfCollectionTypeNamed(it, name)
        }
    }

    fun isCollectionInheritor(pretype: PretypeEmbedding) = isInheritorOfCollectionTypeNamed(pretype, "Collection")

    fun PretypeEmbedding.isCollectionTypeNamed(name: String): Boolean {
        val classEmbedding = this as? ClassTypeEmbedding ?: return false
        NameMatcher.matchGlobalScope(classEmbedding.name) {
            ifInCollectionsPkg {
                ifClassName(name) {
                    return true
                }
            }
            return false
        }
    }

}
