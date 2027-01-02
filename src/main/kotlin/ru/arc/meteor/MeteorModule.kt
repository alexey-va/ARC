package ru.arc.meteor

import org.bukkit.entity.Player
import ru.arc.ARC
import ru.arc.core.PluginModule
import ru.arc.core.Tasks
import java.util.concurrent.CompletableFuture

internal object MeteorModule : PluginModule {
    override val name = "Meteor"
    override val priority = 83
    private var event: MeteorEvent? = null
    private var drain = CompletableFuture.completedFuture<Void>(null)

    override fun init() {
        if (!ARC.serverName.equals("survival", ignoreCase = true) || event != null) return
        val plugin = ARC.instance
        val owner = MeteorEvent(plugin, plugin.chunkTicketRegistry, Tasks.scheduler)
        try {
            owner.enable()
            event = owner
            plugin.logger.info("Meteor ready on Survival, automatic interval 100 minutes")
        } catch (failure: Throwable) {
            owner.closeAsync()
            throw failure
        }
    }

    // A reload must preserve the live fight and its one scheduled successor.
    override fun reload() {
        if (ARC.serverName.equals("survival", ignoreCase = true)) init() else shutdown()
    }

    fun available() = event != null

    fun command(action: String, player: Player?, type: MeteorType? = null): String {
        val owner = event ?: return "Метеор доступен на Выживании."
        return when (action) {
            "start" -> owner.start(player, type)
            "stop" -> owner.stop()
            else -> owner.status()
        }
    }

    override fun shutdown() {
        val owner = event ?: return
        event = null
        drain = CompletableFuture.allOf(drain, owner.closeAsync())
    }

    fun drained(): CompletableFuture<Void> = drain
}
