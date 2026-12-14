package ru.arc.radio

import ru.arc.persistence.AtomicFileStore
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.BasicFileAttributes

private val sharedCatalogLink = Path.of("../../../shared/arc-radio")
private val sharedCatalogServers = setOf("classic", "classic_survival", "parkour")
private val catalogLock = Any()

/** Resolve the operator-managed mount once, before reading or writing any catalog entries. */
internal fun radioCatalogDirectory(path: Path, create: Boolean = false): Path? {
    val absolute = path.toAbsolutePath()
    if (absolute.any { it.toString() == ".." }) throw invalidCatalog()
    val catalog = absolute.normalize()
    val attributes = try {
        Files.readAttributes(catalog, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
    } catch (_: NoSuchFileException) {
        if (!create) return null
        Files.createDirectories(catalog)
        Files.readAttributes(catalog, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
    }
    if (attributes.isDirectory) return catalog.toRealPath(NOFOLLOW_LINKS)
    if (!attributes.isSymbolicLink) throw invalidCatalog()

    val server = catalog.parent?.parent?.parent ?: throw invalidCatalog()
    val base = server.parent ?: throw invalidCatalog()
    val serverName = server.fileName.toString()
    if (serverName !in sharedCatalogServers || base.fileName?.toString() != "McFine" ||
        base.relativize(catalog) != Path.of(serverName, "plugins", "ARC", "radio-tracks") ||
        !Files.isDirectory(base, NOFOLLOW_LINKS) || Files.readSymbolicLink(catalog) != sharedCatalogLink
    ) throw invalidCatalog()

    val realBase = base.toRealPath()
    val shared = realBase.resolve("shared")
    val target = shared.resolve("arc-radio")
    if (catalog.parent.toRealPath() != realBase.resolve(Path.of(serverName, "plugins", "ARC")) ||
        !Files.isDirectory(shared, NOFOLLOW_LINKS) || !Files.isDirectory(target, NOFOLLOW_LINKS)
    ) throw invalidCatalog()
    return target
}

private fun invalidCatalog() = IOException("Invalid ArcRadio catalog directory")

/** The JVM monitor prevents overlapping FileLocks in-process; the file lock coordinates Paper servers. */
internal fun <T> withRadioCatalogLock(directory: Path, action: () -> T): T = synchronized(catalogLock) {
    val lock = directory.resolve(".radio-catalog.lock")
    if (Files.exists(lock, NOFOLLOW_LINKS) && !Files.isRegularFile(lock, NOFOLLOW_LINKS)) throw invalidCatalog()
    FileChannel.open(lock, CREATE, WRITE, NOFOLLOW_LINKS).use { channel ->
        channel.lock().use { action() }
    }
}

private const val MAX_STATION_URL_LENGTH = 1024
private const val MAX_STATIONS_BYTES = 1_048_576L
private val stationsPath = Path.of("stations.tsv")
private val stationName = Regex("[\\p{L}\\p{M}\\p{N}\\p{P}\\p{S}\\p{Zs}]{1,32}")
private val visibleNameCharacter = Regex("[\\p{L}\\p{N}\\p{P}\\p{S}]")

internal data class RadioStation(val name: String, val url: String) {
    override fun toString(): String = "RadioStation(name=$name)"
}

/** Worker-only favorites. Changes validate a fresh snapshot while holding the shared catalog lock. */
internal class RadioStations(private val directory: Path) {
    fun list(): List<RadioStation> = stationStorage("Не удалось прочитать список сохранённых станций.") {
        val catalog = radioCatalogDirectory(directory) ?: return@stationStorage emptyList()
        if (Files.notExists(catalog.resolve(stationsPath), NOFOLLOW_LINKS)) return@stationStorage emptyList()
        withRadioCatalogLock(catalog) { stationFile(catalog).loadOrDefault { emptyList() } }
    }

    fun save(station: RadioStation) {
        validateStation(station)
        edit(create = true) { stations ->
            if (stations.any { it.name.lowercase() == station.name.lowercase() }) {
                throw RadioImportException("Станция с таким названием уже сохранена.")
            }
            stations + station
        }
    }

    fun remove(station: RadioStation) {
        validateStation(station)
        edit(create = false) { stations ->
            if (station !in stations) throw staleStation()
            stations - station
        }
    }

    private fun edit(create: Boolean, change: (List<RadioStation>) -> List<RadioStation>) {
        stationStorage("Не удалось изменить список сохранённых станций.") {
            val catalog = radioCatalogDirectory(directory, create) ?: throw staleStation()
            withRadioCatalogLock(catalog) {
                val file = stationFile(catalog)
                file.write(change(file.loadOrDefault { emptyList() }))
            }
        }
    }
}

private fun staleStation() = RadioImportException("Список станций уже изменился. Откройте его заново.")

private fun validateStation(station: RadioStation) {
    val name = station.name
    if ("://" in name) throw RadioImportException("Уберите ссылку из названия станции.")
    if (!stationName.matches(name) || '§' in name || !visibleNameCharacter.containsMatchIn(name)) {
        throw RadioImportException("Введите название станции от 1 до 32 символов без форматирования.")
    }
    if (station.url.length > MAX_STATION_URL_LENGTH) throw RadioImportException("Ссылка длиннее 1024 символов.")
    RadioDownload.validateUrl(station.url)
}

private fun stationFile(catalog: Path) = AtomicFileStore(
    root = catalog,
    relativePath = stationsPath,
    maxBytes = MAX_STATIONS_BYTES,
    encode = { stations: List<RadioStation> ->
        buildString { stations.forEach { append(it.name).append('\t').appendLine(it.url) } }.encodeToByteArray()
    },
    decode = ::decodeStations,
)

private fun decodeStations(bytes: ByteArray): List<RadioStation> {
    val names = mutableSetOf<String>()
    return bytes.decodeToString(throwOnInvalidSequence = true).reader().buffered().useLines { lines ->
        lines.map { line ->
            val fields = line.split('\t', limit = 3)
            require(fields.size == 2)
            RadioStation(fields[0], fields[1]).also { station ->
                try {
                    validateStation(station)
                } catch (_: RadioImportException) {
                    throw IllegalArgumentException("Invalid ArcRadio station record")
                }
                require(names.add(station.name.lowercase()))
            }
        }.toList()
    }
}

private inline fun <T> stationStorage(message: String, action: () -> T): T = try {
    action()
} catch (failure: RadioImportException) {
    throw failure
} catch (failure: IOException) {
    throw RadioImportException(message, failure)
} catch (failure: IllegalArgumentException) {
    throw RadioImportException(message, failure)
}
