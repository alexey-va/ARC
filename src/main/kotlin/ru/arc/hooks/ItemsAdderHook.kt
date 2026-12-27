package ru.arc.hooks

import dev.lone.itemsadder.api.Events.ItemsAdderPackCompressedEvent
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import ru.arc.config.Config
import ru.arc.config.ConfigManager
import ru.arc.core.ScheduledTask
import ru.arc.core.TaskScheduler
import ru.arc.core.Tasks
import ru.arc.redis.RedisModuleConfig
import ru.arc.redis.RedisWire
import ru.arc.redis.resourcepack.ResourcePackPublication
import ru.arc.util.Logging.debug
import ru.arc.util.Logging.error
import ru.arc.util.Logging.info
import ru.arc.util.Logging.warn
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.time.Duration
import java.util.concurrent.TimeUnit

class ItemsAdderHook internal constructor(
    private val scheduler: TaskScheduler,
    private val generatedPack: GeneratedPackPublicationGate,
    private val publishResourcePack: () -> Boolean,
) : Listener {
    internal constructor(
        resourcePackZip: Path,
        syncScript: Path,
        config: ResourcePackSyncConfig,
    ) : this(
        scheduler = Tasks.scheduler,
        generatedPack = GeneratedPackPublicationGate(resourcePackZip),
        publishResourcePack = {
            if (!config.enabled) {
                debug("ItemsAdder resource pack publication is disabled")
                false
            } else {
                ResourcePackSyncScript(syncScript, config::processEnvironment).publish(resourcePackZip)
            }
        },
    )

    // The event and async polls share one slot. Never hold the monitor while running the publisher.
    private var waiting: GeneratedPackPublicationGate.Attempt? = null
    private var publishing: GeneratedPackPublicationGate.Snapshot? = null

    @EventHandler
    fun onPackCompressed(@Suppress("UNUSED_PARAMETER") event: ItemsAdderPackCompressedEvent) {
        requestPublish()
    }

    @Synchronized
    internal fun requestPublish() {
        val atEvent = generatedPack.snapshot()
        val pending = waiting
        if (pending != null) {
            // An event just before the last poll still gets a full window for the replacement.
            pending.lastEventSnapshot = atEvent
            pending.polls = 0
            return
        }

        // ItemsAdder can finish replacing the ZIP before the running script exits.
        // Compare with the ZIP it was started for, even if several events arrived.
        val source = publishing
        val attempt = GeneratedPackPublicationGate.Attempt(source ?: atEvent, atEvent)
        if (source != null) {
            waiting = attempt
        } else {
            schedule(attempt)
        }
    }

    private fun schedule(attempt: GeneratedPackPublicationGate.Attempt) {
        waiting = attempt
        info("Waiting for a stable ItemsAdder generated.zip before publication")
        try {
            lateinit var scheduled: ScheduledTask
            val period = generatedPack.pollIntervalTicks
            scheduled = scheduler.runTimerAsync(period, period) {
                synchronized(this) {
                    if (waiting !== attempt) return@runTimerAsync
                    val result = generatedPack.poll(attempt)
                    if (result == GeneratedPackPoll.WAITING) return@runTimerAsync

                    scheduled.cancel()
                    waiting = null
                    if (result == GeneratedPackPoll.TIMED_OUT) {
                        warn("ItemsAdder did not replace generated.zip after its finalization event; publication skipped")
                        return@runTimerAsync
                    }
                    val ready = checkNotNull(attempt.lastChangedSnapshot)
                    publishing = ready
                    // This ZIP was already on disk at the last event. Its replacement is still due.
                    if (ready == attempt.lastEventSnapshot) {
                        waiting = GeneratedPackPublicationGate.Attempt(ready)
                    }
                }
                publishAndFinish()
            }
        } catch (failure: RuntimeException) {
            waiting = null
            error("Unable to schedule ItemsAdder generated.zip readiness check", failure)
        }
    }

    private fun publishAndFinish() {
        try {
            publishResourcePack()
        } catch (failure: Exception) {
            if (failure is InterruptedException) Thread.currentThread().interrupt()
            error("Unexpected error publishing the ItemsAdder resource pack", failure)
        } finally {
            synchronized(this) {
                publishing = null
                waiting?.let(::schedule)
            }
        }
    }
}

