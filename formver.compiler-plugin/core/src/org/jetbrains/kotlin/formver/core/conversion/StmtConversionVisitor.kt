/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.common.hasUserModel
import org.jetbrains.kotlin.formver.uniqueness.plugin.isOwnerMark
import org.jetbrains.kotlin.contracts.description.LogicOperationKind
import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.fir.unwrapSubstitutionOverrides
import org.jetbrains.kotlin.fir.declarations.FirRegularClass
import org.jetbrains.kotlin.fir.declarations.FirNamedFunction
import org.jetbrains.kotlin.fir.resolve.defaultType
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.expressions.*
import org.jetbrains.kotlin.fir.expressions.impl.FirElseIfTrueCondition
import org.jetbrains.kotlin.fir.expressions.impl.FirUnitExpression
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.scopes.getFunctions
import org.jetbrains.kotlin.fir.scopes.impl.declaredMemberScope
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.*
import org.jetbrains.kotlin.formver.core.isLemma
import org.jetbrains.kotlin.formver.core.embeddings.properties.ClassPropertyAccess
import org.jetbrains.kotlin.formver.core.embeddings.properties.CustomSetter
import org.jetbrains.kotlin.fir.types.ConeDefinitelyNotNullType
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.ConeTypeParameterType
import org.jetbrains.kotlin.fir.types.lowerBoundIfFlexible
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.fir.types.renderReadable
import org.jetbrains.kotlin.fir.visitors.FirVisitor
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.common.ConversionOwnershipCondition
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.common.erasedCastTarget
import org.jetbrains.kotlin.formver.core.description
import org.jetbrains.kotlin.formver.core.embeddings.LabelEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.LabelLink
import org.jetbrains.kotlin.formver.core.embeddings.callables.insertCall
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import java.math.BigInteger
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.GeCharChar
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.GeIntInt
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.GtCharChar
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.GtIntInt
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.LeCharChar
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.LeIntInt
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.LtCharChar
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.LtIntInt
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.Not
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.core.embeddings.types.equalToType
import org.jetbrains.kotlin.formver.core.functionCallArguments
import org.jetbrains.kotlin.formver.intrinsics.plugin.stringBuilderIntrinsic
import org.jetbrains.kotlin.name.StandardClassIds
import org.jetbrains.kotlin.types.ConstantValueKind
import org.jetbrains.kotlin.util.OperatorNameConventions

/**
 * Convert a statement, emitting the resulting Viper statements and
 * declarations into the context, returning a reference to the
 * expression containing the result.  Note that in the FIR, expressions
 * are a subtype of statements.
 *
 * In many cases, we introduce a temporary variable to represent this
 * result (since, for example, a method call is not an expression).
 * When the result is an lvalue, it is important to return an expression
 * that refers to location, not just the same value, and so introducing
 * a temporary variable for the result is not acceptable in those cases.
 */
object StmtConversionVisitor : FirVisitor<ExpEmbedding, StmtConversionContext>() {
    // Note that in some cases we don't expect to ever implement it: we are only
    // translating statements here, after all.  It isn't 100% clear how best to
    // communicate this.
    override fun visitElement(element: FirElement, data: StmtConversionContext): ExpEmbedding =
        throw UnsupportedFeatureException(element.source, element.description)

    /** FIR ends the block of an indexed assignment, such as `a[i] = v` or `a[i] += v`, with a Unit expression. */
    override fun visitExpression(expression: FirExpression, data: StmtConversionContext): ExpEmbedding =
        if (expression is FirUnitExpression) UnitLit else visitElement(expression, data)

    override fun visitReturnExpression(
        returnExpression: FirReturnExpression,
        data: StmtConversionContext,
    ): ExpEmbedding = data.convertReturn(returnExpression)

    override fun visitResolvedQualifier(
        resolvedQualifier: FirResolvedQualifier, data: StmtConversionContext
    ): ExpEmbedding {
        resolvedQualifier.accessedObjectSymbol?.let {
            return if (it.classId == StandardClassIds.Unit) UnitLit else data.objectInstance(it)
        }
        throw UnsupportedFeatureException(resolvedQualifier.source, resolvedQualifier.description)
    }

    override fun visitNamedFunction(namedFunction: FirNamedFunction, data: StmtConversionContext): ExpEmbedding =
        data.declareLocal(namedFunction)

    override fun visitRegularClass(regularClass: FirRegularClass, data: StmtConversionContext): ExpEmbedding =
        data.declareLocal(regularClass)

