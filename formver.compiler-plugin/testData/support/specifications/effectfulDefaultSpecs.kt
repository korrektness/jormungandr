import org.jetbrains.kotlin.formver.plugin.*

@ExternalFunction("external.effects.firstOf")
@Pure fun firstOfModel(a: IntArray, x: Int): Int = x
