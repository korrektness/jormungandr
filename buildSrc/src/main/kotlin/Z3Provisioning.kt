import org.gradle.api.GradleException
import java.io.File
import java.net.URI
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * Provides the Z3 binary that Silicon runs during verification tests: the one `Z3_EXE` names when that is an
 * absolute path to a regular file, otherwise the pinned official release, downloaded once and cached under the
 * Gradle user home.
 */
object Z3Provisioning {
    /** The version of the pinned release. */
    const val VERSION = "4.16.0"

    private class Release(val name: String, val sha256: String, val exe: String)

    private fun release(): Release {
        val os = System.getProperty("os.name")
        val arm = when (System.getProperty("os.arch")) {
            "amd64", "x86_64" -> false
            "aarch64" -> true
            else -> throw GradleException("No Z3 $VERSION release for $os/${System.getProperty("os.arch")}.")
        }
        return when {
            os.startsWith("Linux") && arm ->
                Release("z3-$VERSION-arm64-glibc-2.38", "87fcd963d3eecb0f12cf1c3ef0ad74e84a3a7bd3caed5d94445645ef94ae6274", "z3")
            os.startsWith("Linux") ->
                Release("z3-$VERSION-x64-glibc-2.39", "7288c49a5bd6dbafd7b0b0d1f65956b91672da24b08f09242919af159be3418e", "z3")
            os.startsWith("Mac") && arm ->
                Release("z3-$VERSION-arm64-osx-15.7.3", "41828fa07d5cb77bfaee326e8e6dac074f26329c09c633f9e66012bb917cf8ae", "z3")
            os.startsWith("Mac") ->
                Release("z3-$VERSION-x64-osx-15.7.3", "d95519c4f3ed9393bb5f996e514c8f177bb148989bdfc32e95587f0307c4e7b0", "z3")
            os.startsWith("Windows") && arm ->
                Release("z3-$VERSION-arm64-win", "f98dd099a69ae9784a13eec76eeced12aa733f4f30389b5ddc724c4c21747e94", "z3.exe")
            os.startsWith("Windows") ->
                Release("z3-$VERSION-x64-win", "de4d813e47202394a093547dbdb5699ee076529aa853463e007539775cd7e836", "z3.exe")
            else -> throw GradleException("No Z3 $VERSION release for $os.")
        }
    }

    /** Returns the absolute path of the Z3 binary, downloading the pinned release into [gradleUserHome] if needed. */
    fun z3Exe(gradleUserHome: File, z3ExeEnv: String?): File {
        z3ExeEnv?.let(::File)?.takeIf { it.isAbsolute && it.isFile }?.let { return it }

        val release = release()
        val installDir = gradleUserHome.resolve("formver/z3/${release.name}")
        val exe = installDir.resolve("bin/${release.exe}")
        if (exe.isFile) return exe

        val parent = installDir.parentFile.apply { mkdirs() }
        val tmpDir = Files.createTempDirectory(parent.toPath(), "${release.name}-").toFile()
        try {
            val zip = tmpDir.resolve("${release.name}.zip")
            val url = "https://github.com/Z3Prover/z3/releases/download/z3-$VERSION/${release.name}.zip"
            downloadZip(url, zip)
            val actual = MessageDigest.getInstance("SHA-256").digest(zip.readBytes()).joinToString("") { "%02x".format(it) }
            if (actual != release.sha256) {
                throw GradleException("Checksum mismatch for $url: expected ${release.sha256}, got $actual.")
            }
            val extracted = tmpDir.resolve("extracted")
            unzip(zip, extracted)
            val extractedExe = extracted.resolve("${release.name}/bin/${release.exe}")
            if (!extractedExe.setExecutable(true)) throw GradleException("Cannot make $extractedExe executable.")
            try {
                Files.move(extracted.resolve(release.name).toPath(), installDir.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (e: FileSystemException) {
                // The move fails when a concurrent build installed the same release first; that install is used.
                if (!exe.isFile) throw e
            }
        } finally {
            tmpDir.deleteRecursively()
        }
        return exe
    }

    private fun downloadZip(url: String, zip: File) {
        URI(url).toURL().openStream().use { input -> zip.outputStream().use { input.copyTo(it) } }
    }

    private fun unzip(zip: File, target: File) {
        val root = target.canonicalFile
        ZipInputStream(zip.inputStream().buffered()).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                val out = root.resolve(entry.name).canonicalFile
                if (!out.startsWith(root)) throw GradleException("Zip entry ${entry.name} escapes $root.")
                if (entry.isDirectory) {
                    out.mkdirs()
                } else {
                    out.parentFile.mkdirs()
                    out.outputStream().use { input.copyTo(it) }
                }
            }
        }
    }
}
