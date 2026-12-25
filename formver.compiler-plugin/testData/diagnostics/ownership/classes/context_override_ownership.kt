// UNIQUE_CHECK_ONLY
// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

class Payload

interface Lender {
    context(payload: @Unique @Borrowed Payload)
    fun inspect()
}

class Explicit : Lender {
    context(payload: <!OVERRIDE_UNIQUENESS_MISMATCH!>Payload<!>)
    override fun inspect() {}
}

open class Shared {
    context(payload: Payload)
    fun inspect() {}
}

<!OVERRIDE_UNIQUENESS_MISMATCH!>class Inherited : Shared(), Lender<!>
