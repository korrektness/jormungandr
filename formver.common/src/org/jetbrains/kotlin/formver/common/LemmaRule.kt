package org.jetbrains.kotlin.formver.common

/** A requirement on the declaration of a `@Lemma` function. */
enum class LemmaRule { RESULT_TYPE, PURE, OVERRIDABLE, INLINE, OPERATOR, LOCAL, BODY }
