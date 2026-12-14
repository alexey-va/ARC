package ru.arc.radio

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS

class RadioCatalogTest : FreeSpec({
    "all three backends see the same tracks and saved stations" {
        withSharedCatalog { base, catalog ->
            Files.write(catalog.resolve("Intro.wav"), pcmWave())
            Files.createSymbolicLink(catalog.resolve("Linked.wav"), catalog.resolve("Intro.wav"))
            val spawn = RadioStations(base.resolve("classic/./plugins/ARC/radio-tracks"))
            val survival = RadioStations(catalogPath(base, "classic_survival"))
            val parkour = RadioStations(catalogPath(base, "parkour"))
            val station = RadioStation("Русское\u00A0радио", "https://radio.example.org/live.mp3")

            spawn.list() shouldBe emptyList()
            Files.exists(catalog.resolve(".radio-catalog.lock")) shouldBe false
            spawn.save(station)
            survival.list() shouldBe listOf(station)
            parkour.list() shouldBe listOf(station)
            parkour.remove(station)
            spawn.list() shouldBe emptyList()
            for (server in listOf("classic", "classic_survival", "parkour")) {
                val tracks = RadioTracks(catalogPath(base, server))
                tracks.ids() shouldBe listOf("Intro")
                tracks.open("Intro").use { it.nextFrame()?.first() shouldBe 7.toShort() }
                shouldThrow<IOException> { tracks.open("Linked").close() }
            }
        }
    }

    "read and import reject redirected or broken catalog roots" {
        withSharedCatalog { base, catalog ->
            val spawn = catalogPath(base, "classic")
            val other = Files.createDirectory(catalog.parent.resolve("other"))
            Files.write(other.resolve("Intro.wav"), pcmWave())
            assertInvalidCatalog(base.resolve("classic/../classic/plugins/ARC/radio-tracks"))

            Files.delete(spawn)
            Files.createSymbolicLink(spawn, Path.of("../../../shared/other"))
            assertInvalidCatalog(spawn)

            Files.delete(spawn)
            Files.createSymbolicLink(spawn, Path.of("../../../shared/arc-radio"))
            Files.delete(catalog)
            assertInvalidCatalog(spawn)
            Files.exists(catalog) shouldBe false

            Files.createSymbolicLink(catalog, other)
            assertInvalidCatalog(spawn)

            Files.move(catalog.parent, base.resolve("redirected"))
            Files.createSymbolicLink(catalog.parent, Path.of("redirected"))
            Files.delete(catalog)
            Files.createDirectory(catalog)
            assertInvalidCatalog(spawn)
        }
    }

    "station and lock files cannot be symlinks" {
        withSharedCatalog { base, catalog ->
            val stations = RadioStations(catalogPath(base, "parkour"))
            val oldRows = "Прежняя\thttps://radio.example.org/old.mp3\n"
            val outside = Files.writeString(base.resolve("outside.tsv"), oldRows)
            val station = RadioStation("Новая", "https://radio.example.org/new.mp3")
            val data = Files.createSymbolicLink(catalog.resolve("stations.tsv"), outside)

            shouldThrow<RadioImportException> { stations.list() }
            shouldThrow<RadioImportException> { stations.save(station) }
            Files.readString(outside) shouldBe oldRows
            Files.isSymbolicLink(data) shouldBe true

            Files.delete(data)
            val lock = catalog.resolve(".radio-catalog.lock")
            Files.delete(lock)
            Files.createSymbolicLink(lock, outside)
            shouldThrow<RadioImportException> { stations.save(station) }
            Files.readString(outside) shouldBe oldRows
            Files.exists(data) shouldBe false
        }
    }

    "favorites refuse duplicates, invalid input and a stale removal" {
        withSharedCatalog { base, _ ->
            val first = RadioStations(catalogPath(base, "classic"))
            val second = RadioStations(catalogPath(base, "classic_survival"))
            val old = RadioStation("Любимая станция", "https://radio.example.org/old.mp3")
            val replacement = old.copy(url = "https://radio.example.org/new.mp3?private=example")
            first.save(old)
            val stale = second.list().single()
            shouldThrow<RadioImportException> { second.save(replacement.copy(name = old.name.lowercase())) }
            first.remove(old)
            first.save(replacement)
            shouldThrow<RadioImportException> { second.remove(stale) }

            val maxUrl = "https://radio.example.org/".padEnd(1024, 'a')
            val maxStation = RadioStation("Ю".repeat(32), maxUrl)
            second.save(maxStation)
            for (name in listOf(" ", "Ё".repeat(33), "Общее\tрадио", "Скрытый\u202Eтекст", "§aЦвет", "https://example.org")) {
                shouldThrow<RadioImportException> { second.save(RadioStation(name, maxUrl)) }
            }
            shouldThrow<RadioImportException> { second.save(RadioStation("Длинная ссылка", maxUrl + "a")) }
            shouldThrow<RadioImportException> {
                second.save(RadioStation("HTTP", "http://radio.example.org/live.mp3"))
            }
            replacement.toString().contains(replacement.url) shouldBe false
            first.list() shouldBe listOf(replacement, maxStation)
        }
    }

    "simultaneous imports through two backends share the 512 MiB quota" {
        withSharedCatalog { base, catalog ->
            // Sparse fixture leaves room for one small normalized WAV, but not two.
            RandomAccessFile(catalog.resolve("import-existing.wav").toFile(), "rw").use {
                it.setLength(512L * 1024 * 1024 - 64)
            }
            val downloading = CountDownLatch(2)
            val executor = Executors.newFixedThreadPool(2)
            mockkObject(RadioDownload)
            try {
                every { RadioDownload.download(any(), any()) } answers {
                    Files.write(secondArg<Path>(), pcmWave())
                    downloading.countDown()
                    check(downloading.await(5, SECONDS)) { "Expected both downloads to run before commit" }
                }
                val results = listOf("classic", "parkour").map { server ->
                    executor.submit<Result<String>> {
                        runCatching { RadioLibraryImport(catalogPath(base, server)).import("https://radio.example.org/clip.wav") }
                    }
                }.map { it.get(10, SECONDS) }

                val added = results.single { it.isSuccess }.getOrThrow()
                results.single { it.isFailure }.exceptionOrNull()?.message shouldBe "Каталог загруженных треков заполнен."
                RadioTracks(catalogPath(base, "classic_survival")).ids().toSet() shouldBe setOf("import-existing", added)
                Files.newDirectoryStream(catalog, "*.tmp").use { it.toList() } shouldBe emptyList()
            } finally {
                executor.shutdownNow()
                unmockkObject(RadioDownload)
            }
        }
    }
})

