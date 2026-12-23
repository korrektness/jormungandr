package external.models

import org.jetbrains.kotlin.formver.plugin.*

@ExternalSpec("kotlin.collections.Set")
interface SetModel<out E> {
    @Pure @Unique fun contains(element: @UnsafeVariance E): Boolean
}
