// DIAGNOSTIC_KINDS
// Data class with nullable patch fields: absent fields keep their value.
import org.jetbrains.kotlin.formver.plugin.*

data <!VIPER_TEXT!>class Profile<!>(val name: String, val email: String?, val age: Int)
data <!VIPER_TEXT!>class ProfilePatch<!>(val name: String?, val email: String?)

fun <!VIPER_TEXT!>applyPatch<!>(profile: Profile, patch: ProfilePatch): Profile {
    postconditions<Profile> { result ->
        result.name == (patch.name ?: profile.name)
        result.email == (patch.email ?: profile.email)
        result.age == profile.age
    }
    return profile.copy(
        name = patch.name ?: profile.name,
        email = patch.email ?: profile.email,
    )
}

fun <!VIPER_TEXT!>applyPatchWrong<!>(profile: Profile, patch: ProfilePatch): Profile {
    postconditions<Profile> { result ->
        result.name == (patch.name ?: profile.name)
        result.email == (patch.email ?: profile.email)
        result.age == profile.age
    }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return profile.copy(
        name = patch.name ?: profile.name,
        email = patch.email,
    )<!>
}
