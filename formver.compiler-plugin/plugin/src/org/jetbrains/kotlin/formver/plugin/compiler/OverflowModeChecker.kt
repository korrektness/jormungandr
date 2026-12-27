package org.jetbrains.kotlin.formver.plugin.compiler

import org.jetbrains.kotlin.diagnostics.DiagnosticReporter
import org.jetbrains.kotlin.fir.analysis.checkers.MppCheckerKind
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirFileChecker
import org.jetbrains.kotlin.fir.declarations.FirFile
import org.jetbrains.kotlin.formver.common.Failure
import org.jetbrains.kotlin.formver.common.FailureKind
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.common.reportFailure
import org.jetbrains.kotlin.formver.core.conversion.overflowSites

/** Reports integer operations that a wrapping mode and `@OverflowSensitive` both select. */
internal object OverflowModeChecker : FirFileChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirFile) {
        for ((call, operation) in context.session.overflowSites.conflicts(declaration)) {
            reporter.reportFailure(
                Failure(FailureKind.OVERFLOW_MODE_CONFLICT, call.source, KotlinCondition.OverflowModeConflict(operation))
            )
        }
    }
}
