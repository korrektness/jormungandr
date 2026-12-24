/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.linearization

import org.jetbrains.kotlin.formver.core.embeddings.types.contentsField
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.core.asPosition
import org.jetbrains.kotlin.formver.core.conversion.AlwaysSharedShape
import org.jetbrains.kotlin.formver.core.conversion.ElementColumn
import org.jetbrains.kotlin.formver.core.domains.OwnerMarkDomain
import org.jetbrains.kotlin.formver.core.domains.PublishedDomain
import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain.Companion.isOf
import org.jetbrains.kotlin.formver.core.domains.domainVar
import org.jetbrains.kotlin.formver.core.embeddings.SourceRole
import org.jetbrains.kotlin.formver.core.embeddings.asInfo
import org.jetbrains.kotlin.formver.core.embeddings.properties.FieldEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.GenericArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.PrimitiveArrayEmbedding
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.ast.Stmt
import org.jetbrains.kotlin.formver.viper.ast.Type
import org.jetbrains.kotlin.formver.viper.ast.eq
import org.jetbrains.kotlin.formver.viper.ast.ne

/** Checks that the shared object [subject], whose [property] the code is about to write, is not frozen. */
internal fun LinearizationContext.checkUnfrozen(subject: Exp, property: FirPropertySymbol) {
    val pos = source.asPosition
    val proof = SourceRole.Proof(KotlinCondition.ProofClause.OWNER_MARK_WRITE, property).asInfo
    addStatement { Stmt.Assert(typeResolver.sharedColumns.marks.live(OwnerMarkDomain.mark(subject), pos), pos, proof) }
}

/** Checks the same of the object that holds [array] in [property]. */
internal fun LinearizationContext.checkUnfrozenHolder(array: Exp, property: FirPropertySymbol) =
    checkUnfrozen(typeResolver.sharedColumns.holderOf(array, source.asPosition), property)

/** The contents of the owned [array] of the class of [column], whose folded predicate the program holds. */
private fun LinearizationContext.ownedContents(array: Exp, column: ElementColumn): Exp {
    val pos = source.asPosition
    val primitive = column.arrayClass
    val predicate = primitive?.uniquePredicateAccess(array, pos) ?: GenericArrayEmbedding.uniquePredicateAccess(array, pos)
    val field = if (primitive == null) GenericArrayEmbedding.contentsField else contentsField
    val saved = freshViperVar(Type.Seq(if (primitive == null) Type.Ref else Type.Int))
    addDeclaration(saved.decl())
    addStatement { Stmt.LocalVarAssign(saved.use(), Exp.Unfolding(predicate, array.fieldAccess(field, pos), pos), pos) }
    return saved.use()
}

/** Gives [column] the elements of the new [array], whose predicate the program holds and which no path denotes. */
internal fun LinearizationContext.shareNewElements(array: Exp, column: ElementColumn) {
    writeSharedContents(array, ownedContents(array, column), column)
    recordSharedWrite(column)
}

/**
 * Shares the new object [subject] of the class of [shape], whose fields and nested predicates the program holds: moves its
 * properties to the shared state and adds it to the published objects. The rules about it are checked at the next point
 * where other code may run.
 */
internal fun LinearizationContext.shareConstructed(subject: Exp, shape: AlwaysSharedShape) {
    val pos = source.asPosition
    val columns = typeResolver.sharedColumns
    val published = columns.published(pos)!!
    addStatement { Stmt.Inhale(Exp.Not(columns.isPublished(subject, pos), pos), pos) }
    shape.slot?.let { installToken(subject, it, Exp.FieldAccess(subject, it.toViper(), pos)) }
    for (field in shape.fields.filter { it != shape.slot && columns.tracks(it) }) {
        addStatement { columns.write(subject, field, Exp.FieldAccess(subject, field.toViper(), pos), pos) }
        recordSharedWrite(field)
    }
    for ((property, column) in shape.arrays.filter { (_, column) -> columns.tracksElements(column) }) {
        val array = property.valueOn(subject)
        shareNewElements(array, column)
        addStatement { Stmt.Inhale(columns.holderOf(array, pos) eq subject, pos) }
    }
    shape.mark?.let { mark -> addStatement { Stmt.Inhale(OwnerMarkDomain.mark(subject) eq mark(subject), pos) } }
    columns.unrelatedLawOwners(shape.type).forEach { owner -> addStatement { Stmt.Inhale(Exp.Not(subject isOf owner.runtimeType, pos), pos) } }
    recordSharedConstruction(shape.names)
    val after = freshViperVar(PublishedDomain.setType)
    addDeclaration(after.decl())
    addStatement { Stmt.Inhale(PublishedDomain.adds(published, after.use(), subject), pos) }
    addStatement { Stmt.FieldAssign(published as Exp.FieldAccess, after.use(), pos) }
}

/** Stores the new token [token] in the token slot [slot] of the shared [subject]. */
internal fun LinearizationContext.replaceToken(subject: Exp, slot: FieldEmbedding, token: Exp) {
    checkSharedLaws()
    installToken(subject, slot, token)
}

/** Puts the unique [token] in the token slot [slot] of [subject]. The rules about owner marks must hold before. */
private fun LinearizationContext.installToken(subject: Exp, slot: FieldEmbedding, token: Exp) {
    val pos = source.asPosition
    val columns = typeResolver.sharedColumns
    addStatement { Stmt.Inhale(columns.holderOf(token, pos) eq subject, pos) }
    addStatement { columns.write(subject, slot, token, pos) }
    val published = columns.published(pos)!!
    val unused = Exp.forall(domainVar("object", Type.Ref)) { value ->
        val mark = simpleTrigger { OwnerMarkDomain.mark(value) }
        assumption { PublishedDomain.contains(published, value) }
        mark ne token
    }
    (listOf(unused) + columns.tokenRuleConditions()).forEach { fact -> addStatement { Stmt.Inhale(fact, pos) } }
}
