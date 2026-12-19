package ru.arc.hooks.luckperms

import net.luckperms.api.LuckPermsProvider
import net.luckperms.api.context.ImmutableContextSet
import net.luckperms.api.model.group.Group
import net.luckperms.api.model.user.User
import net.luckperms.api.model.user.UserManager
import net.luckperms.api.node.types.MetaNode
import net.luckperms.api.query.Flag
import net.luckperms.api.query.QueryMode
import net.luckperms.api.query.QueryOptions
import org.bukkit.Bukkit
import org.bukkit.OfflinePlayer
import org.bukkit.entity.Player
import ru.arc.util.Logging
import ru.arc.util.Logging.error
import ru.arc.util.Logging.warn
import java.util.UUID
import java.util.concurrent.CompletableFuture

class LuckPermsHook(
    private val userManager: UserManager = LuckPermsProvider.get().userManager,
    private val isPrimaryThread: () -> Boolean = Bukkit::isPrimaryThread,
    private val queryOptions: () -> QueryOptions = {
        QueryOptions
            .builder(QueryMode.NON_CONTEXTUAL)
            .flag(Flag.RESOLVE_INHERITANCE, true)
            .build()
    },
) {
    fun hasPermission(
        offlinePlayer: OfflinePlayer,
        perm: String,
    ): Boolean {
        if (offlinePlayer is Player) return offlinePlayer.hasPermission(perm)
        return try {
            if (Bukkit.isPrimaryThread()) {
                warn("Loading permission data from main thread!")
            }
            userManager
                .loadUser(offlinePlayer.uniqueId)
                .get()
                .cachedData.permissionData
                .checkPermission(perm)
                .asBoolean()
        } catch (e: Exception) {
            error("Error while checking permission", e)
            false
        }
    }

    fun getGroups(offlinePlayer: OfflinePlayer): List<String> {
        return try {
            resolveUserForRead(offlinePlayer)?.getInheritedGroups(
                queryOptions(),
            )?.map(Group::getName).orEmpty()
        } catch (e: Exception) {
            error("Error while getting groups", e)
            emptyList()
        }
    }

    /** Menu visibility follows active parent groups, including secondary and temporary roles. */
    fun activeGroups(player: Player): Set<String> {
        val user = userManager.getUser(player.uniqueId) ?: return emptySet()
        return user.getInheritedGroups(user.queryOptions).mapTo(mutableSetOf(), Group::getName)
    }

    /** Preview another location from the local cache only. Never used to authorize an action. */
    fun hasPermissionAt(player: Player, permission: String, server: String, world: String?): Boolean {
        val user = userManager.getUser(player.uniqueId) ?: return false
        val contexts = ImmutableContextSet.builder().add("server", server)
        if (world != null) contexts.add("world", world)
        return user.cachedData.getPermissionData(QueryOptions.contextual(contexts.build()))
            .checkPermission(permission).asBoolean()
    }

    private fun resolveUserForRead(offlinePlayer: OfflinePlayer): User? {
        userManager.getUser(offlinePlayer.uniqueId)?.let { return it }
        if (isPrimaryThread()) return null
        return userManager.loadUser(offlinePlayer.uniqueId).get()
    }

    fun setMeta(
        uuid: UUID,
        key: String,
        value: String?,
    ): CompletableFuture<Void> {
        val userManager = LuckPermsProvider.get().userManager
        return userManager.modifyUser(uuid) { user ->
            user.nodes
                .filterIsInstance<MetaNode>()
                .filter { it.metaKey == key }
                .forEach { user.data().remove(it) }
            if (value == null) return@modifyUser
            val node =
                MetaNode
                    .builder()
                    .key(key)
                    .value(value)
                    .build()
            user.data().add(node)
        }
    }

    fun getMeta(
        uuid: UUID,
        key: String,
    ): CompletableFuture<String?> {
        val userManager = LuckPermsProvider.get().userManager
        return userManager
            .loadUser(uuid)
            .thenApply { it.cachedData.metaData.getMetaValue(key) }
    }

    fun getCachedMeta(
        uuid: UUID,
        key: String,
    ): String? = userManager.getUser(uuid)?.cachedData?.metaData?.getMetaValue(key)

    /** One synchronous render only. A later render must resolve the viewer's current context again. */
    internal fun cachedMetaLookup(uuid: UUID): ((String) -> String?)? =
        userManager.getUser(uuid)?.cachedData?.metaData?.let { it::getMetaValue }
}
