package ru.arc.landsui

import org.bukkit.plugin.Plugin
import ru.arc.util.Logging.warn
import java.util.UUID

/** Accesses the same in-memory player index used by Lands' native member commands. */
internal class LandsPlayerNameDirectory(
    private val byId: (UUID) -> String?,
    private val byName: (String) -> UUID?,
) {
    private var available = true

    fun name(id: UUID): String? = read { byId(id) }

    fun commandTarget(name: String): UUID? = read { byName(name) }

    private fun <T> read(lookup: () -> T?): T? {
        if (!available) return null
        return try {
            lookup()
        } catch (failure: ReflectiveOperationException) {
            available = false
            warn("Lands player index became unavailable: {}", failure.cause?.message ?: failure.message)
            null
        }
    }

    companion object {
        fun bind(plugin: Plugin): LandsPlayerNameDirectory? = try {
            resolve(plugin.javaClass.classLoader, plugin.description.version).invoke()
        } catch (failure: Exception) {
            warn("Could not bind Lands player index: {}", failure.message)
            null
        } catch (failure: LinkageError) {
            warn("Incompatible Lands player index: {}", failure.message)
            null
        }

        // Validate the entire lookup chain before touching the running Lands singleton.
        internal fun resolve(loader: ClassLoader, version: String): () -> LandsPlayerNameDirectory {
            val names = LandsNativeVersion.requireKnown(version)
            val framework = Class.forName("me.angeschossen.lands.framework.RLHXh", false, loader)
            val instance = framework.getMethod(names.frameworkInstance)
            check(instance.returnType == framework && java.lang.reflect.Modifier.isStatic(instance.modifiers))
            val players = framework.getMethod(names.playerIndex)
            val findById = players.returnType.getMethod("ztTjN", UUID::class.java)
            val findForCommand = players.returnType.getMethod("RLHXh", String::class.java, Boolean::class.javaPrimitiveType)
            val record = findById.returnType
            check(findForCommand.returnType == record)
            val id = record.getMethod("AgSRZ")
            val profile = record.getMethod("igzHW")
            // Read the nullable stored name before Lands' own display fallback substitutes "unresolved".
            val name = profile.returnType.getMethod("pdjAO")
            check(id.returnType == UUID::class.java && name.returnType == String::class.java)
            return {
                val directory = checkNotNull(players.invoke(instance.invoke(null)))
                LandsPlayerNameDirectory(
                    byId = { uuid ->
                        val entry = findById.invoke(directory, uuid)
                        entry?.let { profile.invoke(it) }?.let { name.invoke(it) as String? }
                    },
                    byName = { token -> findForCommand.invoke(directory, token, false)?.let { id.invoke(it) as UUID } },
                )
            }
        }
    }
}
