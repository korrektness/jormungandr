// FULL_JDK
// WITH_STDLIB
// EXTERNAL_TEST_LIBRARY: formver.compiler-plugin/testData/support/libraries/inheritedDefaults.kt

import external.defaults.*
import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>inheritedLibraryDefault<!>(n: Narrowed): Int = <!OPAQUE_CALL!>n.select(1)<!>
