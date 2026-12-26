/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.locality.contract.plugin

import org.jetbrains.kotlin.formver.locality.plugin.Locality
import org.jetbrains.kotlin.formver.locality.plugin.LocalityIntersector
import org.jetbrains.kotlin.formver.locality.plugin.LocalityJudgment
import org.jetbrains.kotlin.formver.locality.plugin.LocalityUnifier
import org.jetbrains.kotlin.formver.type.contract.plugin.FunctionTypeFactJudgment
import org.jetbrains.kotlin.formver.type.contract.plugin.FunctionTypeFactUnifier
import org.jetbrains.kotlin.formver.type.contract.plugin.FunctionTypeFact

internal typealias LocalityContract = FunctionTypeFact<Locality>

internal val LocalityContractUnifier = FunctionTypeFactUnifier(LocalityIntersector, LocalityUnifier)

internal val LocalityContractJudgment = FunctionTypeFactJudgment(LocalityJudgment)
