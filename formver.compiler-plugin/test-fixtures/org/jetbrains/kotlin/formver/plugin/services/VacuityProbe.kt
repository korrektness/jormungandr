/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.plugin.services

import org.jetbrains.kotlin.formver.viper.errors.VerificationError
import org.jetbrains.kotlin.formver.viper.errors.VerifierError
import org.jetbrains.kotlin.formver.viper.seqOf
import org.jetbrains.kotlin.formver.viper.toScalaSeq
import org.jetbrains.kotlin.test.services.TestService
import org.jetbrains.kotlin.test.services.TestServices
import org.jetbrains.kotlin.test.services.assertions
import org.jetbrains.kotlin.test.services.moduleStructure
import scala.jdk.javaapi.CollectionConverters
import viper.silver.ast.FalseLit
import viper.silver.ast.Method
import viper.silver.ast.`NoTrafos$`
import viper.silver.ast.Program
import viper.silver.ast.Seqn
import viper.silver.ast.SimpleInfo
import viper.silver.ast.Stmt
import viper.silver.ast.VirtualPosition
import viper.silver.plugin.standard.refute.Refute
import java.nio.file.Files
import java.nio.file.Path

/**
 * The vacuity check: every method body gets `refute false` at its entry and at its end. A probe that fails shows
 * that the verifier holds contradictory facts there, so every assertion after it verifies vacuously.
 *
 * Enabled by the `formver.vacuityReport` system property. [VacuityContextCollector] compares the probes that failed in
 * declarations whose verification otherwise succeeds with the marks of the test data file, and the directory the
 * property names collects its disagreements and the probed programs.
 */
object VacuityProbe {
    enum class Point { ENTRY, EXIT }

    private const val MARKER = "vacuity-probe"

    /** A probe's comment: [MARKER], its [Point], and its method's name. */
    private const val COMMENT_SIZE = 3

    val report: Path? = System.getProperty("formver.vacuityReport")?.let { Path.of(it) }

    fun probe(program: Program): Program = program.copy(
        program.domains(), program.fields(), program.functions(), program.predicates(),
        CollectionConverters.asJava(program.methods()).map(::probe).toScalaSeq(),
        program.extensions(), program.pos(), program.info(), program.errT(),
    )

    private fun probe(method: Method): Method {
        if (method.body().isEmpty) return method
        val body: Seqn = method.body().get()
        val stmts = listOf(refute(method, Point.ENTRY), body, refute(method, Point.EXIT))
        val probed = Seqn(stmts.toScalaSeq(), seqOf(), body.pos(), body.info(), body.errT())
        return method.copy(
            method.name(), method.formalArgs(), method.formalReturns(), method.pres(), method.posts(),
            scala.Option.apply(probed), method.pos(), method.info(), method.errT(),
        )
    }

    // RefutePlugin matches a refutation to its outcome by position, so each probe needs a position of its own.
    private fun refute(method: Method, point: Point): Stmt {
        val info = SimpleInfo(seqOf(MARKER, point.name, method.name()))
        val pos = VirtualPosition("$MARKER ${point.name} ${method.name()}")
        return Refute(FalseLit(pos, info, `NoTrafos$`.`MODULE$`), pos, info, `NoTrafos$`.`MODULE$`)
    }

    data class Hit(val method: String, val point: Point)

    /** The probe that [error] reports as failed, or null when [error] is not a probe's. */
    fun hitOf(error: VerifierError): Hit? {
        val node = (error as? VerificationError)?.result?.offendingNode() as? Refute ?: return null
        val comment = (node.info() as? SimpleInfo)?.comment()?.let { CollectionConverters.asJava(it) } ?: return null
        if (comment.size != COMMENT_SIZE || comment[0] != MARKER) return null
        return Hit(comment[2], Point.valueOf(comment[1]))
    }

    /** Saves the probed [programs] of a declaration with a contradictory context, for rerunning in Viper. */
    fun save(directory: Path, testFile: String, method: String, programs: List<Program>) {
        Files.createDirectories(directory)
        val stem = testFile.replace('/', '_')
        programs.forEachIndexed { index, program ->
            Files.writeString(directory.resolve("$stem.$method.$index.vpr"), program.toString())
        }
    }
}

/**
 * The contradictory contexts of one test. Each needs a line `// VACUOUS: <declaration> <method> <ENTRY|EXIT>` in the
 * test data file, and each such line needs its context.
 */
class VacuityContextCollector(private val testServices: TestServices) : TestService {
    private val found = mutableListOf<String>()

    fun record(declaration: String, hits: List<VacuityProbe.Hit>) {
        found += hits.map { "$MARK $declaration ${it.method} ${it.point}" }
    }

    /** Fails the test, and lists the disagreements in [directory], unless the marks match the recorded contexts. */
    fun assertMarked(directory: Path) {
        val testDataFile = testServices.moduleStructure.originalTestDataFiles.first()
        val marked = testDataFile.readLines().map(String::trim).filter { it.startsWith(MARK) }
        val unmarked = found.toMutableList().apply { marked.forEach(::remove) }
        val stale = marked.toMutableList().apply { found.forEach(::remove) }
        val disagreements = unmarked.map { "unmarked\t$it" } + stale.map { "not contradictory\t$it" }
        val lines = disagreements.map { "${testDataFile.path}\t$it" }
        if (lines.isNotEmpty()) {
            Files.createDirectories(directory)
            Files.write(directory.resolve("${testDataFile.path.replace('/', '_')}.tsv"), lines)
        }
        testServices.assertions.assertTrue(lines.isEmpty()) {
            lines.joinToString("\n", prefix = "Vacuity marks disagree:\n")
        }
    }

    private companion object {
        const val MARK = "// VACUOUS:"
    }
}