internal enum class GeneratedPackPoll {
    WAITING,
    READY,
    TIMED_OUT,
}

internal class GeneratedPackPublicationGate(
    private val path: Path,
    val pollIntervalTicks: Long = 20L,
    private val requiredStablePolls: Int = 2,
    private val maximumPolls: Int = 120,
) {
    init {
        require(pollIntervalTicks > 0) { "pollIntervalTicks must be positive" }
        require(requiredStablePolls > 0) { "requiredStablePolls must be positive" }
        require(maximumPolls >= requiredStablePolls) { "maximumPolls must cover the stability window" }
    }

    fun poll(attempt: Attempt): GeneratedPackPoll {
        attempt.polls++
        val current = snapshot()
        if (current != null && current != attempt.baseline) {
            if (current == attempt.lastChangedSnapshot) {
                attempt.stablePolls++
            } else {
                attempt.lastChangedSnapshot = current
                attempt.stablePolls = 1
            }
            if (attempt.stablePolls >= requiredStablePolls) {
                return GeneratedPackPoll.READY
            }
        } else {
            attempt.lastChangedSnapshot = null
            attempt.stablePolls = 0
        }
        return if (attempt.polls >= maximumPolls) GeneratedPackPoll.TIMED_OUT else GeneratedPackPoll.WAITING
    }

    internal class Attempt internal constructor(
        internal val baseline: Snapshot?,
        internal var lastEventSnapshot: Snapshot? = baseline,
        internal var lastChangedSnapshot: Snapshot? = null,
        internal var stablePolls: Int = 0,
        internal var polls: Int = 0,
    )

    internal data class Snapshot(
        val size: Long,
        val modifiedMillis: Long,
        val fileKey: String?,
    )

    fun snapshot(): Snapshot? =
        try {
            val attributes = Files.readAttributes(path, BasicFileAttributes::class.java)
            if (!attributes.isRegularFile) {
                null
            } else {
                Snapshot(
                    size = attributes.size(),
                    modifiedMillis = attributes.lastModifiedTime().toMillis(),
                    fileKey = attributes.fileKey()?.toString(),
                )
            }
        } catch (_: IOException) {
            null
        }
}

