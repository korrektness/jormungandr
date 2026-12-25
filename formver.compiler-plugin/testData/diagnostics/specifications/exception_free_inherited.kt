// DIAGNOSTIC_KINDS
// VACUOUS: ThrowingBase.run run EXIT
// EXCEPTION_FREE_BY_DEFAULT
// FULL_JDK
import org.jetbrains.kotlin.formver.plugin.*

interface Task { fun <!VIPER_TEXT!>run<!>() }
<!OVERRIDE_NOT_REFINING, VIPER_TEXT!>class ForwardsRunnable<!>(r: Runnable) : Task, Runnable by r
<!VIPER_TEXT!>class ForwardsTask<!>(t: Task) : Task by t
interface MayThrow {
    fun <!VIPER_TEXT!>run<!>()
    @SpecOf("run") fun runSpec() { throwsOnlyIf { true } }
}
<!OVERRIDE_NOT_REFINING, VIPER_TEXT!>class ForwardsThrowing<!>(t: MayThrow) : Task, MayThrow by t
open <!VIPER_TEXT!>class ThrowingBase<!> {
    fun <!VIPER_TEXT!>run<!>() {
        throwsOnlyIf { true }
        throw RuntimeException()
    }
}
<!OVERRIDE_NOT_REFINING, VIPER_TEXT!>class InheritsThrowing<!> : ThrowingBase(), Task
