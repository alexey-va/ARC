package ru.arc.radio

import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.util.UUID

private const val IMPORTED_LIBRARY_BYTES = 512L * 1024 * 1024

/** Only normalized, fully validated tracks become visible to the catalog. One worker owns imports. */
internal class RadioLibraryImport(private val directory: Path) {
    fun import(url: String): String {
        Files.createDirectories(directory)
        if (!Files.isDirectory(directory, NOFOLLOW_LINKS)) throw IOException("Invalid ArcRadio catalog directory")
        val id = "import-${UUID.randomUUID().toString().take(12)}"
        val raw = Files.createTempFile(directory, ".radio-download-", ".tmp")
        try {
            RadioDownload.download(url, raw)
            val prepared = Files.createTempFile(directory, ".radio-audio-", ".tmp")
            try {
                RadioAudioImport.normalize(raw, prepared)
                val used = Files.newDirectoryStream(directory, "import-*.wav").use { entries ->
                    entries.filter { Files.isRegularFile(it, NOFOLLOW_LINKS) }.sumOf(Files::size)
                }
                if (used + Files.size(prepared) > IMPORTED_LIBRARY_BYTES) {
                    throw RadioImportException("Каталог загруженных треков заполнен.")
                }
                openRadioWave(prepared).use {
                    if (it.nextFrame() == null) throw RadioImportException("Загруженный трек пуст.")
                }
                Files.move(prepared, directory.resolve("$id.wav"), ATOMIC_MOVE)
                return id
            } finally {
                Files.deleteIfExists(prepared)
            }
        } finally {
            Files.deleteIfExists(raw)
        }
    }
}
