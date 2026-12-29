// FULL_JDK

import org.jetbrains.kotlin.formver.plugin.*

open <!VIPER_TEXT!>class Base<!> {
    open fun <!VIPER_TEXT!>positive<!>(x: Int): Int {
        preconditions { x > 0 }
        postconditions<Int> { result -> result > 0 }
        return x
    }
}

<!VIPER_TEXT!>class StrongerPrecondition<!> : Base() {
    override fun <!OVERRIDE_NOT_REFINING, VIPER_TEXT!>positive<!>(x: Int): Int {
        preconditions { x > 1 }
        postconditions<Int> { result -> result > 0 }
        return x
    }
}

<!VIPER_TEXT!>class WeakerPostcondition<!> : Base() {
    override fun <!OVERRIDE_NOT_REFINING, VIPER_TEXT!>positive<!>(x: Int): Int {
        preconditions { x > 0 }
        postconditions<Int> { result -> result >= 0 }
        return x - 1
    }
}

<!VIPER_TEXT!>class InheritedViolated<!> : Base() {
    override fun <!VIPER_TEXT!>positive<!>(x: Int): Int {
        <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return x - 1<!>
    }
}

interface Unspecified {
    fun <!VIPER_TEXT!>narrowed<!>(x: Int)
}

<!VIPER_TEXT!>class NarrowsUnspecified<!> : Unspecified {
    override fun <!OVERRIDE_NOT_REFINING, VIPER_TEXT!>narrowed<!>(x: Int) {
        preconditions { x > 0 }
        verify(x > 0)
    }
}

<!VIPER_TEXT!>class PromisesMore<!> : Unspecified {
    override fun <!VIPER_TEXT!>narrowed<!>(x: Int) {
        throwsOnlyIf { false }
    }
}

interface NarrowsAbstractly : Unspecified {
    @SpecOf("narrowed") fun narrowedSpec(x: Int) { preconditions { x > 0 } }
    override fun <!OVERRIDE_NOT_REFINING, VIPER_TEXT!>narrowed<!>(x: Int)
}

interface Specified {
    @SpecOf("narrowed") fun narrowedSpec(x: Int) { preconditions { x > 0 } }
    fun <!VIPER_TEXT!>narrowed<!>(x: Int)
}

interface Both : Unspecified, Specified

<!VIPER_TEXT!>class NarrowsOneOfBoth<!> : Both {
    override fun <!OVERRIDE_NOT_REFINING, VIPER_TEXT!>narrowed<!>(x: Int) { verify(x > 0) }
}

<!VIPER_TEXT!>class NarrowsLibrary<!> : Runnable {
    override fun <!OVERRIDE_NOT_REFINING, VIPER_TEXT!>run<!>() {
        preconditions { false }
        verify(false)
    }
}

fun interface Source {
    fun <!VIPER_TEXT!>invoke<!>(): Int
    @GhostObserver @Pure fun <!VIPER_TEXT!>value<!>(): Int = ghostObserver()
}

fun <!VIPER_TEXT!>narrowsInLambda<!>(): Source = Source <!OVERRIDE_NOT_REFINING!>{
    exposes(Source::class) { value() == 1 }
    preconditions { false }
    verify(false)
    1
}<!>
