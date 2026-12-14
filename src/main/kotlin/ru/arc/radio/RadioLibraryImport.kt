package ru.arc.radio

import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID

private const val IMPORTED_LIBRARY_BYTES = 512L * 1024 * 1024

/** Only normalized, fully validated tracks become visible to the catalog. */
internal class RadioLibraryImport(private val directory: Path) {
    fun import(url: String): String {
        val catalog = radioCatalogDirectory(directory, create = true) ?: throw IOException("Missing ArcRadio catalog")
        val raw = Files.createTempFile(catalog, ".radio-download-", ".tmp")
        try {
            RadioDownload.download(url, raw)
            val prepared = Files.createTempFile(catalog, ".radio-audio-", ".tmp")
            try {
                RadioAudioImport.normalize(raw, prepared)
                openRadioWave(prepared).use {
                    if (it.nextFrame() == null) throw RadioImportException("Загруженный трек пуст.")
                }
                return withRadioCatalogLock(catalog) {
                    checkQuota(catalog, Files.size(prepared))
                    val id = "import-${UUID.randomUUID().toString().take(12)}"
                    val destination = catalog.resolve("$id.wav")
                    if (Files.exists(destination, NOFOLLOW_LINKS)) throw IOException("ArcRadio track ID already exists")
                    Files.move(prepared, destination, ATOMIC_MOVE)
                    id
                }
            } finally {
                Files.deleteIfExists(prepared)
            }
        } finally {
            Files.deleteIfExists(raw)
        }
    }

    private fun checkQuota(catalog: Path, incomingBytes: Long) {
        var remaining = IMPORTED_LIBRARY_BYTES - incomingBytes
        Files.newDirectoryStream(catalog, "import-*.wav").use { entries ->
            for (path in entries) {
                if (remaining < 0) break
                val attributes = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
                if (attributes.isRegularFile) remaining -= attributes.size()
            }
        }
        if (remaining < 0) throw RadioImportException("Каталог загруженных треков заполнен.")
    }
}
