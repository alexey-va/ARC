package ru.arc.config

import ru.arc.ARC

object BoardConfig {
    private val config: Config get() = ConfigManager.ofModule(ARC.instance.dataFolder.toPath(), "board.yml")

    val shortNameLength: Int get() = config.integer("short-name-length", 40).coerceIn(1, 80)
    val publishCost: Double get() = config.double("publish-cost", 5000.0)
    val editCost: Double get() = config.double("edit-cost", 1000.0)
    val mainServer: Boolean get() = config.bool("main-server", false)
    val secondsLifetime: Int get() = config.integer("entry-lifetime-seconds", 259200).coerceAtLeast(1)
    val secondsAnnounce: Int get() = config.integer("seconds-announce", 600)
    val secondsOnScreen: Int get() = config.integer("seconds-boss-bar", 10).coerceIn(1, 60)
    val unlockRank: String get() = config.string("publish-rank", "Барон")
    val receivePermission: String get() = config.string("receive-permission", "arc.chat.notify")
    val contractMinimumPremiumPercent: Int get() =
        config.integer("contract-advertisements.minimum-premium-percent", 10).coerceAtLeast(1)

    fun contractAdvertiser(group: String): String =
        config.string("contract-advertisements.authors.$group", contractAdvertiserName(group))
}

internal fun contractAdvertiserName(group: String): String = when (group) {
    "food_orders" -> "Матео"
    "forge_orders" -> "Мила"
    "bank_orders" -> "Делопроизводитель Артур"
    "guild_orders" -> "Староста Григорий"
    else -> "Городские заказы"
}
