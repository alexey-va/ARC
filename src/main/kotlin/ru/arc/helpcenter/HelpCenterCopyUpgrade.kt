package ru.arc.helpcenter

import ru.arc.config.Config
import java.security.MessageDigest
import java.util.Properties

/** Match individual bundled fields, so a custom title never prevents an untouched article from upgrading. */
internal object HelpCenterCopyUpgrade {
    private val previous = listOf("1.4.700", "1.4.704", "1.4.747", "1.4.774").map { version ->
        val source = HelpCenterCopyUpgrade::class.java.getResourceAsStream("/helpcenter/guide-defaults-$version.properties")
        Properties().apply { requireNotNull(source).use { load(it) } }
    }
    private val expandedColor = Regex("<color:(#[0-9a-fA-F]{6})>")

    fun guides(config: Config, text: Map<String, String>): Boolean = refresh(config, buildMap {
        text.forEach { (key, value) -> if (key.startsWith("dungeons-guide-") || key == "goal-earn-body") put("text.$key", value) }
        HelpCenterGuideCatalog.topics.forEach { topic ->
            val base = "guides.${topic.id}."
            put(base + "title", topic.defaults.title)
            put(base + "description", topic.defaults.description)
            put(base + "body", topic.defaults.body)
            put(base + "keywords", topic.defaults.keywords)
        }
    })

    fun refresh(config: Config, defaults: Map<String, String>): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        var changed = false
        for ((key, replacement) in defaults) {
            if (previous.none { it.containsKey(key) }) continue
            val saved = config.string(key, replacement)
            if (saved == replacement) continue
            // The server expands MiniMessage hex tags on save. All other characters must match exactly.
            val value = saved.replace(expandedColor, "<$1>")
            val hash = digest.digest(value.toByteArray()).toHexString()
            if (previous.none { it.getProperty(key) == hash }) continue
            config.setString(key, replacement)
            changed = true
        }
        return changed
    }
}
