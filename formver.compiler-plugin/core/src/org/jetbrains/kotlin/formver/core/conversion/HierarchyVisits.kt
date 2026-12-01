/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.plugin.Borrowed
import org.jetbrains.kotlin.formver.plugin.Unique

/** Tracks visited keys even if the primary set cannot represent a larger size. */
internal class HierarchyVisits<K> {
    private val keys: @Unique MutableSet<K> = mutableSetOf()
    private var overflow: Entry<K>? = null

    @Unique @Borrowed
    fun mark(key: K): Boolean {
        if (keys.size < Int.MAX_VALUE) return keys.add(key)
        if (keys.contains(key) || overflow?.contains(key) == true) return false
        overflow = Entry(key, overflow)
        return true
    }

    private class Entry<K>(private val key: K, private val next: Entry<K>?) {
        fun contains(key: K): Boolean {
            var entry: Entry<K>? = this
            while (entry != null) {
                if (key == entry.key) return true
                entry = entry.next
            }
            return false
        }
    }
}
