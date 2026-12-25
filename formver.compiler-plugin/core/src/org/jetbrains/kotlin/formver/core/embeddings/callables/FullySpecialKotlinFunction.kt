/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.embeddings.callables

import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.core.conversion.StmtConversionContext
import org.jetbrains.kotlin.formver.core.conversion.insertQuantifierFunctionCall
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.AddCharInt
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.AddIntInt
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.eagerAnd
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.eagerOr
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.DivIntInt
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.Implies
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.MulIntInt
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.NegInt
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.Not
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.RemIntInt
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.StringGet
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.SubCharChar
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.SubCharInt
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.SubIntInt
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.Xor
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.buildFunctionPretype
import org.jetbrains.kotlin.formver.core.embeddings.types.nullableAny
import org.jetbrains.kotlin.formver.core.names.*
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.PermExp
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name


val SpecialKotlinFunction.callableId: CallableId
    get() = CallableId(FqName.fromSegments(packageName), className?.let { FqName(it) }, Name.identifier(name))

fun SpecialKotlinFunction.embedName(): ScopedName = callableId.embedFunctionName(callableType)

private fun insertQuantifierFunctionCall(
    functionName: String,
    args: List<ExpEmbedding>,
    ctx: StmtConversionContext,
    buildEmbedding: (VariableEmbedding, List<ExpEmbedding>, List<ExpEmbedding>) -> ExpEmbedding,
): ExpEmbedding {
    val lambda = args.first().ignoringMetaNodes() as? LambdaExp ?: throw SnaktInternalException(
        null,
        "First argument of $functionName function must be a lambda."
    )
    val param = lambda.function.valueParameters.first()
    val body = lambda.function.body ?: throw SnaktInternalException(
        null,
        "Lambda body of $functionName function must be present."
    )
    return ctx.insertQuantifierFunctionCall(param.symbol, body, buildEmbedding)
}

/** The bounded form of [op] where [ctx] does not check overflow and [op] can overflow. */
private fun boundedBinary(op: IntegerOperators.Binary, ctx: StmtConversionContext): BinaryOperatorExpEmbeddingTemplate? =
    if (ctx.checksOverflow) null else IntegerOperators.boundedBinary[op]

private fun boundedIntBinary(operation: String, ctx: StmtConversionContext) =
    boundedBinary(IntegerOperators.Binary(IntegerKind.Int, IntegerKind.Int, operation, IntegerKind.Int), ctx)

private fun boundedCharBinary(operation: String, ctx: StmtConversionContext) =
    boundedBinary(IntegerOperators.Binary(IntegerKind.Char, IntegerKind.Int, operation, IntegerKind.Char), ctx)

/** See [boundedBinary]. */
private fun boundedUnary(op: IntegerOperators.Unary, ctx: StmtConversionContext): UnaryOperatorExpEmbeddingTemplate? =
    if (ctx.checksOverflow) null else IntegerOperators.boundedUnary[op]

/**
 * We store here all the __Kotlin__ functions that need a (fully) special `ExpEmbedding`.
 * `byName` is stateless - it always stores the same Kotlin functions
 * and corresponding embeddings.
 */
object SpecialKotlinFunctions {
    private val contractBuilderTypeName = buildName {
        packageScope(SpecialPackages.contracts)
        ClassKotlinName(listOf("ContractBuilder"))
    }
    private val booleanArrayTypeName = buildName {
        packageScope(SpecialPackages.kotlin)
        ClassKotlinName(listOf("BooleanArray"))
    }
    private val invariantBuilderTypeName = buildName {
        packageScope(SpecialPackages.formver)
        ClassKotlinName(listOf("InvariantBuilder"))
    }
    private val uniquePredTypeName = buildName {
        packageScope(SpecialPackages.formver)
        ClassKotlinName(listOf("UniquePred"))
    }
    private val predicateTypeName = buildName {
        packageScope(SpecialPackages.formver)
        ClassKotlinName(listOf("Predicate"))
    }

    private val permissionTypeName = buildName {
        packageScope(SpecialPackages.formver)
        ClassKotlinName(listOf("Permission"))
    }

