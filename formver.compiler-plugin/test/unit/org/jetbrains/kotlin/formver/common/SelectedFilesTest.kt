/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.common

import kotlin.test.Test
import kotlin.test.assertEquals

class SelectedFilesTest {
    private val paths = listOf("/repo/src/ledger/Account.kt", "/repo/src/ledger/inner/Rate.kt", "/repo/src/Main.kt")

    @Test
    fun `patterns select whole paths and report those without a match`() {
        val selected = SelectedFiles(listOf("**/ledger/*.kt", "Main.kt"))
        assertEquals(listOf(paths[0]), paths.filter { it in selected })
        assertEquals(listOf("Main.kt"), selected.unmatchedPatterns(paths))
    }

    @Test
    fun `no pattern selects every file`() {
        assertEquals(paths, paths.filter { it in SelectedFiles.ALL })
    }
}
