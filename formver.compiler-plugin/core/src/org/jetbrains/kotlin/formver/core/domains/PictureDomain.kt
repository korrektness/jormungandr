/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.domains

import org.jetbrains.kotlin.formver.core.names.DomainName
import org.jetbrains.kotlin.formver.core.names.QualifiedDomainFuncName
import org.jetbrains.kotlin.formver.core.names.UnqualifiedDomainFuncName
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.*

/** `Picture`, the values that the properties [columns] have on one object in one state. `view` makes a picture of them. */
class PictureDomain(private val columns: List<SymbolicName>) : BuiltinDomain(domainName) {
    companion object {
        private val domainName = DomainName("Picture")
        val pictureType = Type.Domain(domainName)

        private fun function(name: SymbolicName, args: List<Var>, result: Type) =
            DomainFunc(QualifiedDomainFuncName(domainName, name), domainName, args.map { it.decl() }, emptyList(), result, false)

        /** The value of the property with [column] in [picture]. */
        fun valueIn(picture: Exp, column: SymbolicName, pos: Position = Position.NoPosition): Exp =
            function(column, listOf(domainVar("picture", pictureType)), Type.Ref)(picture, pos = pos)
    }

    private val values = columns.indices.map { domainVar("value$it", Type.Ref) }
    private val view = function(UnqualifiedDomainFuncName("view"), values, pictureType)

    /** The picture with [contents], which has a value for each property in order. */
    fun of(contents: List<Exp>, pos: Position = Position.NoPosition): Exp = view.toFuncApp(contents, pos)

    override val typeVars: List<Type.TypeVar> = emptyList()
    override val functions: List<DomainFunc> =
        listOf(view) + columns.map { function(it, listOf(domainVar("picture", pictureType)), Type.Ref) }
    override val axioms: List<DomainAxiom> = AxiomListBuilder.build(this) {
        columns.zip(values).forEachIndexed { index, (column, value) ->
            axiom("viewed$index") {
                val picture = of(values.map { it.use() })
                Exp.Forall(values.map { it.decl() }, listOf(Exp.Trigger(listOf(picture))), valueIn(picture, column) eq value.use())
            }
        }
    }
}
