// FULL_JDK
// WITH_STDLIB
// EXTERNAL_SPEC: formver.compiler-plugin/plugin/resources/external-specs/Strings.kt

import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>substringBasics<!>() {
    val middle = "hello".substring(1, 4)
    verify(middle.length == 3)
    verify(middle[0] == 'e' && middle[2] == 'l')
    val suffix = "hello".substring(3)
    verify(suffix.length == 2 && suffix[1] == 'o')
    val empty = "hello".substring(5, 5)
    verify(empty.length == 0)
}

fun <!VIPER_TEXT!>substringBounds<!>() {
    <!POSSIBLE_INDEX_OUT_OF_BOUND!>"hello".substring(2, 6)<!>
}

fun <!VIPER_TEXT!>substringWrongCharacter<!>() {
    val middle = "hello".substring(1, 4)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>middle[0] == 'h'<!>)
}

fun <!VIPER_TEXT!>firstAndLast<!>(s: String): Boolean {
    postconditions<Boolean> { result -> result implies (s.length > 0 && s[0] == '"' && s[s.length - 1] == '"') }
    if (s.isEmpty()) return false
    return s.first() == '"' && s.last() == '"'
}

fun <!VIPER_TEXT!>firstReturnsOnlyWhenNotEmpty<!>(s: String): Char {
    postconditions<Char> { s.length > 0 }
    return s.first()
}

fun <!VIPER_TEXT!>firstIsNotSecond<!>(s: String): Char {
    preconditions { s.length > 1 }
    postconditions<Char> { result -> result == s[1] }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return s.first()<!>
}

fun <!VIPER_TEXT!>lastIsNotFirst<!>(s: String): Char {
    preconditions { s.length > 1 }
    postconditions<Char> { result -> result == s[0] }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return s.last()<!>
}

fun <!VIPER_TEXT!>firstOfOtherSequence<!>(s: CharSequence): Char {
    postconditions<Char> { result -> result == 'a' }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return s.first()<!>
}

fun <!VIPER_TEXT!>firstThrowsOnlyWhenEmpty<!>(s: String): Char {
    throwsOnlyIf { s.length == 0 }
    return s.first()
}

fun <!VIPER_TEXT!>lastMayThrow<!>(s: String): Char {
    throwsOnlyIf { false }
    return <!THROWS_CONDITION_NOT_ESTABLISHED!>s.last()<!>
}

fun <!VIPER_TEXT!>toStringOfString<!>(s: String): String {
    postconditions<String> { result -> result == s }
    return s.<!REDUNDANT_CALL_OF_CONVERSION_METHOD!>toString()<!>
}

fun <!VIPER_TEXT!>toStringOfStringIsNotAnother<!>(s: String, t: String): String {
    postconditions<String> { result -> result == t }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return s.<!REDUNDANT_CALL_OF_CONVERSION_METHOD!>toString()<!><!>
}