internal class ResourcePackSyncScript(
    private val script: Path,
    private val processEnvironment: () -> Map<String, String>,
) {
    fun publish(
        resourcePackZip: Path,
        timeout: Duration = Duration.ofMinutes(30),
        shutdownGrace: Duration = Duration.ofSeconds(15),
    ): Boolean {
        if (!Files.isRegularFile(resourcePackZip)) {
            warn("ItemsAdder resource pack does not exist: {}", resourcePackZip)
            return false
        }
        if (!Files.isRegularFile(script)) {
            warn("Resource pack sync script does not exist: {}", script)
            return false
        }
        if (!Files.isExecutable(script)) {
            warn("Resource pack sync script is not executable: {}", script)
            return false
        }

        val environment = processEnvironment()
        val missingCredentials =
            REQUIRED_CREDENTIALS.filter { key ->
                environment[key].isNullOrBlank() || environment[key] == "CHANGE_ME"
            }
        if (missingCredentials.isNotEmpty()) {
            warn(
                "ItemsAdder resource pack publication is missing config values: {}",
                missingCredentials.joinToString(),
            )
            return false
        }

        info("Publishing ItemsAdder resource pack via {}", script)
        return try {
            val processBuilder =
                ProcessBuilder(script.toString())
                    .redirectErrorStream(true)
            processBuilder.environment().putAll(environment)
            processBuilder.environment()["RP_SOURCE"] = resourcePackZip.toAbsolutePath().normalize().toString()

            val process = processBuilder.start()
            try {
                process.outputStream.close()
                if (!waitForPublisher(process, timeout)) {
                    warn("ItemsAdder resource pack publication timed out after {}", timeout)
                    return false
                }
                val exitCode = process.exitValue()
                if (exitCode == 0) {
                    info("ItemsAdder resource pack publication finished")
                    true
                } else {
                    error("ItemsAdder resource pack publication failed with exit code {}", exitCode)
                    false
                }
            } finally {
                if (process.isAlive) stopPublisher(process, shutdownGrace)
            }
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            warn("ItemsAdder resource pack publication was interrupted")
            false
        } catch (failure: IOException) {
            error("Unable to run resource pack sync script {}", script, failure)
            false
        }
    }

    // A readLine() before waitFor() can block forever on an incomplete line or an inherited pipe.
    // Read only available bytes and check the same deadline even under continuous output.
    private fun waitForPublisher(process: Process, timeout: Duration): Boolean {
        val deadline = System.nanoTime() + timeout.toNanos()
        val input = process.inputStream
        val buffer = ByteArray(8192)
        val line = ByteArrayOutputStream()
        fun logLine() {
            info("resourcepack_sync: {}", line.toString(Charsets.UTF_8))
            line.reset()
        }

        while (true) {
            if (Thread.interrupted()) throw InterruptedException()
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0) return false
            val exited = !process.isAlive
            val available = input.available()
            if (available == 0) {
                if (exited) {
                    if (line.size() > 0) logLine()
                    return true
                }
                process.waitFor(minOf(remaining, TimeUnit.MILLISECONDS.toNanos(100)), TimeUnit.NANOSECONDS)
                continue
            }
            val count = input.read(buffer, 0, minOf(available, buffer.size))
            for (index in 0 until count) {
                val byte = buffer[index].toInt()
                if (byte == '\n'.code) {
                    logLine()
                } else {
                    line.write(byte)
                    if (line.size() == buffer.size) logLine()
                }
            }
        }
    }

    private fun stopPublisher(process: Process, shutdownGrace: Duration) {
        // Keep the original handles even if the shell exits and its children get reparented.
        val root = process.toHandle()
        val tree = root.descendants().use { it.toList().asReversed() } + root
        var interrupted = false
        fun awaitExit(timeout: Duration) {
            val deadline = System.nanoTime() + timeout.toNanos()
            while (tree.any { it.isAlive } && System.nanoTime() < deadline) {
                try {
                    Thread.sleep(25)
                } catch (_: InterruptedException) {
                    // A second cancellation must not cut short the shell's rollback window.
                    interrupted = true
                }
            }
        }

        try {
            tree.forEach { it.destroy() }
            awaitExit(shutdownGrace)
            // Include helpers started during graceful shutdown, then escalate only for survivors.
            if (root.isAlive) root.descendants().use { children -> children.forEach { it.destroyForcibly() } }
            tree.filter { it.isAlive }.forEach { it.destroyForcibly() }
            awaitExit(Duration.ofSeconds(1))
            if (tree.any { it.isAlive }) warn("Resource pack publisher still has live processes after forced shutdown")
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
    }

    companion object {
        private val REQUIRED_CREDENTIALS = listOf("AWS_ACCESS_KEY_ID", "AWS_SECRET_ACCESS_KEY")
    }
}

