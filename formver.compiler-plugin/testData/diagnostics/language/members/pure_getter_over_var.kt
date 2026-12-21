// DIAGNOSTIC_KINDS
// FULL_FILE_VERIFICATION
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Window<!> {
    private var position: Int = 0
    @Pure @get:Unique val current: Int <!VIPER_TEXT!>get<!>() = position

    @Unique @Borrowed fun <!VIPER_TEXT!>advance<!>() {
        preconditions { current < 100 }
        postconditions<Unit> { current == old(current) + 1 }
        position += 1
    }

    @Unique @Borrowed fun <!VIPER_TEXT!>wrongAdvance<!>() <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
        preconditions { current < 100 }
        postconditions<Unit> { current == old(current) + 2 }
        position += 1
    }<!>
}

<!VIPER_TEXT!>class SharedWindow<!> {
    private var position: Int = 0
    @Pure val current: Int <!VIPER_VERIFICATION_ERROR!><!VERIFICATION_SKIPPED!>get<!>() = <!UNSUPPORTED_OWNERSHIP!>position<!><!>
}
