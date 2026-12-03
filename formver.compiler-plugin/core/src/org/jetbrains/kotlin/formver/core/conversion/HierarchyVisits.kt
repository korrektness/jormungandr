/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.plugin.Borrowed
import org.jetbrains.kotlin.formver.plugin.Unique

/** Tracks the keys a hierarchy walk has visited. */
internal class HierarchyVisits<K> {
    private val keys: @Unique MutableSet<K> = mutableSetOf()

    /** Records [key] as visited; returns whether it was not visited before. */
    @Unique @Borrowed
    fun mark(key: K): Boolean = keys.add(key)
}
