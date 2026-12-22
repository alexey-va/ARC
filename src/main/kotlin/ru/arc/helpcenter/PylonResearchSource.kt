package ru.arc.helpcenter

import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import java.util.Properties
import java.util.logging.Level

internal data class PylonSnapshot(val points: Long, val researches: List<PylonResearch>)

internal data class PylonResearch(
    val id: String,
    val name: String,
    val cost: Long?,
    val learned: Boolean,
    val items: List<PylonItem>,
    val originalName: String = name,
)

internal data class PylonItem(val id: String, val name: String, val originalName: String, val about: String? = null)

internal enum class PylonLearnResult { LEARNED, ALREADY_LEARNED, INSUFFICIENT, CHANGED, UNAVAILABLE }

/** Paper thread only. Neither screen callbacks nor saved pages hold a Rebar object. */
internal interface PylonResearchSource {
    fun snapshot(player: Player): PylonSnapshot?
    fun learn(player: Player, id: String, expectedCost: Long): PylonLearnResult
    fun icon(player: Player, itemId: String): ItemStack?
    fun preview(player: Player, itemId: String): ItemStack? = icon(player, itemId)
}

/** Spawn has the getting-started page, but no dependency on either plugin's classes. */
internal class PylonAccess : PylonResearchSource {
    private val descriptions = Properties().apply {
        PylonAccess::class.java.getResourceAsStream("/pylon/research-ru.properties")
            ?.bufferedReader(Charsets.UTF_8)?.use { load(it) }
    }
    private var provider: PylonResearchSource? = null
    private var failed = false

    override fun snapshot(player: Player) = access(player) { it.snapshot(player) }

    override fun learn(player: Player, id: String, expectedCost: Long) =
        access(player) { it.learn(player, id, expectedCost) } ?: PylonLearnResult.UNAVAILABLE

    override fun icon(player: Player, itemId: String) = access(player) { it.icon(player, itemId) }

    override fun preview(player: Player, itemId: String) = access(player) { it.preview(player, itemId) }

    private inline fun <T> access(player: Player, request: (PylonResearchSource) -> T): T? {
        if (failed || !Bukkit.isPrimaryThread()) return null
        val plugins = Bukkit.getPluginManager()
        if (!plugins.isPluginEnabled("Rebar") || !plugins.isPluginEnabled("Pylon")) return null
        if (!player.isOnline || !player.hasPermission("rebar.command.guide")) return null
        return try {
            val api = provider ?: run {
                Class.forName("io.github.pylonmc.rebar.item.research.Research", false, javaClass.classLoader)
                RebarResearchSource(descriptions).also { provider = it }
            }
            request(api)
        } catch (failure: LinkageError) {
            failed = true
            Bukkit.getLogger().log(Level.SEVERE, "[ARC] Incompatible Rebar API, research disabled", failure)
            null
        } catch (failure: Exception) {
            Bukkit.getLogger().log(Level.WARNING, "[ARC] Could not access Pylon research", failure)
            null
        }
    }
}
