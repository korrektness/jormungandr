package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.caches.createCache
import org.jetbrains.kotlin.fir.caches.firCachesFactory
import org.jetbrains.kotlin.fir.caches.getValue
import org.jetbrains.kotlin.fir.declarations.*
import org.jetbrains.kotlin.fir.expressions.*
import org.jetbrains.kotlin.fir.extensions.FirExtensionSessionComponent
import org.jetbrains.kotlin.fir.moduleData
import org.jetbrains.kotlin.fir.references.toResolvedPropertySymbol
import org.jetbrains.kotlin.fir.resolve.providers.firProvider
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.classId
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.formver.common.SemanticOptIn
import org.jetbrains.kotlin.formver.core.embeddings.expression.IntegerKind
import org.jetbrains.kotlin.formver.core.embeddings.expression.IntegerOperators
import org.jetbrains.kotlin.formver.locality.plugin.NodeKind
import org.jetbrains.kotlin.formver.locality.plugin.nodeKind
import org.jetbrains.kotlin.formver.readonly.plugin.hasSpecificationOperations
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.StandardClassIds
import java.util.Collections
import java.util.IdentityHashMap

private val overflowSensitiveId = ClassId.topLevel(FqName("org.jetbrains.kotlin.formver.plugin.OverflowSensitive"))

/** Whether the body of this function wraps `Int` arithmetic as that of a `hashCode` override. */
fun FirFunctionSymbol<*>.wrapsHashCode(session: FirSession): Boolean =
    overridesHashCode() && !hasAnnotation(overflowSensitiveId, session)

/** A primitive integer operator or conversion call: the wrapping mode that covers it, if any, and its operator [name]. */
private data class IntegerOperation(val name: String, val wrapping: SemanticOptIn.Kind?)

private val ConeKotlinType.integerKind: IntegerKind?
    get() = classId?.takeIf { it.packageFqName == StandardClassIds.BASE_KOTLIN_PACKAGE && !it.isNestedClass }
        ?.let { id -> IntegerKind.entries.find { it.name == id.shortClassName.asString() } }

private val arithmeticNames =
    setOf("plus", "minus", "times", "div", "rem", "inc", "dec", "unaryMinus", "unaryPlus", "floorDiv", "mod")
private val conversionNames = IntegerKind.entries.map { "to${it.name}" }.toSet()
private val wrappingNames = setOf("plus", "minus", "times", "inc", "dec", "unaryMinus")

private fun FirFunctionCall.integerOperation(): IntegerOperation? {
    val id = toResolvedCallableSymbol()?.callableId ?: return null
    if (id.packageName != StandardClassIds.BASE_KOTLIN_PACKAGE) return null
    val receiver = (if (id.className != null) dispatchReceiver else extensionReceiver)?.resolvedType?.integerKind ?: return null
    val result = resolvedType.integerKind ?: return null
    val name = id.callableName.asString()
    if (name in conversionNames) {
        val narrows = IntegerOperators.Unary(receiver, name, result) in IntegerOperators.wrappingNarrowing
        return IntegerOperation(name, SemanticOptIn.Kind.WRAPPING_NARROWING.takeIf { narrows })
    }
    if (name !in arithmeticNames || arguments.any { it.resolvedType.integerKind == null }) return null
    val wrapping = when (result) {
        IntegerKind.Int, IntegerKind.UInt -> SemanticOptIn.Kind.WRAPPING_INT
        IntegerKind.Long, IntegerKind.ULong -> SemanticOptIn.Kind.WRAPPING_LONG
        else -> null
    }.takeIf { name in wrappingNames && receiver != IntegerKind.Char }
    return IntegerOperation(name, wrapping)
}

/** An [operation] that a wrapping mode and `@OverflowSensitive` both select, at [call]. */
data class OverflowConflict(val call: FirFunctionCall, val operation: String)

private class FileOverflowSites(session: FirSession, file: FirFile) {
    val checked: MutableSet<FirFunctionCall> = Collections.newSetFromMap(IdentityHashMap())
    val conflicts = mutableSetOf<OverflowConflict>()

    init {
        file.accept(Collector(session))
    }

    /** [own] is the annotation on the innermost function itself, and [inherited] that of the scopes around it. */
    private data class Scope(val own: Boolean, val inherited: Boolean, val wraps: Set<SemanticOptIn.Kind>) {
        val sensitive get() = own || inherited
    }