    override fun visitBlock(block: FirBlock, data: StmtConversionContext): ExpEmbedding =
        block.asForRangeLoop(data.session)?.let { data.convertForRangeLoop(it) }
            ?: data.run {
                registerReceiverTemporary(block)
                convertStatements(block.statements)
            }

    override fun visitLiteralExpression(
        literalExpression: FirLiteralExpression,
        data: StmtConversionContext,
    ): ExpEmbedding = data.floatingLiteral(literalExpression) ?: literalExpression.embedding()

    /**
     * Converts a string template to a chain of `String.plus` calls, one per part, merging adjacent literal parts.
     * The chain starts from the leading literal, or from `""` when the template starts with an expression.
     */
    override fun visitStringConcatenationCall(
        stringConcatenationCall: FirStringConcatenationCall, data: StmtConversionContext
    ): ExpEmbedding {
        val stringClass = data.session.symbolProvider.getClassLikeSymbolByClassId(StandardClassIds.String) as FirClassSymbol<*>
        val plus = stringClass.declaredMemberScope(data.session, memberRequiredPhase = null)
            .getFunctions(OperatorNameConventions.PLUS).single()
        val plusEmbedding = data.embedAnyFunction(plus)
        val written = stringConcatenationCall.arguments.filter { it !is FirLiteralExpression }
        val operands = data.evaluateOperands(written.map { data.operand(it, expected = null) })
        return data.withDeferredToString(stringConcatenationCall, operands.around { values ->
            val expressions = written.iterator()
            val evaluated = values.iterator()
            val parts = buildList<Pair<FirExpression?, ExpEmbedding>> {
                val literal = StringBuilder()
                for (arg in stringConcatenationCall.arguments) {
                    if (arg is FirLiteralExpression) {
                        literal.append(arg.unsignedLiteralOrNull()?.value ?: arg.value)
                        continue
                    }
                    if (literal.isNotEmpty()) add(null to StringLit(literal.toString()))
                    literal.clear()
                    add(expressions.next() to evaluated.next())
                }
                if (literal.isNotEmpty()) add(null to StringLit(literal.toString()))
            }
            val start = parts.firstOrNull()?.second as? StringLit
            val stringType = buildType { string() }
            val rest = if (start == null) parts else parts.drop(1)
            rest.fold<Pair<FirExpression?, ExpEmbedding>, ExpEmbedding>(start ?: StringLit("")) { acc, (expression, part) ->
                data.withCallSite(stringConcatenationCall, listOf(null, expression)) {
                    plusEmbedding.insertCall(listOf(acc, part), this, stringType)
                }
            }
        })
    }

    override fun visitIntegerLiteralOperatorCall(
        integerLiteralOperatorCall: FirIntegerLiteralOperatorCall,
        data: StmtConversionContext,
    ): ExpEmbedding {
        return visitFunctionCall(integerLiteralOperatorCall, data)
    }

    override fun visitWhenSubjectExpression(
        whenSubjectExpression: FirWhenSubjectExpression,
        data: StmtConversionContext,
    ): ExpEmbedding = data.whenSubject!!

    private fun convertWhenBranches(
        whenBranches: Iterator<FirWhenBranch>,
        resultType: ConeKotlinType,
        data: StmtConversionContext,
        fallThrough: () -> ExpEmbedding,
    ): ExpEmbedding {
        if (!whenBranches.hasNext()) return fallThrough()

        val branch = whenBranches.next()
        val type = data.embedType(resultType)

        // Note that only the last condition can be a FirElseIfTrue
        return if (branch.condition is FirElseIfTrueCondition) {
            data.withNewScope { convertExpecting(branch.result, resultType) }
        } else {
            val cond = data.convertCondition(branch.condition)
            val thenExp = data.withCreationPathFact(cond) { withNewScope { convertExpecting(branch.result, resultType) } }
            val elseExp = data.withCreationPathFact(OperatorExpEmbeddings.Not(cond)) {
                convertWhenBranches(whenBranches, resultType, this, fallThrough)
            }
            If(cond, thenExp.withType(type), elseExp.withType(type), type)
        }
    }

