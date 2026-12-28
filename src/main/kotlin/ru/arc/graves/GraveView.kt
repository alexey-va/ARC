package ru.arc.graves

import java.util.UUID

/** Read-only menu and marker projection. Player items remain in the durable store. */
internal data class GraveView(
    val id: UUID,
    val ownerId: UUID,
    val server: String,
    val world: String,
    val x: Int,
    val y: Int,
    val z: Int,
    val createdAt: Long,
    val expiresAt: Long,
    val experience: Int,
    val items: List<GraveItem>,
    val ownerName: String? = null,
    val appearance: GraveAppearanceChoice? = null,
    /** Local scenery projection only; never eligible for recovery or network discovery. */
    val decorative: Boolean = false,
    val cosmeticYaw: Float? = null,
) {
    fun active(now: Long): Boolean = expiresAt < 0 || expiresAt > now
}

internal data class GraveItem(val nameJson: String, val amount: Int) {
    companion object {
        /** An oversized display name must not hide a recoverable grave. */
        fun summary(nameJson: String, amount: Int): GraveItem {
            val name = nameJson.takeIf {
                it.length in 1..512 && it.toByteArray(Charsets.UTF_8).size <= 1024 && it.none(Char::isISOControl)
            } ?: """{"text":"Предмет"}"""
            return GraveItem(name, amount)
        }
    }
}