private fun assertInvalidCatalog(path: Path) {
    shouldThrow<IOException> { RadioTracks(path).ids() }
    shouldThrow<IOException> { RadioTracks(path).open("Intro").close() }
    shouldThrow<IOException> { RadioLibraryImport(path).import("invalid link") }.message shouldBe "Invalid ArcRadio catalog directory"
    shouldThrow<RadioImportException> { RadioStations(path).list() }
}

private fun withSharedCatalog(action: (Path, Path) -> Unit) {
    val root = Files.createTempDirectory("arc-radio-shared-")
    try {
        val base = root.resolve("McFine")
        val catalog = Files.createDirectories(base.resolve("shared/arc-radio"))
        for (server in listOf("classic", "classic_survival", "parkour")) {
            val link = catalogPath(base, server)
            Files.createDirectories(link.parent)
            Files.createSymbolicLink(link, Path.of("../../../shared/arc-radio"))
        }
        action(base, catalog)
    } finally {
        Files.walk(root).use { paths ->
            paths.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) }
        }
    }
}

private fun catalogPath(base: Path, server: String): Path = base.resolve("$server/plugins/ARC/radio-tracks")

private fun pcmWave(): ByteArray = ByteBuffer.allocate(46).order(LITTLE_ENDIAN).apply {
    put("RIFF".toByteArray()).putInt(38)
    put("WAVEfmt ".toByteArray()).putInt(16)
    putShort(1).putShort(1).putInt(48_000).putInt(96_000).putShort(2).putShort(16)
    put("data".toByteArray()).putInt(2).putShort(7)
}.array()
