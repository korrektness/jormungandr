/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.domains

import org.jetbrains.kotlin.formver.core.names.DomainName
import org.jetbrains.kotlin.formver.core.names.QualifiedDomainFuncName
import org.jetbrains.kotlin.formver.core.names.UnqualifiedDomainFuncName
import org.jetbrains.kotlin.formver.viper.ast.*

/** A number for the name of an enum entry. Entries with different numbers are different objects. */
internal object EnumEntryDomain : BuiltinDomain(DomainName("EnumEntry")) {
    val nameNumber = DomainFunc(
        QualifiedDomainFuncName(name, UnqualifiedDomainFuncName("entryNameNumber")),
        name, listOf(domainVar("entry", Type.Ref).decl()), emptyList(), Type.Int, false,
    )

    override val typeVars: List<Type.TypeVar> = emptyList()
    override val functions: List<DomainFunc> = listOf(nameNumber)
    override val axioms: List<DomainAxiom> = emptyList()
}
