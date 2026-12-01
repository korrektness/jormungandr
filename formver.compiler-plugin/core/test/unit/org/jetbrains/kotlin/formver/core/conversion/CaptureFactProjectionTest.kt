/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import net.jqwik.api.Example
import org.jetbrains.kotlin.formver.core.names.FixedViperName
import org.jetbrains.kotlin.formver.viper.ast.Declaration
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.ast.Type
import kotlin.test.assertEquals
import kotlin.test.assertIs

class CaptureFactProjectionTest {
    @Example
    fun `nested quantifiers rewrite only free values in bodies and triggers`() {
        val outer = Exp.LocalVar(FixedViperName("outer"), Type.Int)
        val inner = Exp.LocalVar(FixedViperName("inner"), Type.Int)
        val captured = Exp.LocalVar(FixedViperName("captured"), Type.Int)
        val outerTerm = Exp.FuncApp(FixedViperName("outerTerm"), listOf(outer, captured), Type.Int)
        val innerTerm = Exp.FuncApp(FixedViperName("innerTerm"), listOf(outer, inner, captured), Type.Int)
        val condition = Exp.EqCmp(innerTerm, captured)
        val exists = Exp.Exists(listOf(Declaration.LocalVarDecl(inner.name, inner.type)), listOf(Exp.Trigger(listOf(innerTerm))), condition)
        val forall = Exp.Forall(listOf(Declaration.LocalVarDecl(outer.name, outer.type)), listOf(Exp.Trigger(listOf(outerTerm))), exists)
        val replacement = Exp.IntLit(3)
        val replacements = mapOf(
            listOf(outer.name) to Exp.IntLit(1),
            listOf(inner.name) to Exp.IntLit(2),
            listOf(captured.name) to replacement,
        )

        val rewritten = assertIs<Exp.Forall>(forall.rewriteCaptureValues(replacements))
        val rewrittenExists = assertIs<Exp.Exists>(rewritten.exp)
        val expectedInnerTerm = innerTerm.copy(args = listOf(outer, inner, replacement))
        assertEquals(listOf(outerTerm.copy(args = listOf(outer, replacement))), rewritten.triggers.single().exps)
        assertEquals(listOf(expectedInnerTerm), rewrittenExists.triggers.single().exps)
        assertEquals(Exp.EqCmp(expectedInnerTerm, replacement), rewrittenExists.exp)
    }
}