    override fun visitWhenExpression(whenExpression: FirWhenExpression, data: StmtConversionContext): ExpEmbedding =
        data.withNewScope {
            val subj: Declare? = whenExpression.subjectVariable?.let { firSubjVar ->
                val subjExp = convertExpecting(firSubjVar.initializer!!, firSubjVar.symbol.resolvedReturnType)
                if (firSubjVar.name.isSpecial)
                    declareAnonVar(subjExp.type, subjExp)
                else
                    declareLocalVariable(firSubjVar.symbol, subjExp)
            }
            val body = withWhenSubject(subj?.variable,
                subj?.initializer?.takeIf { whenExpression.subjectVariable?.name?.isSpecial == true }) {
                convertWhenBranches(whenExpression.branches.iterator(), whenExpression.resolvedType, this) {
                    if (whenExpression.isProperlyExhaustive) unmatchedExhaustiveWhen(whenExpression, subj?.variable)
                    else UnitLit
                }
            }
            subj?.let { blockOf(it, body) } ?: body
        }

    override fun visitPropertyAccessExpression(
        propertyAccessExpression: FirPropertyAccessExpression,
        data: StmtConversionContext,
    ): ExpEmbedding =
        data.lateinitReadMayThrow(propertyAccessExpression, convertPropertyRead(propertyAccessExpression, data))

    private fun convertPropertyRead(
        propertyAccessExpression: FirPropertyAccessExpression,
        data: StmtConversionContext,
    ): ExpEmbedding {
        propertyAccessExpression.dispatchReceiver?.let { data.registerLawfulClassArguments(it.resolvedType) }
        val parameter = propertyAccessExpression.toResolvedCallableSymbol() as? FirValueParameterSymbol
        if (parameter?.isPureCallback(data.session) == true) {
            throw UnsupportedFeatureException(propertyAccessExpression.source, "escape of @Pure callback parameter ${parameter.name}")
        }
        data.knownCallableReference(propertyAccessExpression)?.let { return it() }
        ((propertyAccessExpression.calleeReference.symbol as? FirPropertySymbol)?.let(data::resolveReceiverAlias)?.let { data.convert(it) }
            ?: data.delegatedRead(propertyAccessExpression))?.let { return it }
        val hasUserModel = propertyAccessExpression.toResolvedCallableSymbol()?.hasUserModel(data.session) == true
        if (!hasUserModel) {
            (data.convertIntrinsicPropertyRead(propertyAccessExpression)
                ?: data.convertGenericArrayLastIndex(propertyAccessExpression))?.let { return it }
        }
        propertyAccessExpression.stringBuilderIntrinsic(data.session)?.let {
            return data.convertStringBuilderIntrinsic(propertyAccessExpression, it)
        }
        (data.convertReceiverlessRead(propertyAccessExpression)
            ?: data.convertUnownedSpecifiedMember(propertyAccessExpression))?.let { return it }
        data.typeResolver.classLawExpansion?.let { expansion ->
            val symbol = propertyAccessExpression.toResolvedCallableSymbol() as? FirPropertySymbol
            if (symbol != null && expansion.isOwnAccess(propertyAccessExpression)) {
                if (data.isGuaranteedDefaultProperty(symbol)) {
                    expansion.initializedField(symbol)?.let { return it }
                } else {
                    val operands = (listOf(propertyAccessExpression.dispatchReceiver!!) + propertyAccessExpression.contextArguments)
                        .map { data.operandOf(propertyAccessExpression, it) }
                    return data.evaluateOperands(operands).around { expansion.call(symbol, it) }
                }
            }
        }
        data.reportOpaqueLibraryRead(propertyAccessExpression)
        val propertyAccess = data.embedPropertyAccess(propertyAccessExpression)
        return data.withCallSite(propertyAccessExpression, propertyAccessExpression.writtenReceivers()) { propertyAccess.getValue(this) }
    }

