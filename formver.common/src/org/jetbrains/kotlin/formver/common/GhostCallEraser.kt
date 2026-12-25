/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.common

import org.jetbrains.kotlin.backend.common.extensions.IrGenerationExtension
import org.jetbrains.kotlin.backend.common.extensions.IrPluginContext
import org.jetbrains.kotlin.ir.IrStatement
import org.jetbrains.kotlin.ir.declarations.IrModuleFragment
import org.jetbrains.kotlin.ir.declarations.IrSimpleFunction
import org.jetbrains.kotlin.ir.expressions.IrCall
import org.jetbrains.kotlin.ir.expressions.IrExpression
import org.jetbrains.kotlin.ir.expressions.impl.IrBlockImpl
import org.jetbrains.kotlin.ir.symbols.UnsafeDuringIrConstructionAPI
import org.jetbrains.kotlin.ir.util.hasAnnotation
import org.jetbrains.kotlin.ir.util.kotlinFqName
import org.jetbrains.kotlin.ir.util.resolveFakeOverride
import org.jetbrains.kotlin.ir.visitors.IrElementTransformerVoid
import org.jetbrains.kotlin.ir.visitors.transformChildrenVoid
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName

private val lemmaId = ClassId.topLevel(FqName("org.jetbrains.kotlin.formver.plugin.Lemma"))
private val erasedNames = setOf("verify", "preconditions").map { FqName("org.jetbrains.kotlin.formver.plugin.$it") }

/**
 * Removes the calls of `verify`, `preconditions` and `@Lemma` functions, with their receivers and arguments, and empties the
 * bodies of `@Lemma` functions. Conversion rejects an argument of such a call that has an effect (SPECIFICATIONS.md, "Lemmas").
 */
class GhostCallEraser : IrGenerationExtension {
    override fun generate(moduleFragment: IrModuleFragment, pluginContext: IrPluginContext) {
        moduleFragment.transformChildrenVoid(Eraser(pluginContext))
    }

    @OptIn(UnsafeDuringIrConstructionAPI::class)
    private class Eraser(private val context: IrPluginContext) : IrElementTransformerVoid() {
        private fun IrSimpleFunction.isLemma(): Boolean = (resolveFakeOverride() ?: this).hasAnnotation(lemmaId)

        override fun visitCall(expression: IrCall): IrExpression {
            val callee = expression.symbol.owner
            if (!callee.isLemma() && callee.kotlinFqName !in erasedNames) return super.visitCall(expression)
            return IrBlockImpl(expression.startOffset, expression.endOffset, context.irBuiltIns.unitType)
        }

        override fun visitSimpleFunction(declaration: IrSimpleFunction): IrStatement {
            if (declaration.isLemma()) declaration.body?.let {
                declaration.body = context.irFactory.createBlockBody(it.startOffset, it.endOffset)
            }
            return super.visitSimpleFunction(declaration)
        }
    }
}
