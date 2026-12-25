package external.models

import org.jetbrains.kotlin.formver.plugin.*

@ExternalSpec("external.library.Gauge")
interface SharedGaugeModel {
    @SpecOf("read") fun readSpec() {
        postconditions<Int> { result -> result > 0 }
        throwsOnlyIf { false }
    }
    fun read(): Int
}