    override fun visitEqualityOperatorCall(
        equalityOperatorCall: FirEqualityOperatorCall,
        data: StmtConversionContext,
    ): ExpEmbedding {
        if (equalityOperatorCall.arguments.size != 2) {
            throw SnaktInternalException(
                equalityOperatorCall.source,
                "Invalid equality comparison ${equalityOperatorCall.description}, can only compare 2 elements."
            )
        }
        val operands = data.evaluateOperands(equalityOperatorCall.arguments.map { data.operand(it, expected = null) })
        return operands.around { (left, right) ->
            when (equalityOperatorCall.operation) {
                FirOperation.EQ -> data.convertEquality(equalityOperatorCall, left, right)
                FirOperation.NOT_EQ -> Not(data.convertEquality(equalityOperatorCall, left, right))
                FirOperation.IDENTITY, FirOperation.NOT_IDENTITY -> {
                    val rejection = data.identityExecutionRejection(equalityOperatorCall)
                    val identity = IdentityCmp(left, right, executionRejection = rejection)
                    val executed = rejection?.let {
                        val effects = if (data.activeCatchLabels.isEmpty()) listOf(left, right) else listOf(
                            left, NonDeterministically(data.resourceExhaustionExit()),
                            right, NonDeterministically(data.resourceExhaustionExit()),
                        )
                        data.opaqueExpression(equalityOperatorCall, UnsupportedFeatureException(equalityOperatorCall.source, it), effects)
                    }
                    val comparison = if (executed != null) ObjectEquality(left, right, executed, identity) else identity
                    if (equalityOperatorCall.operation == FirOperation.IDENTITY) comparison else Not(comparison)
                }
                else -> throw UnsupportedFeatureException(
                    equalityOperatorCall.source, "equality operation ${equalityOperatorCall.operation}"
                )
            }
        }
    }

    override fun visitComparisonExpression(
        comparisonExpression: FirComparisonExpression,
        data: StmtConversionContext,
    ): ExpEmbedding {

        data.convertFloatingComparison(comparisonExpression)?.let { return it }
        val functionSymbol = comparisonExpression.compareToCall.toResolvedCallableSymbol()

        val functionType = data.embedFunctionPretype(functionSymbol as FirFunctionSymbol)

        val comparisonTemplate = when {
            functionSymbol.hasUserModel(data.session) -> null
            functionType.formalArgTypes.all { it.equalToType { int() } } -> IntComparisonExpEmbeddingsTemplate
            functionType.formalArgTypes.all { it.equalToType { char() } } -> CharComparisonExpEmbeddingsTemplate
            else -> null
        }
        if (comparisonTemplate == null) {
            val result = data.convert(comparisonExpression.compareToCall)
            return IntComparisonExpEmbeddingsTemplate.retrieve(comparisonExpression.operation)(result, IntLit(0))
        }
        data.executionAudit.consume(comparisonExpression.compareToCall)
        val arguments = comparisonExpression.compareToCall.functionCallArguments
        if (arguments.size != 2) {
            throw SnaktInternalException(comparisonExpression.source, "Comparison has ${arguments.size} operands.")
        }
        val operands = arguments.map { data.operandOf(comparisonExpression.compareToCall, it) }
        return data.evaluateOperands(operands).around { (left, right) ->
            comparisonTemplate.retrieve(comparisonExpression.operation)(left, right)
        }
    }

    private interface ComparisonExpEmbeddingsTemplate {
        fun retrieve(operation: FirOperation): BinaryOperatorExpEmbeddingTemplate
    }

    private object IntComparisonExpEmbeddingsTemplate : ComparisonExpEmbeddingsTemplate {
        override fun retrieve(operation: FirOperation) = when (operation) {
            FirOperation.LT -> LtIntInt
            FirOperation.LT_EQ -> LeIntInt
            FirOperation.GT -> GtIntInt
            FirOperation.GT_EQ -> GeIntInt
            else -> throw IllegalArgumentException("Expected comparison operation but found ${operation}.")
        }
    }

    private object CharComparisonExpEmbeddingsTemplate : ComparisonExpEmbeddingsTemplate {
        override fun retrieve(operation: FirOperation) = when (operation) {
            FirOperation.LT -> LtCharChar
            FirOperation.LT_EQ -> LeCharChar
            FirOperation.GT -> GtCharChar
            FirOperation.GT_EQ -> GeCharChar
            else -> throw IllegalArgumentException("Expected comparison operation but found ${operation}.")
        }
    }

    override fun visitFunctionTypeConversionExpression(expression: FirFunctionTypeConversionExpression, data: StmtConversionContext): ExpEmbedding {
        if (expression.kind != FirFunctionConversionKind.Sam) return visitElement(expression, data)
        return data.liftedLambda(expression)?.let { data.constructLambda(it) } ?: data.convertSamValue(expression, expression.expression)
    }

    override fun visitAnonymousObjectExpression(
        anonymousObjectExpression: FirAnonymousObjectExpression, data: StmtConversionContext,
    ): ExpEmbedding = data.convertAnonymousObject(anonymousObjectExpression) ?: visitElement(anonymousObjectExpression, data)

    override fun visitComponentCall(componentCall: FirComponentCall, data: StmtConversionContext): ExpEmbedding =
        visitFunctionCall(componentCall, data)

