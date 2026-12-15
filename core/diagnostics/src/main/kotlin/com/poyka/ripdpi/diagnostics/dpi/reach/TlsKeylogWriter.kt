package com.poyka.ripdpi.diagnostics.dpi.reach

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files

private const val MillisPerSecond = 1_000L

data class KeylogRetentionPolicy(
    val hoursToKeep: Int = DefaultHoursToKeep,
) {
    val maxAgeMs: Long = hoursToKeep.coerceAtLeast(0) * HourMs

    private companion object {
        private const val DefaultHoursToKeep = 24
        private const val HourMs = 60L * 60L * 1_000L
    }
}

class TlsKeylogWriter(
    private val path: File,
) {
    private val mutex = Mutex()

    suspend fun append(
        label: String,
        clientRandom: String,
        secret: String,
    ) {
        mutex.withLock {
            path.parentFile?.mkdirs()
            FileOutputStream(path, true).use { output ->
                output.write("$label $clientRandom $secret\n".toByteArray(Charsets.US_ASCII))
            }
        }
    }

    suspend fun rotate(timestampSeconds: Long): File =
        mutex.withLock {
            path.parentFile?.mkdirs()
            if (!path.exists()) path.writeText("")
            val destination = File("${path.absolutePath}.$timestampSeconds")
            val rotated =
                if (destination.exists()) File("$destination.${java.util.UUID.randomUUID()}") else destination
            check(path.renameTo(rotated)) { "Failed to rotate TLS keylog file" }
            path.writeText("")
            rotated
        }

    fun purgeOld(
        nowMs: Long = System.currentTimeMillis(),
        retention: KeylogRetentionPolicy = KeylogRetentionPolicy(),
    ): List<File> {
        val parent = path.parentFile ?: return emptyList()
        val prefix = "${path.name}."
        return parent
            .listFiles()
            .orEmpty()
            .filter { file -> file.name.startsWith(prefix) }
            .filter { file -> nowMs - file.lastModified() > retention.maxAgeMs }
            .filter { file -> file.delete() }
    }
}

fun diagnosticTlsKeylogDirectory(appFilesDir: File): File = appFilesDir.canonicalFile.resolve("keylogs")

fun purgeExpiredDiagnosticKeylogs(
    appFilesDir: File,
    nowMs: Long = System.currentTimeMillis(),
) {
    val directory = diagnosticTlsKeylogDirectory(appFilesDir)
    if (!directory.exists()) return
    check(!Files.isSymbolicLink(directory.toPath()) && directory.canonicalFile == directory)
    val cutoff = nowMs - KeylogRetentionPolicy().maxAgeMs
    checkNotNull(directory.listFiles()).forEach { file ->
        if (!Files.isSymbolicLink(file.toPath()) && file.isFile && file.lastModified() <= cutoff) {
            Files.deleteIfExists(file.toPath())
        }
    }
}

class TlsKeylogPathValidator(
    private val appFilesDir: File,
) {
    fun validate(path: String): String {
        val directory = diagnosticTlsKeylogDirectory(appFilesDir)
        val requested = File(path)
        val candidate = requested.canonicalFile
        require(
            directory.canonicalFile == directory &&
                !Files.isSymbolicLink(requested.toPath()) &&
                candidate.parentFile == directory &&
                (!candidate.exists() || candidate.isFile),
        ) { "TLS keylog path must name a file in the app keylogs directory" }
        return candidate.absolutePath
    }
}

data class TlsKeylogFinalizationResult(
    val rotatedFile: File,
    val purgedFiles: List<File>,
)

class TlsKeylogRunFinalizer(
    private val nowSeconds: () -> Long = { System.currentTimeMillis() / MillisPerSecond },
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val retention: KeylogRetentionPolicy = KeylogRetentionPolicy(),
) {
    suspend fun finishRun(path: String): TlsKeylogFinalizationResult? {
        if (path.isBlank()) return null

        val writer = TlsKeylogWriter(File(path))
        val rotated = writer.rotate(timestampSeconds = nowSeconds())
        val purged = writer.purgeOld(nowMs = nowMs(), retention = retention)
        return TlsKeylogFinalizationResult(rotatedFile = rotated, purgedFiles = purged)
    }
}