    val byName: Map<SymbolicName, FullySpecialKotlinFunction> = buildFullySpecialFunctions {
        for ((op, template) in IntegerOperators.binary) {
            val signature = buildFunctionPretype {
                withDispatchReceiver { existing(op.receiver.pretype) }
                withParam { existing(op.argument.pretype) }
                withReturnType { existing(op.result.pretype) }
            }
            addFunction(signature, SpecialPackages.kotlin, className = op.receiver.name, name = op.operation) { args, ctx ->
                val operation = (if (ctx.wrapsLongArithmetic) IntegerOperators.wrappingLongBinary[op] else null)
                    ?: (if (ctx.wrapsIntArithmetic) IntegerOperators.wrappingBinary[op] else null)
                    ?: boundedBinary(op, ctx)
                    ?: template
                operation(args[0], args[1])
            }
        }
        for ((op, template) in IntegerOperators.flooring) {
            val signature = buildFunctionPretype {
                withExtensionReceiver { existing(op.receiver.pretype) }
                withParam { existing(op.argument.pretype) }
                withReturnType { existing(op.result.pretype) }
            }
            addFunction(signature, SpecialPackages.kotlin, name = op.operation) { args, ctx ->
                (boundedBinary(op, ctx) ?: template)(args[0], args[1])
            }
        }
        for ((op, template) in IntegerOperators.unary) {
            val extension = op.result.unsigned && !op.receiver.unsigned
            val signature = buildFunctionPretype {
                if (extension) withExtensionReceiver { existing(op.receiver.pretype) }
                else withDispatchReceiver { existing(op.receiver.pretype) }
                withReturnType { existing(op.result.pretype) }
            }
            val className = op.receiver.name.takeUnless { extension }
            addFunction(signature, SpecialPackages.kotlin, className = className, name = op.operation) { args, ctx ->
                val wrapsNegation = op.result == IntegerKind.Long && ctx.wrapsLongArithmetic ||
                        op.result == IntegerKind.Int && ctx.wrapsIntArithmetic
                val wrapsStep = op.result in listOf(IntegerKind.Long, IntegerKind.ULong) && ctx.wrapsLongArithmetic ||
                        op.result == IntegerKind.UInt && ctx.wrapsIntArithmetic
                val operation = (if (ctx.wrapsNarrowing) IntegerOperators.wrappingNarrowing[op] else null)
                    ?: (if (wrapsNegation) IntegerOperators.wrappingUnaryMinus[op] else null)
                    ?: (if (wrapsStep) IntegerOperators.wrappingIncDec[op] else null)
                    ?: boundedUnary(op, ctx)
                    ?: template
                operation(args[0])
            }
        }
        for ((key, template) in BitwiseOperators.binaryTemplates) {
            val (width, name) = key
            val signature = buildFunctionPretype {
                withDispatchReceiver { existing(width.pretype) }
                // Shift distances are Int for both widths.
                withParam { if (name in setOf("shl", "shr", "ushr")) int() else existing(width.pretype) }
                withReturnType { existing(width.pretype) }
            }
            addFunction(signature, SpecialPackages.kotlin, className = width.name, name = name) { args, _ ->
                template(args[0], args[1])
            }
        }
        for ((width, template) in BitwiseOperators.invTemplates) {
            val signature = buildFunctionPretype {
                withDispatchReceiver { existing(width.pretype) }
                withReturnType { existing(width.pretype) }
            }
            addFunction(signature, SpecialPackages.kotlin, className = width.name, name = "inv") { args, _ ->
                template(args[0])
            }
        }
        for ((key, template) in BitwiseOperators.countTemplates) {
            val (width, name) = key
            val signature = buildFunctionPretype {
                withExtensionReceiver { existing(width.pretype) }
                withReturnType { int() }
            }
            addFunction(signature, SpecialPackages.kotlin, name = name) { args, _ -> template(args[0]) }
        }
        val intIntToIntType = buildFunctionPretype {
            withDispatchReceiver { int() }
            withParam { int() }
            withReturnType { int() }
        }
        withCallableType(intIntToIntType) {
            addFunction(SpecialPackages.kotlin, className = "Int", name = "plus") { args, ctx ->
                val operation = if (ctx.wrapsIntArithmetic) OperatorExpEmbeddings.WrappingAddIntInt else boundedIntBinary("plus", ctx) ?: AddIntInt
                operation(args[0], args[1])
            }
            addFunction(SpecialPackages.kotlin, className = "Int", name = "minus") { args, ctx ->
                val operation = if (ctx.wrapsIntArithmetic) OperatorExpEmbeddings.WrappingSubIntInt else boundedIntBinary("minus", ctx) ?: SubIntInt
                operation(args[0], args[1])
            }
            addFunction(SpecialPackages.kotlin, className = "Int", name = "times") { args, ctx ->
                val operation = if (ctx.wrapsIntArithmetic) OperatorExpEmbeddings.WrappingMulIntInt else boundedIntBinary("times", ctx) ?: MulIntInt
                operation(args[0], args[1])
            }
            addFunction(SpecialPackages.kotlin, className = "Int", name = "div") { args, ctx ->
                (boundedIntBinary("div", ctx) ?: DivIntInt)(args[0], args[1])
            }
            addFunction(SpecialPackages.kotlin, className = "Int", name = "rem") { args, _ ->
                RemIntInt(args[0], args[1])
            }
            addFunction(SpecialPackages.kotlin, className = "Int", name = "compareTo") { args, _ ->
                OperatorExpEmbeddings.CompareIntInt(args[0], args[1])
            }
        }

        val intToIntType = buildFunctionPretype {
            withDispatchReceiver { int() }
            withReturnType { int() }
        }

        withCallableType(intToIntType) {
            addFunction(SpecialPackages.kotlin, className = "Int", name = "inc") { args, ctx ->
                val operation = if (ctx.wrapsIntArithmetic) OperatorExpEmbeddings.WrappingAddIntInt else boundedIntBinary("plus", ctx) ?: AddIntInt
                operation(args[0], IntLit(1))
            }
            addFunction(SpecialPackages.kotlin, className = "Int", name = "dec") { args, ctx ->
                val operation = if (ctx.wrapsIntArithmetic) OperatorExpEmbeddings.WrappingSubIntInt else boundedIntBinary("minus", ctx) ?: SubIntInt
                operation(args[0], IntLit(1))
            }
            addFunction(SpecialPackages.kotlin, className = "Int", name = "unaryMinus") { args, ctx ->
                val unaryMinus = IntegerOperators.Unary(IntegerKind.Int, "unaryMinus", IntegerKind.Int)
                val operation = if (ctx.wrapsIntArithmetic) IntegerOperators.wrappingUnaryMinus.getValue(unaryMinus) else boundedUnary(unaryMinus, ctx) ?: NegInt
                operation(args[0])
            }
            addFunction(SpecialPackages.kotlin, className = "Int", name = "unaryPlus") { args, _ ->
                args[0]
            }
        }

        val booleanToBooleanType = buildFunctionPretype {
            withDispatchReceiver { boolean() }
            withReturnType { boolean() }
        }
        val booleanBooleanToBooleanType = buildFunctionPretype {
            withDispatchReceiver { boolean() }
            withParam { boolean() }
            withReturnType { boolean() }
        }

        withCallableType(booleanBooleanToBooleanType) {
            addFunction(
                booleanBooleanToBooleanType,
                SpecialPackages.kotlin,
                className = "Boolean",
                name = "and"
            ) { args, _ ->
                eagerAnd(args[0], args[1])
            }

            addFunction(
                booleanBooleanToBooleanType,
                SpecialPackages.kotlin,
                className = "Boolean",
                name = "or"
            ) { args, _ ->
                eagerOr(args[0], args[1])
            }

            addFunction(
                booleanBooleanToBooleanType,
                SpecialPackages.kotlin,
                className = "Boolean",
                name = "xor"
            ) { args, _ ->
                Xor(args[0], args[1])
            }

        }
        addFunction(booleanToBooleanType, SpecialPackages.kotlin, className = "Boolean", name = "not") { args, _ ->
            Not(args[0])
        }

        val extBooleanBooleanToBooleanType = buildFunctionPretype {
            withExtensionReceiver { boolean() }
            withParam { boolean() }
            withReturnType { boolean() }
        }

        addFunction(extBooleanBooleanToBooleanType, SpecialPackages.formver, name = "implies") { args, _ ->
            Implies(args[0], args[1])
        }

        val oldCallableType = buildFunctionPretype {
            withParam { nullableAny() }
            withReturnType { nullableAny() }
        }
        addFunction(oldCallableType, SpecialPackages.formver, name = "old") { args, ctx ->
            if (ctx.readsEntryState) args[0] else Old(args[0])
        }

        val verifyCallableType = buildFunctionPretype {
            withParam {
                klass {
                    withName(booleanArrayTypeName)
                }
            }
            withReturnType { unit() }
        }
        addFunction(verifyCallableType, SpecialPackages.formver, name = "verify") { args, _ ->
            args.map { Assert(it) }.toBlock()
        }

        val refuteCallableType = buildFunctionPretype {
            withParam { boolean() }
            withReturnType { unit() }
        }
        addFunction(refuteCallableType, SpecialPackages.formver, name = "refute") { args, _ ->
            Refute(args.single())
        }

        val quantifierCallableType = buildFunctionPretype {
            withParam {
                function {
                    withDispatchReceiver {
                        klass {
                            withName(invariantBuilderTypeName)
                        }
                    }
                    withParam {
                        nullableAny()
                    }
                    withReturnType {
                        unit()
                    }
                }
            }
            withReturnType {
                boolean()
            }
        }

        addFunction(quantifierCallableType, SpecialPackages.formver, name = "forAll") { args, ctx ->
            insertQuantifierFunctionCall("forAll", args, ctx, ::ForAllEmbedding)
        }

        addFunction(quantifierCallableType, SpecialPackages.formver, name = "exists") { args, ctx ->
            insertQuantifierFunctionCall("exists", args, ctx, ::ExistsEmbedding)
        }

        val permissionCallableType = buildFunctionPretype {
            withReturnType {
                klass {
                    withName(permissionTypeName)
                }
            }
        }
        withCallableType(permissionCallableType) {
            addFunction(SpecialPackages.formver, name = "read") { _, _ -> PermissionLit(PermExp.WildcardPerm()) }
            addFunction(SpecialPackages.formver, name = "write") { _, _ -> PermissionLit(PermExp.FullPerm()) }
        }

        fun extractPermission(exp: ExpEmbedding?): PermissionLit {
            return when (val perm = exp?.ignoringCastsAndMetaNodes()) {
                null -> PermissionLit(PermExp.FullPerm())
                is PermissionLit -> perm
                else -> throw SnaktInternalException(
                    null, "Second argument of `acc` must be `read()` or `write()`."
                )
            }
        }

        fun extractPredicate(exp: Invocation, perm: PermissionLit): PredicateAccessPermissions =
            when (exp.type.pretype.name) {
                uniquePredTypeName -> {
                    val arg = exp.operands.firstOrNull()?.value ?: throw SnaktInternalException(
                        null,
                        "Predicate constructor call is missing its argument."
                    )
                    val type = arg.type.pretype as? ClassTypeEmbedding ?: throw SnaktInternalException(
                        null,
                        "Can only unfold the unique predicates of classes"
                    )
                    PredicateAccessPermissions(
                        type.uniquePredicateName,
                        listOf(arg.ignoringCastsAndMetaNodes()),
                        perm.perm
                    )
                }

                else -> throw SnaktInternalException(null, "Unknown predicate")
            }

        val accCallableType = buildFunctionPretype {
            withParam { nullableAny() }
            withParam {
                isNullable = true
                klass {
                    withName(permissionTypeName)
                }
            }
            withReturnType { boolean() }
        }
        addFunction(accCallableType, SpecialPackages.formver, name = "acc") { args, ctx ->
            val source = (args.firstOrNull() as? WithPosition)?.source
            val perm = extractPermission(args.getOrNull(1))
            ctx.withNoScope {
                when (val exp = args.firstOrNull()?.ignoringCastsAndMetaNodes()) {
                    null -> throw SnaktInternalException(
                        source, "First argument of `acc` must be a field access like `x.a`."
                    )
                    is FieldAccess -> AccEmbedding(exp.receiver, exp.field, perm.perm)
                    is Invocation -> extractPredicate(exp, perm)
                    else -> throw SnaktInternalException(
                        source, "First argument of `acc` must be a field access like `x.a` or a predicate."
                    )
                }
            }
        }

        val invariantsBuilderCallableType = buildFunctionPretype {
            withParam {
                function {
                    withReturnType { unit() }
                }
            }
            withReturnType { unit() }
        }
        withCallableType(invariantsBuilderCallableType) {
            addNoOpFunction(SpecialPackages.formver, name = "loopInvariants")
            addNoOpFunction(SpecialPackages.formver, name = "preconditions")
            addNoOpFunction(SpecialPackages.formver, name = "throwsOnlyIf")
        }

        val prefixInvariantsBuilderCallableType = buildFunctionPretype {
            withParam {
                function {
                    withParam { iterationSequence() }
                    withReturnType { unit() }
                }
            }
            withReturnType { unit() }
        }
        withCallableType(prefixInvariantsBuilderCallableType) {
            addNoOpFunction(SpecialPackages.formver, name = "loopInvariants")
        }

        val postconditionsBuilderCallableType = buildFunctionPretype {
            withParam {
                function {
                    withParam { nullableAny() }
                    withReturnType { unit() }
                }
            }
            withReturnType { unit() }
        }

        withCallableType(postconditionsBuilderCallableType) {
            addNoOpFunction(SpecialPackages.formver, name = "postconditions")
        }

        val contractCallableType = buildFunctionPretype {
            withParam {
                function {
                    withDispatchReceiver {
                        klass {
                            withName(contractBuilderTypeName)
                        }
                    }
                    withReturnType { unit() }
                }
            }
            withReturnType { unit() }
        }

        addFunction(contractCallableType, SpecialPackages.contracts, name = "contract") { _, _ ->
            UnitLit
        }

        val charCharToIntType = buildFunctionPretype {
            withDispatchReceiver { char() }
            withParam { char() }
            withReturnType { int() }
        }

        addFunction(charCharToIntType, SpecialPackages.kotlin, className = "Char", name = "minus") { args, _ ->
            SubCharChar(args[0], args[1])
        }

        val charIntToCharType = buildFunctionPretype {
            withDispatchReceiver { char() }
            withParam { int() }
            withReturnType { char() }
        }

        withCallableType(charIntToCharType) {
            addFunction(SpecialPackages.kotlin, className = "Char", name = "plus") { args, ctx ->
                (boundedCharBinary("plus", ctx) ?: AddCharInt)(args[0], args[1])
            }
            addFunction(SpecialPackages.kotlin, className = "Char", name = "minus") { args, ctx ->
                (boundedCharBinary("minus", ctx) ?: SubCharInt)(args[0], args[1])
            }
        }

        val stringIntToCharType = buildFunctionPretype {
            withDispatchReceiver { string() }
            withParam { int() }
            withReturnType { char() }
        }

        addFunction(stringIntToCharType, SpecialPackages.kotlin, className = "String", name = "get") { args, _ ->
            StringGet(args[0], args[1])
        }

        val multisetMultisetToMultisetType = buildFunctionPretype {
            withDispatchReceiver { multiset() }
            withParam { multiset() }
            withReturnType { multiset() }
        }
        withCallableType(multisetMultisetToMultisetType) {
            addFunction(SpecialPackages.formver, className = "Multiset", name = "plus") { args, _ ->
                OperatorExpEmbeddings.UnionMultisets(args[0], args[1])
            }
            addFunction(SpecialPackages.formver, className = "Multiset", name = "minus") { args, _ ->
                OperatorExpEmbeddings.MinusMultisets(args[0], args[1])
            }
        }

        val multisetElementToIntType = buildFunctionPretype {
            withDispatchReceiver { multiset() }
            withParam { int() }
            withReturnType { int() }
        }
        addFunction(multisetElementToIntType, SpecialPackages.formver, className = "Multiset", name = "count") { args, _ ->
            OperatorExpEmbeddings.MultisetCount(args[0], args[1])
        }

        val multisetElementToBooleanType = buildFunctionPretype {
            withDispatchReceiver { multiset() }
            withParam { int() }
            withReturnType { boolean() }
        }
        addFunction(multisetElementToBooleanType, SpecialPackages.formver, className = "Multiset", name = "contains") { args, _ ->
            OperatorExpEmbeddings.MultisetContains(args[0], args[1])
        }

        val uniquePredicatePermissionsToUnit = buildFunctionPretype {
            withParam {
                klass {
                    withName(predicateTypeName)
                }
            }
            withParam {
                isNullable = true
                klass {
                    withName(permissionTypeName)
                }
            }
            withReturnType { unit() }
        }
        addFunction(uniquePredicatePermissionsToUnit, SpecialPackages.formver, name = "unfold") { args, ctx ->
            val exp = (args[0].ignoringMetaNodes() as? Invocation) ?: throw SnaktInternalException(
                null, "First argument of `unfold` must be a predicate constructor call like `UniquePred(x)`."
            )
            Unfold(
                extractPredicate(exp, extractPermission(args.getOrNull(1)))
            )
        }

        addFunction(uniquePredicatePermissionsToUnit, SpecialPackages.formver, name = "fold") { args, ctx ->
            val exp = (args[0].ignoringMetaNodes() as? Invocation) ?: throw SnaktInternalException(
                null, "First argument of `fold` must be a predicate constructor call like `UniquePred(x)`."
            )
            Fold(
                extractPredicate(exp, extractPermission(args.getOrNull(1)))
            )
        }
    }
}

val CallableEmbedding.isVerifyFunction: Boolean
    get() = isFormverPluginFunctionNamed(name = "verify")

fun CallableEmbedding.isFormverPluginFunctionNamed(className: String? = null, name: String): Boolean =
    this is FullySpecialKotlinFunction && NameMatcher.matchClassScope(this.embedName()) {
        ifPackageName(SpecialPackages.formver) {
            if (className == null) {
                ifNoReceiver {
                    ifFunctionName(name) {
                        return true
                    }
                }
            } else {
                ifClassName(className) {
                    ifFunctionName(name) {
                        return true
                    }
                }
            }
        }
        return false
    }