    override fun visitFunctionCall(functionCall: FirFunctionCall, data: StmtConversionContext): ExpEmbedding =
        convertFunctionCall(functionCall, data)

    override fun visitImplicitInvokeCall(
        implicitInvokeCall: FirImplicitInvokeCall,
        data: StmtConversionContext,
    ): ExpEmbedding = convertImplicitInvoke(implicitInvokeCall, data)

    override fun visitProperty(property: FirProperty, data: StmtConversionContext): ExpEmbedding {
        if (data.resolveReceiverAlias(property.symbol) != null) return UnitLit
        return data.convertLocalProperty(property)
    }

    override fun visitCallableReferenceAccess(
        callableReferenceAccess: FirCallableReferenceAccess,
        data: StmtConversionContext,
    ): ExpEmbedding = data.delegateAccessorReference(callableReferenceAccess) ?: data.convertCallableReference(callableReferenceAccess)

    override fun visitGetClassCall(getClassCall: FirGetClassCall, data: StmtConversionContext): ExpEmbedding =
        data.convertGetClassCall(getClassCall)

    override fun visitWhileLoop(whileLoop: FirWhileLoop, data: StmtConversionContext): ExpEmbedding =
        data.convertWhileLoop(whileLoop)

    /**
     * A `do`-`while` loop runs its body, then, at the label `continue` reaches, evaluates its condition in the body's
     * scope and leaves when it is false. The invariants leading the body hold at the head, before the first run and
     * after each run that continues, and are checked on every exit, as for a `while` loop.
     */
    override fun visitDoWhileLoop(doWhileLoop: FirDoWhileLoop, data: StmtConversionContext): ExpEmbedding =
        data.convertLoop(
            doWhileLoop, { BooleanLit(true) }, data.extractLoopInvariants(doWhileLoop.block.statements), emptyList(),
            { loopHeadLabelName() },
        ) {
            val body = convert(doWhileLoop.block)
            val condition = convertCondition(doWhileLoop.condition)
            val exit = If(condition, UnitLit, Goto(LabelLink(breakLabelName())), buildType { unit() })
            blockOf(body, LabelExp(LabelEmbedding(continueLabelName())), exit)
        }

    override fun visitBreakExpression(
        breakExpression: FirBreakExpression,
        data: StmtConversionContext,
    ): ExpEmbedding {
        val targetName = breakExpression.target.labelName
        val breakLabel = LabelLink(data.breakLabelName(targetName))
        return Goto(breakLabel)
    }

    override fun visitContinueExpression(
        continueExpression: FirContinueExpression,
        data: StmtConversionContext,
    ): ExpEmbedding {
        val targetName = continueExpression.target.labelName
        val continueLabel = LabelLink(data.continueLabelName(targetName))
        return Goto(continueLabel)
    }

    override fun visitDesugaredAssignmentValueReferenceExpression(
        desugaredAssignmentValueReferenceExpression: FirDesugaredAssignmentValueReferenceExpression,
        data: StmtConversionContext
    ): ExpEmbedding {
        return data.convert(desugaredAssignmentValueReferenceExpression.expressionRef.value)
    }

