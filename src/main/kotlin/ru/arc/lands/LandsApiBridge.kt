package ru.arc.lands

import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.land.Land
import me.angeschossen.lands.api.player.LandPlayer
import me.angeschossen.lands.api.player.OfflinePlayer
import java.util.UUID
import java.util.concurrent.CompletableFuture

/** Normalizes the generic signatures stripped from the obfuscated Lands runtime JAR. */
internal fun LandPlayer.currentLands(): Sequence<Land> =
    lands.asSequence().filterIsInstance<Land>()

internal fun Land.trustedPlayerIds(): Set<UUID> =
    trustedPlayers.asSequence().filterIsInstance<UUID>().toSet()

@Suppress("UNCHECKED_CAST")
internal fun LandsIntegration.offlineLandPlayer(playerId: UUID): CompletableFuture<OfflinePlayer?> =
    getOfflineLandPlayer(playerId) as CompletableFuture<OfflinePlayer?>

// Lands 8 exposes these on LandPlayer, while the public compile API (7.25.4) does not.
// On the older API preview only the minimum required capacity. Lands still enforces the claim.
private val claimedChunksGetter = LandPlayer::class.java.methods.firstOrNull { it.name == "getChunksClaimed" && it.parameterCount == 0 }
private val adminEditorGetter = LandPlayer::class.java.methods.firstOrNull { it.name == "isAdminEditor" && it.parameterCount == 0 }

internal fun LandPlayer.claimedChunkCount(): Int = (claimedChunksGetter?.invoke(this) as? Collection<*>)?.size ?: 0
internal fun LandPlayer.bypassesClaimLimits(): Boolean = adminEditorGetter?.invoke(this) == true