internal class ResourcePackSyncConfig(
    private val config: Config,
    private val redisConfig: RedisModuleConfig,
) {
    val enabled: Boolean
        get() = config.bool("enabled", true)

    fun processEnvironment(): Map<String, String> =
        mapOf(
            "AWS_ACCESS_KEY_ID" to config.string("aws.access-key-id", ""),
            "AWS_SECRET_ACCESS_KEY" to config.string("aws.secret-access-key", ""),
            "AWS_DEFAULT_REGION" to config.string("aws.default-region", "ru-central1"),
            "AWS_CLI" to config.string("aws.cli", "aws"),
            "S3_ENDPOINT" to config.string("s3.endpoint", "https://storage.yandexcloud.net"),
            "S3_BUCKET" to config.string("s3.bucket", "ruscraftinresources"),
            "RP_UPLOAD_NAME" to config.string("s3.upload-name", "RusCraftingResource.zip"),
            "S3_RP_KEY" to config.string("s3.key", "RusCraftingResource.zip"),
            "S3_RP_MANIFEST_KEY" to config.string("s3.manifest-key", "RusCraftingResource.zip.sha256"),
            "FORCE_UPLOAD" to if (config.bool("force-upload", false)) "1" else "0",
            "IA_MIRROR_ENABLED" to if (config.bool("survival-mirror.enabled", false)) "1" else "0",
            "IA_MIRROR_SOURCE_SERVER" to config.string("survival-mirror.source-server-dir", "classic"),
            "IA_MIRROR_TARGETS" to config.stringList("survival-mirror.targets").joinToString("\n"),
            "IA_MIRROR_TARGET_SERVER" to
                config.string("survival-mirror.target-server-dir", "classic_survival"),
            "IA_MIRROR_TARGET_SESSION" to config.string("survival-mirror.target-tmux-session", "survival"),
            "IA_MIRROR_BACKUP_KEEP" to config.int("survival-mirror.backup-keep", 3).toString(),
            "IA_MIRROR_RELOAD_TIMEOUT_SECONDS" to
                config.int("survival-mirror.reload-timeout-seconds", 120).toString(),
            "RP_NOTIFY_ENABLED" to
                if (config.bool("publish-notification.enabled", true) && redisConfig.enabled) "1" else "0",
            "REDIS_CLI" to config.string("publish-notification.redis-cli", "redis-cli"),
            "REDIS_HOST" to redisConfig.host,
            "REDIS_PORT" to redisConfig.port.toString(),
            "REDIS_USERNAME" to redisConfig.username,
            "REDISCLI_AUTH" to redisConfig.password,
            "REDIS_SERVER_NAME" to redisConfig.serverName,
            "REDIS_WIRE_DELIMITER" to RedisWire.SERVER_DELIMITER,
            "RP_PUBLISHED_CHANNEL" to ResourcePackPublication.CHANNEL,
            "RP_PUBLISHED_ACK_KEY" to ResourcePackPublication.ACK_KEY,
        )

    companion object {
        const val FILE_NAME = "resourcepack-sync.yml"

        fun load(dataFolder: Path): ResourcePackSyncConfig =
            ResourcePackSyncConfig(
                ConfigManager.ofModule(dataFolder, FILE_NAME),
                RedisModuleConfig.load(dataFolder),
            )
    }
}

internal object BundledResourcePackSyncScript {
    const val RESOURCE_PATH = "scripts/resourcepack_sync.sh"
    private val resources = listOf(
        RESOURCE_PATH,
        "scripts/resourcepack_variants.py",
        "scripts/resourcepack_fonts.py",
        "scripts/resourcepack_clients.json",
        "scripts/resourcepack-requirements.txt",
    )

    fun install(
        dataFolder: Path,
        resourceLoader: (String) -> InputStream? = {
            ItemsAdderHook::class.java.classLoader.getResourceAsStream(it)
        },
    ): Path {
        val target = dataFolder.resolve(RESOURCE_PATH)
        Files.createDirectories(target.parent)
        for (path in resources) {
            val resource = checkNotNull(resourceLoader(path)) {
                "Missing bundled resource $path"
            }
            resource.use {
                Files.copy(it, dataFolder.resolve(path), StandardCopyOption.REPLACE_EXISTING)
            }
        }
        check(target.toFile().setExecutable(true, true) || Files.isExecutable(target)) {
            "Unable to make bundled resource pack sync script executable: $target"
        }
        return target
    }
}