    override fun visitVariableAssignment(
        variableAssignment: FirVariableAssignment,
        data: StmtConversionContext,
    ): ExpEmbedding {
        val lValue = variableAssignment.assignedAccess
        if ((lValue.toResolvedCallableSymbol() as? FirPropertySymbol)?.isOwnerMark(data.session) == true)
            throw UnsupportedFeatureException(variableAssignment.source, "an assignment to an `@OwnerMark` property")
        data.executionAudit.consume(lValue)
        data.delegatedWrite(lValue, variableAssignment.rValue)?.let { return it }
        if ((lValue.toResolvedCallableSymbol() as? FirPropertySymbol)?.unwrapSubstitutionOverrides()?.setterSymbol?.exportsContract(data.session) == true) {
            lValue.dispatchReceiver?.let { data.registerLawfulClassArguments(it.resolvedType) }
        }
        val evaluations = mutableListOf<Declare>()
        var deferred = false
        val embedding = data.embedPropertyAccess(lValue, variableAssignment) { receiver, expected ->
            val operand = operand(receiver, expected, isDispatchReceiver = receiver === lValue.dispatchReceiver)
            if (operand.deferredCheck == null) return@embedPropertyAccess evaluateNext(operand)
            deferred = true
            checkedValue(bindOperand(operand, copy = true).also { evaluations += listOfNotNull(it.declaration) })
        }
        val rValue = data.operand(variableAssignment.rValue, lValue.resolvedType)
        val convertedRValue = if (!deferred) data.evaluateNext(rValue)
            else data.bindOperand(rValue, copy = true).also { evaluations += listOfNotNull(it.declaration) }.stored
        val written = lValue.writtenReceivers() + variableAssignment.rValue
        val assignment = data.withCallSite(variableAssignment, written) { embedding.setValue(convertedRValue, this) }
        val sharedSetterCall = embedding is ClassPropertyAccess && embedding.property.setter is CustomSetter &&
            !embedding.receiverOwned
        (assignment as? Invocation)?.rejectReassignedReceiver(variableAssignment.source, data)
        val droppedWrite = assignment.propertyWrite()?.takeIf { it.dropsWrite }
        if (sharedSetterCall || droppedWrite != null) {
            val field = when (val callee = lValue.toResolvedCallableSymbol()) {
                is FirBackingFieldSymbol -> callee.propertySymbol
                else -> callee as? FirPropertySymbol
            }
            val lawBound = field?.isLawBound(data.session) == true
            if (field != null && (lawBound || field.hasOwnerMarkRules())) {
                val allowed = droppedWrite?.sharedAccess == SharedAccess.COLUMN &&
                    (!lawBound || context(data.checkerContext) { field.allowsSharedLawWrites() })
                if (!allowed) throw UnsupportedFeatureException(variableAssignment.source, "See Class laws.")
                data.typeResolver.sharedColumns.recordLawWrite(droppedWrite.field)
                if (field.hasOwnerMarkRules()) data.typeResolver.sharedColumns.marks.use()
            }
        }
        if (droppedWrite != null) {
            lValue.dispatchReceiver?.let { data.warnIfUntrackedWrite(variableAssignment, it, droppedWrite) }
        }
        val owned = (assignment as? Assign)?.let { assign ->
            data.ownershipFrame.pathOf(lValue)?.let { assign.copy(
                targetOwned = data.ownershipFrame.ownsAfter(variableAssignment, it), denotes = data.pathsDenotedBy(variableAssignment.rValue),
            ) }
        } ?: assignment
        return if (evaluations.isEmpty()) owned else Block {
            addAll(evaluations)
            add(owned)
        }
    }

    override fun visitSmartCastExpression(
        smartCastExpression: FirSmartCastExpression,
        data: StmtConversionContext,
    ): ExpEmbedding {
        val original = smartCastExpression.originalExpression
        data.rejectCastToWritableView(smartCastExpression, original.resolvedType, smartCastExpression.smartcastType.coneType)
        if (smartCastExpression.isStable && original is FirPropertyAccessExpression) {
            val type = smartCastExpression.smartcastType.coneType
            data.smartCastSharedRead(original, type) {
                data.embedLocalProperty(original.calleeReference.symbol as FirPropertySymbol).withType(data.embedType(type))
            }?.let {
                data.executionAudit.consume(original)
                return it
            }
        }
        return data.convert(original).withType(data.embedType(smartCastExpression.smartcastType.coneType))
    }

    override fun visitBooleanOperatorExpression(
        booleanOperatorExpression: FirBooleanOperatorExpression,
        data: StmtConversionContext,
    ): ExpEmbedding {
        val left = data.convertCondition(booleanOperatorExpression.leftOperand)
        val rightCondition = when (booleanOperatorExpression.kind) {
            LogicOperationKind.AND -> left
            LogicOperationKind.OR -> OperatorExpEmbeddings.Not(left)
        }
        val right = data.withCreationPathFact(rightCondition) { convertCondition(booleanOperatorExpression.rightOperand) }
        return when (booleanOperatorExpression.kind) {
            LogicOperationKind.AND -> SequentialAnd(left, right)
            LogicOperationKind.OR -> SequentialOr(left, right)
        }
    }