    private inner class Collector(private val session: FirSession) : FirVisitorVoid() {
        private var scope = Scope(own = false, inherited = false, wraps = emptySet())

        private fun visitIn(inner: Scope, element: FirElement) {
            val outer = scope
            scope = inner
            element.acceptChildren(this)
            scope = outer
        }

        private fun visitUnwrapped(element: FirElement, annotated: Boolean = false) =
            visitIn(Scope(own = false, inherited = scope.sensitive || annotated, wraps = emptySet()), element)

        override fun visitElement(element: FirElement) {
            if (element is FirAnnotation) return
            when (element.nodeKind) {
                NodeKind.INERT -> visitInert(element)
                NodeKind.INVOCATION -> visitInvocation(element)
                NodeKind.CONTROL, NodeKind.UNKNOWN -> element.acceptChildren(this)
            }
        }

        private fun visitInert(element: FirElement) {
            when (element) {
                is FirFile -> visitUnwrapped(element, element.hasAnnotation(overflowSensitiveId, session))
                is FirRegularClass -> visitUnwrapped(element, element.hasAnnotation(overflowSensitiveId, session))
                is FirAnonymousObject, is FirAnonymousFunction -> visitUnwrapped(element)
                is FirNamedFunction -> visitIn(element.scope(), element)
                is FirProperty -> {
                    if (element.symbol.isSensitive()) element.initializer?.let(::checkProduced)
                    element.acceptChildren(this)
                }
                is FirValueParameter -> {
                    if (element.symbol.isSensitive()) element.defaultValue?.let(::checkProduced)
                    element.acceptChildren(this)
                }
                else -> element.acceptChildren(this)
            }
        }

        private fun FirNamedFunction.scope(): Scope {
            val wraps = buildSet {
                if (symbol.wrapsIntArithmetic(session) || symbol.wrapsHashCode(session)) add(SemanticOptIn.Kind.WRAPPING_INT)
                if (symbol.wrapsLongArithmetic(session)) add(SemanticOptIn.Kind.WRAPPING_LONG)
                if (symbol.wrapsNarrowing(session)) add(SemanticOptIn.Kind.WRAPPING_NARROWING)
            }
            return Scope(hasAnnotation(overflowSensitiveId, session), scope.sensitive, wraps)
        }

        private fun visitInvocation(element: FirElement) {
            when (element) {
                is FirFunctionCall -> {
                    if (element.hasSpecificationOperations()) return visitSpecification(element)
                    element.integerOperation()?.let { operation ->
                        if (scope.own || scope.inherited && operation.wrapping !in scope.wraps) check(element, operation)
                    }
                    checkArguments(element)
                }
                is FirDelegatedConstructorCall -> checkArguments(element)
                is FirVariableAssignment -> {
                    val target = element.calleeReference?.toResolvedPropertySymbol()?.unwrapFakeOverrides()
                    val parameter = target?.setterSymbol?.valueParameterSymbols?.singleOrNull()
                    if (target?.isSensitive() == true || parameter?.isSensitive() == true) checkProduced(element.rValue)
                }
            }
            element.acceptChildren(this)
        }

        private fun visitSpecification(call: FirFunctionCall) {
            val outer = scope
            scope = Scope(own = false, inherited = false, scope.wraps)
            for (argument in call.arguments) {
                val expression = argument.unwrapArgument()
                if (expression is FirAnonymousFunctionExpression) expression.anonymousFunction.acceptChildren(this)
                else expression.accept(this)
            }
            scope = outer
        }

        private fun FirBasedSymbol<*>.isSensitive() = hasAnnotation(overflowSensitiveId, session)

        private fun checkArguments(call: FirCall) = call.resolvedArgumentMapping?.forEach { (argument, parameter) ->
            if (parameter.symbol.isSensitive()) checkProduced(argument)
        }

        private fun check(call: FirFunctionCall, operation: IntegerOperation) {
            checked.add(call)
            if (operation.wrapping in scope.wraps) conflicts.add(OverflowConflict(call, operation.name))
        }

        private fun checkProduced(value: FirExpression) {
            when (value) {
                is FirSmartCastExpression -> checkProduced(value.originalExpression)
                is FirWrappedArgumentExpression -> checkProduced(value.expression)
                is FirVarargArgumentsExpression -> value.arguments.forEach(::checkProduced)
                is FirFunctionCall -> {
                    check(value, value.integerOperation() ?: return)
                    listOfNotNull(value.dispatchReceiver, value.extensionReceiver).forEach(::checkProduced)
                    value.arguments.forEach(::checkProduced)
                }
            }
        }
    }
}

/** The source files of the module of [this] session that the compilation covers. */
internal fun FirSession.sourceFiles(): List<FirFile> =
    requireNotNull(firProvider.symbolProvider.symbolNamesProvider.getPackageNames()) { "The source packages are unknown." }
        .flatMap { firProvider.getFirFilesByPackage(FqName(it)) }

/** The integer operations that `@OverflowSensitive` selects; see "Integer arithmetic" in SPECIFICATIONS.md. */
class OverflowSites(session: FirSession) : FirExtensionSessionComponent(session) {
    private val files = session.firCachesFactory.createCache { file: FirFile -> FileOverflowSites(session, file) }

    private val checked by lazy {
        val sessions = listOf(session) + session.moduleData.allDependsOnDependencies.map { it.session }
        Collections.newSetFromMap(IdentityHashMap<FirFunctionCall, Boolean>()).apply {
            sessions.flatMap { it.sourceFiles() }.forEach { addAll(files.getValue(it).checked) }
        }
    }

    fun isChecked(call: FirFunctionCall): Boolean = call in checked

    fun conflicts(file: FirFile): Set<OverflowConflict> = files.getValue(file).conflicts
}

val FirSession.overflowSites: OverflowSites by FirSession.sessionComponentAccessor()
