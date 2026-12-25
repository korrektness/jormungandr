import org.jetbrains.kotlin.formver.plugin.*

@ExternalFunction("external.effects.firstOf")
@Pure fun firstOfModel(a: IntArray, x: Int): Int = x

@ExternalFunction("external.effects.firstOfTwo")
@Pure fun firstOfTwoModel(a: IntArray, b: Int, x: Int): Int = x

@ExternalFunction("external.effects.firstOfAll")
@Pure fun firstOfAllModel(vararg arrays: IntArray, x: Int): Int = x