    override fun visitThisReceiverExpression(
        thisReceiverExpression: FirThisReceiverExpression,
        data: StmtConversionContext,
    ): ExpEmbedding {
        val symbol = thisReceiverExpression.calleeReference.boundSymbol as FirBasedSymbol<*>
        data.capturedAccess(symbol)?.let { return it.getValue(data) }
        return when (symbol) {
            is FirClassSymbol<*> -> data.resolveDispatchReceiver()?.takeIf { receiver ->
                symbol.classKind != ClassKind.OBJECT || receiver.type == data.embedType(symbol.defaultType())
            } ?: if (symbol.classKind == ClassKind.OBJECT) data.objectInstance(symbol) else null
            is FirReceiverParameterSymbol -> data.resolveExtensionReceiver(symbol)
            is FirFunctionSymbol<*> -> symbol.extensionReceiverSymbol?.let(data::resolveExtensionReceiver)
            is FirPropertySymbol -> symbol.receiverParameterSymbol?.let(data::resolveExtensionReceiver)
            else -> throw SnaktInternalException(symbol.source, "Unsupported receiver symbol: $symbol")
        } ?: throw SnaktInternalException(thisReceiverExpression.source, "No binding for receiver $symbol.")
    }

    /**
     * `super` denotes `this`, so a call or property access through it statically dispatches to the named supertype
     * member under that member's contract. It is rejected while `this` is under construction, is `@Unique` or is not a
     * variable.
     */
    override fun visitSuperReceiverExpression(
        superReceiverExpression: FirSuperReceiverExpression,
        data: StmtConversionContext,
    ): ExpEmbedding {
        if (data.constructionReceiver != null) {
            throw UnsupportedFeatureException(superReceiverExpression.source, "`super` while `this` is under construction")
        }
        val receiver = data.resolveDispatchReceiver()
            ?: throw SnaktInternalException(superReceiverExpression.source, "A `super` receiver has no dispatch receiver to denote.")
        val variable = receiver.ignoringMetaNodes() as? VariableEmbedding
            ?: throw UnsupportedFeatureException(superReceiverExpression.source, "`super` whose `this` is not a variable")
        if (variable.isUnique) {
            data.reportUnsupportedOwnership(superReceiverExpression.source, ConversionOwnershipCondition.UniqueSuperReceiver)
        }
        return receiver
    }

    private fun ConeKotlinType.isTypeParameterType(): Boolean = when (val t = lowerBoundIfFlexible()) {
        is ConeDefinitelyNotNullType -> t.original.isTypeParameterType()
        else -> t is ConeTypeParameterType
    }

    override fun visitTypeOperatorCall(
        typeOperatorCall: FirTypeOperatorCall,
        data: StmtConversionContext,
    ): ExpEmbedding {
        val argument = data.convert(typeOperatorCall.arguments[0])
        val target = typeOperatorCall.conversionTypeRef.coneType
        if (typeOperatorCall.operation in setOf(FirOperation.AS, FirOperation.SAFE_AS)) {
            data.checkLawfulCast(typeOperatorCall, target)
            data.rejectCastToWritableView(typeOperatorCall, typeOperatorCall.arguments[0].resolvedType, target)
        }
        val conversionType = data.embedType(target)
        val checkedType = data.embedType(target.erasedCastTarget(data.session))
        val castType = if (target.isTypeParameterType()) checkedType else conversionType
        val undecided = data.undecidedCheck(typeOperatorCall.arguments[0].resolvedType, target)
        return when (typeOperatorCall.operation) {
            FirOperation.IS -> Is(argument, conversionType, undecided = undecided)
            FirOperation.NOT_IS -> Not(Is(argument, conversionType, undecided = undecided))
            FirOperation.AS -> data.checkedCast(
                argument, castType, checkedType,
                targetName = target.renderReadable(),
                undecided = undecided,
            )

            FirOperation.SAFE_AS -> SafeCast(argument, castType, checkedType, undecided).withInvariants {
                proven = true
            }

            else -> throw UnsupportedFeatureException(
                typeOperatorCall.source, "type operator ${typeOperatorCall.operation}"
            )
        }
    }

    override fun visitCheckNotNullCall(checkNotNullCall: FirCheckNotNullCall, data: StmtConversionContext): ExpEmbedding {
        val argument = data.convert(checkNotNullCall.arguments.single())
        return data.checkedCast(argument, data.embedType(checkNotNullCall.resolvedType), nonNull = true)
    }

    override fun visitAnonymousFunctionExpression(
        anonymousFunctionExpression: FirAnonymousFunctionExpression,
        data: StmtConversionContext,
    ): ExpEmbedding = data.convertLambda(anonymousFunctionExpression.anonymousFunction)


