/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.domains

import org.jetbrains.kotlin.formver.core.names.DomainName
import org.jetbrains.kotlin.formver.core.names.QualifiedDomainFuncName
import org.jetbrains.kotlin.formver.core.names.UnqualifiedDomainFuncName
import org.jetbrains.kotlin.formver.viper.ast.*

/** A rank for references linked by immutable constructor fields. */
internal object ReferenceDepthDomain : BuiltinDomain(DomainName("ReferenceDepth")) {
    private val depth = DomainFunc(
        QualifiedDomainFuncName(name, UnqualifiedDomainFuncName("depth")),
        name, listOf(domainVar("reference", Type.Ref).decl()), emptyList(), Type.Int, false,
    )

    override val typeVars: List<Type.TypeVar> = emptyList()
    override val functions: List<DomainFunc> = listOf(depth)
    override val axioms: List<DomainAxiom> = emptyList()

    fun of(reference: Exp): Exp = depth.toFuncApp(listOf(reference), Position.NoPosition, Info.NoInfo)
}
