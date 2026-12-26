/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.plugin.compiler

import org.jetbrains.kotlin.formver.common.LogLevel
import org.jetbrains.kotlin.formver.core.conversion.ProgramConverter
import org.jetbrains.kotlin.formver.viper.SiliconFrontend
import org.jetbrains.kotlin.formver.viper.ast.Program
import org.jetbrains.kotlin.formver.viper.ast.registerAllNames

/** A Viper program in SnaKt's own syntax tree, [program], and in Silicon's, [silver]. */
internal data class EmittedProgram(val program: Program, val silver: viper.silver.ast.Program)

/**
 * The Viper program of this converter: linearized, with its names resolved, and checked for consistency. Call it after
 * [ProgramConverter.validateAll] reported no conversion error. [dump] receives the Viper text that [logLevel] selects, if
 * any, before the consistency check, so that a program that fails the check is still shown.
 */
internal fun ProgramConverter.emitProgram(logLevel: LogLevel = LogLevel.ONLY_WARNINGS, dump: (String) -> Unit = {}): EmittedProgram {
    linearizeAll()
    val program = buildProgram()
    with(nameResolver) { program.registerAllNames() }
    nameResolver.resolve()
    val shown = when (logLevel) {
        LogLevel.ONLY_WARNINGS -> null
        LogLevel.SHORT_VIPER_DUMP -> program.toShort().withoutPredicates()
        LogLevel.SHORT_VIPER_DUMP_WITH_PREDICATES -> program.toShort()
        LogLevel.FULL_VIPER_DUMP -> program
    }
    shown?.let { dump(with(nameResolver) { it.toDebugOutput() }) }
    val silver = with(nameResolver) { program.toSilver() }
    SiliconFrontend.checkConsistency(silver)
    return EmittedProgram(program, silver)
}