    override fun visitThrowExpression(throwExpression: FirThrowExpression, data: StmtConversionContext): ExpEmbedding =
        Block {
            val operand = data.withExceptionEscape(data.exceptionEscape?.forcing(KotlinCondition.ExceptionSource.THROW)) {
                convert(throwExpression.exception)
            }
            val exact = if (data.exceptionalPostconditions.isEmpty()) null else data.exactThrownClass(throwExpression.exception)
            if (exact == null) {
                add(operand)
                add(data.exceptionalExit(KotlinCondition.ExceptionSource.THROW, throwEffect))
            } else {
                val thrown = data.declareAnonVar(operand.type, operand)
                add(thrown)
                add(data.exceptionalExit(KotlinCondition.ExceptionSource.THROW, throwEffect, thrown = exact to thrown.variable))
            }
        }

    override fun visitTryExpression(tryExpression: FirTryExpression, data: StmtConversionContext): ExpEmbedding =
        convertTry(tryExpression, data)

    override fun visitElvisExpression(
        elvisExpression: FirElvisExpression,
        data: StmtConversionContext,
    ): ExpEmbedding {
        val lhs = data.convert(elvisExpression.lhs)
        val rhs = data.withCreationPathFact(OperatorExpEmbeddings.Not(lhs.notNullCmp())) { convertExpecting(elvisExpression.rhs, elvisExpression.resolvedType) }
        val expType = data.embedType(elvisExpression.resolvedType)
        return Elvis(lhs, rhs, expType)
    }

    override fun visitSafeCallExpression(
        safeCallExpression: FirSafeCallExpression,
        data: StmtConversionContext,
    ): ExpEmbedding {
        val selector = safeCallExpression.selector
        if ((selector as? FirExpression)?.toResolvedCallableSymbol(data.session)?.isLemma(data.session) == true) {
            throw UnsupportedFeatureException(safeCallExpression.source, "safe call of a `@Lemma` function")
        }
        val receiver = data.convert(safeCallExpression.receiver)
        val expType = data.embedType(safeCallExpression.resolvedType)
        val checkedSafeCallSubjectType = data.embedType(safeCallExpression.checkedSubjectRef.value.resolvedType)

        return share(receiver) { sharedReceiver ->
            If(
                sharedReceiver.notNullCmp(),
                data.withCreationPathFact(sharedReceiver.notNullCmp()) {
                    withCheckedSafeCallSubject(sharedReceiver.withType(checkedSafeCallSubjectType)) { convert(selector) }
                }.withType(expType),
                NullLit.withType(expType),
                expType
            )
        }
    }

    override fun visitCheckedSafeCallSubject(
        checkedSafeCallSubject: FirCheckedSafeCallSubject,
        data: StmtConversionContext,
    ): ExpEmbedding = data.checkedSafeCallSubject ?: throw SnaktInternalException(
        checkedSafeCallSubject.source,
        "Trying to resolve checked subject ${checkedSafeCallSubject.description} which was not captured in StmtConversionContext"
    )
}

private fun FirLiteralExpression.unsignedLiteralOrNull(): UnsignedLit? {
    val integerKind = when (kind) {
        ConstantValueKind.UnsignedByte -> IntegerKind.UByte
        ConstantValueKind.UnsignedShort -> IntegerKind.UShort
        ConstantValueKind.UnsignedInt -> IntegerKind.UInt
        ConstantValueKind.UnsignedLong -> IntegerKind.ULong
        else -> return null
    }
    val signedBits = when (val value = value) {
        is UByte -> value.toLong()
        is UShort -> value.toLong()
        is UInt -> value.toLong()
        is ULong -> value.toLong()
        else -> (value as Number).toLong()
    }
    val bits = java.lang.Long.toUnsignedString(signedBits)
    return UnsignedLit(integerKind, BigInteger(bits).and(integerKind.upper))
}

internal fun FirLiteralExpression.embedding(): ExpEmbedding = unsignedLiteralOrNull() ?: when (kind) {
    // A literal parsed from source holds a Long; one deserialized from a library's const holds its own type.
    ConstantValueKind.Int -> IntLit((value as Number).toInt())
    ConstantValueKind.Long -> LongLit((value as Number).toLong())
    ConstantValueKind.Short -> ShortLit((value as Number).toShort())
    ConstantValueKind.Byte -> ByteLit((value as Number).toByte())
    ConstantValueKind.Boolean -> BooleanLit(value as Boolean)
    ConstantValueKind.Char -> CharLit(value as Char)
    ConstantValueKind.String -> StringLit(value as String)
    ConstantValueKind.Null -> NullLit
    else -> throw UnsupportedFeatureException(
        source, "constant of kind $kind"
    )
}
