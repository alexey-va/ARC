package ru.arc.config

import ru.arc.ARC

object AuctionConfig {

    private val config: Config
        get() = ConfigManager.ofModule(ARC.instance.dataFolder.toPath(), "auction.yml")

    val broadcastItems: Boolean get() = config.bool("broadcast-items", true)
    val categories: List<String> get() = config.stringList("discord-categories")
    val refreshRate: Long get() = config.long("refresh-rate", 20L * 60)

    internal fun seller() = ru.arc.hooks.zauction.AuctionSeller.read(config, ARC.serverName, ArcRedisConfig.get().mainServer)
    internal fun exchanges() = ru.arc.hooks.zauction.StockExchange.read(config.stringList("auto-listing.exchange"))

    fun load() {
        // Ensure the file exists with defaults by touching the config.
        // ConfigManager.ofModule already handles bundled resource creation.
        config.bool("broadcast-items", true)
    }
}
