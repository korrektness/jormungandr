/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.common

object FormalVerificationPluginNames {
    const val PLUGIN_ID = "org.jetbrains.kotlin.formver"
    const val LOG_LEVEL_OPTION_NAME = "log_level"
    const val ERROR_STYLE_NAME = "error_style"
    const val CONVERSION_TARGETS_SELECTION_OPTION_NAME = "conversion_targets_selection"
    const val VERIFICATION_TARGETS_SELECTION_OPTION_NAME = "verification_targets_selection"
    const val COUNTEREXAMPLES_OPTION_NAME = "counterexamples"
    const val VERIFICATION_CACHE_DIRECTORY_OPTION_NAME = "verification_cache_directory"
    const val VERIFICATION_CACHE_REPORT_OPTION_NAME = "verification_cache_report"
    const val VERIFICATION_TIMEOUT_OPTION_NAME = "verification_timeout"
    const val VERIFICATION_WORKERS_OPTION_NAME = "verification_workers"
    const val DUMP_UNIQUENESS_CFG_OPTION_NAME = "dump_uniqueness_cfg"
    const val EXTERNAL_SPEC_OPTION_NAME = "external_spec"
    const val TRUST_REPORT_OPTION_NAME = "trust_report"
    const val DECLARATION_REPORT_OPTION_NAME = "declaration_report"
    const val OVERFLOW_CHECKS_OPTION_NAME = "overflow_checks"
    const val VERIFY_ONLY_OPTION_NAME = "verify_only"
    const val EXCEPTION_FREE_BY_DEFAULT_OPTION_NAME = "exception_free_by_default"
}
