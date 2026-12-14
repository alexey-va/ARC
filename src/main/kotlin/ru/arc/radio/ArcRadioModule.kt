package ru.arc.radio

import ru.arc.ARC
import ru.arc.config.ConfigManager
import ru.arc.core.PluginModule
import ru.arc.network.BackendServerId
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.logging.Level

internal object ArcRadioModule : PluginModule {
    override val name = "ArcRadio"
    override val priority = 68

    private var playback: RadioPlayback? = null
    private var drain = CompletableFuture.completedFuture(Unit)

    override fun init() {
        val plugin = ARC.instance
        val settings = settings(plugin)
        val voice = try {
            attachRadioVoice(plugin)
        } catch (failure: LinkageError) {
            plugin.logger.log(Level.WARNING, "ArcRadio could not link to the Simple Voice Chat API", failure)
            null
        }
        if (voice == null) {
            if (settings?.enabled == true) plugin.logger.info("ArcRadio is waiting for an installed Simple Voice Chat provider")
            return
        }
        val service = RadioPlayback(plugin, voice)
        playback = service
        settings?.let(service::configure)
    }

    override fun reload() {
        val service = playback ?: return
        settings(ARC.instance)?.let(service::configure)
    }

    override fun shutdown() {
        playback?.let { drain = it.close() }
        playback = null
    }

    fun drained(): CompletableFuture<Unit> = drain
    fun isAvailable(): Boolean = playback?.enabled == true
    fun trackIds(): List<String> = playback?.trackIds.orEmpty()
    fun serverIds(): Set<String> = playback?.settings?.servers.orEmpty()
    fun maxRadius(): Int = playback?.settings?.maxRadius ?: DEFAULT_RADIUS

    fun play(track: String, scope: RadioScope, onResult: (String) -> Unit) {
        val service = playback
        if (service == null) onResult("Радио недоступно.") else service.play(track, scope, onResult)
    }

    fun broadcastId(): UUID? = playback?.broadcastId()
    fun isBroadcasting(): Boolean = broadcastId() != null
    fun stations(): List<RadioStation> = playback?.stations.orEmpty()

    fun stream(url: String, name: String?, scope: RadioScope, onResult: (String) -> Unit) {
        val service = playback ?: return onResult("Радио недоступно.")
        service.stream(url, name, scope, onResult)
    }

    fun saveStation(station: RadioStation, onResult: (Result<Unit>) -> Unit) =
        editStations(onResult) { save(station) }

    fun removeStation(station: RadioStation, onResult: (Result<Unit>) -> Unit) =
        editStations(onResult) { remove(station) }

    private fun editStations(onResult: (Result<Unit>) -> Unit, edit: RadioStations.() -> Unit) {
        val service = playback ?: return onResult(Result.failure(RadioImportException("Радио недоступно.")))
        service.editStations(onResult, edit)
    }

    fun download(url: String, onResult: (Result<String>) -> Unit) {
        val service = playback
        if (service == null) onResult(Result.failure(RadioImportException("Радио недоступно.")))
        else service.download(url, onResult)
    }

    fun stop(): Boolean = playback?.stop() == true
    fun status(): List<String> = playback?.status().orEmpty()
    fun setMuted(player: UUID, muted: Boolean) { playback?.setMuted(player, muted) }

    private fun settings(plugin: ARC): RadioSettings? = try {
        plugin.backgroundOwner().submit {
            val config = ConfigManager.of(plugin.dataPath, "modules/radio.yml")
            val servers = config.stringList("servers", listOf("spawn", "survival", "parkour")).toSet()
            require(servers.size <= 32 && servers.all { BackendServerId.parseOrNull(it) != null }) { "Invalid ArcRadio server IDs" }
            val maxRadius = config.int("max-radius", DEFAULT_RADIUS)
            val volume = config.int("volume-percent", 35)
            require(maxRadius in 1..1024) { "ArcRadio max-radius must be between 1 and 1024" }
            require(volume in 0..100) { "ArcRadio volume-percent must be between 0 and 100" }
            RadioSettings(config.bool("enabled", true), servers, maxRadius, volume)
        }.join()
    } catch (failure: Exception) {
        plugin.logger.log(Level.WARNING, "ArcRadio settings could not be loaded", failure)
        null
    }

    private const val DEFAULT_RADIUS = 128
}

internal data class RadioSettings(val enabled: Boolean, val servers: Set<String>, val maxRadius: Int, val volume: Int)
