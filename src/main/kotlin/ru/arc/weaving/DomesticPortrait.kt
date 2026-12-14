package ru.arc.weaving

import com.destroystokyo.paper.profile.ProfileProperty
import io.papermc.paper.datacomponent.DataComponentTypes
import io.papermc.paper.datacomponent.item.ResolvableProfile
import org.bukkit.Material
import org.bukkit.Material.*
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import java.util.Base64
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

private val texture = Regex("[a-f0-9]{32,64}")
private val knownSkin = Regex("https?://textures[.]minecraft[.]net/texture/([a-f0-9]{32,64})")

/** Only a skin identifier ever crosses the booth. No profile lookup, signature, cape or arbitrary URL. */
internal data class DomesticSkin(val id: UUID, val hash: String) {
    fun head(): ItemStack {
        val profile = ResolvableProfile.resolvableProfile().name("ArcPortrait").uuid(id)
        if (hash.isNotEmpty()) {
            require(texture.matches(hash))
            val json = """{"textures":{"SKIN":{"url":"https://textures.minecraft.net/texture/$hash"}}}"""
            profile.addProperty(ProfileProperty("textures", Base64.getEncoder().encodeToString(json.toByteArray())))
        }
        // Both name and UUID are supplied even for a default skin. Never resolve a dynamic profile.
        val fixed = profile.build()
        check(!fixed.dynamic())
        return ItemStack(PLAYER_HEAD).apply { setData(DataComponentTypes.PROFILE, fixed) }
    }

    companion object {
        fun from(player: Player): DomesticSkin {
            val url = player.playerProfile.textures.skin?.toExternalForm().orEmpty()
            return DomesticSkin(player.uniqueId, knownSkin.matchEntire(url)?.groupValues?.get(1).orEmpty())
        }

        fun read(id: String, hash: String): DomesticSkin? {
            if (id.length != 36 || hash.isNotEmpty() && !texture.matches(hash)) return null
            val uuid = runCatching { UUID.fromString(id) }.getOrNull() ?: return null
            return if (uuid.toString() == id) DomesticSkin(uuid, hash) else null
        }
    }
}

private val plates = mapOf(
    'l' to BROWN_TERRACOTTA, 'g' to GOLD_BLOCK, 'c' to CUT_COPPER, 'i' to IRON_BLOCK,
    'd' to DIAMOND_BLOCK, 'n' to NETHERITE_BLOCK, 'm' to POLISHED_ANDESITE, 't' to GREEN_TERRACOTTA,
)

internal data class DomesticSuit(val code: String = "----") {
    val helm get() = plates[code[0]]
    val coat get() = plates[code[1]]
    val legs get() = plates[code[2]]
    val boots get() = plates[code[3]]

    companion object {
        private val pieces = listOf("HELMET", "CHESTPLATE", "LEGGINGS", "BOOTS")
        private val alloys = mapOf("LEATHER" to 'l', "GOLDEN" to 'g', "COPPER" to 'c', "IRON" to 'i',
            "DIAMOND" to 'd', "NETHERITE" to 'n', "CHAINMAIL" to 'm', "TURTLE" to 't')

        fun read(code: String): DomesticSuit? {
            if (code.length != 4 || code.any { it != '-' && it !in plates } || 't' in code.drop(1)) return null
            return DomesticSuit(code)
        }

        fun from(materials: Iterable<Material>): DomesticSuit {
            val result = CharArray(4) { '-' }
            for (material in materials) {
                val slot = pieces.indexOf(material.name.substringAfter('_'))
                if (slot < 0 || result[slot] != '-') continue
                result[slot] = alloys[material.name.substringBefore('_')] ?: continue
            }
            return DomesticSuit(result.concatToString())
        }
    }
}

internal enum class DomesticPose(val title: String) {
    RELAXED("Смирно"), WAVE("Привет"), JOY("Ура!"), BOW("Поклон");

    fun next() = entries[(ordinal + 1) % entries.size]
}

internal fun ExhibitContext.inFront(p: Player): Boolean {
    if (!p.isOnline || p.isDead || p.world != base.world) return false
    val pos = local(p.location)
    return pos.x in -2.35..2.35 && pos.z in .25..4.6 && pos.y in -1.25..1.45 &&
        p.hasLineOfSight(at(0, 1.91, .49))
}

/** A 32-pixel figure. Each part pivots around the same local player axis, including its armour. */
internal fun ExhibitFrame.domesticFigure(
    key: String, x: Double, floor: Double, z: Double, height: Double, head: ItemStack?,
    suit: DomesticSuit, cloth: Material, pose: DomesticPose = DomesticPose.RELAXED, yaw: Double = 0.0,
    pitch: Double = 0.0, sneaking: Boolean = false,
) {
    val unit = height / 32
    val cosine = cos(yaw)
    val sine = sin(yaw)
    val crouch = sneaking || pose == DomesticPose.BOW
    val drop = if (crouch) 4.0 else 0.0
    val lean = if (crouch) .21 else 0.0
    val leanZ = if (crouch) 1.16 else 0.0
    fun part(
        tag: String, m: Material, px: Double, py: Double, pz: Double, w: Double, h: Double, d: Double,
        roll: Double = 0.0, tilt: Double = 0.0,
    ) {
        box("$key-$tag", m, x + (px * cosine + pz * sine) * unit, floor + py * unit,
            z + (pz * cosine - px * sine) * unit, w * unit, h * unit, d * unit,
            roll = roll, tilt = tilt, yaw = yaw, ticks = 4)
    }
    val coat = suit.coat
    val top = 24 - drop
    val knee = (12 - drop) * .5
    val skin = if (head != null) WHITE_TERRACOTTA else STRIPPED_OAK_WOOD
    for (s in listOf(-1, 1)) {
        val legX = s * 2.035
        part("leg-$s", suit.legs ?: BLUE_TERRACOTTA, legX, knee + 1.53, -.13, 3.92, 2 * knee - 2.92, 4.01)
        part("boot-$s", suit.boots ?: DARK_OAK_PLANKS, legX, 1.61, .28, 4.027, 3.22, 4.718)
        if (crouch) part("knee-$s", suit.legs ?: BLUE_TERRACOTTA, legX, knee + .64, 1.59, 3.82, 2.61, 2.31)
        val roll = when (pose) {
            DomesticPose.WAVE -> if (s == 1) 2.63 else -.095
            DomesticPose.JOY -> 2.655 * s
            DomesticPose.BOW -> .21 * s
            DomesticPose.RELAXED -> 0.0
        }
        val ax = 6.113 * s
        val az = leanZ * .52
        fun arm(tag: String, m: Material, k: Double, h: Double, size: Double) {
            part("$tag-$s", m, ax + k * sin(roll), top - 1.97 - k * cos(roll), az, size, h, size, roll)
        }
        arm("sleeve", cloth, 2.28, 8.44, 3.887)
        arm("hand", skin, 8.23, 3.54, 3.72)
        if (coat != null) arm("shoulder", coat, .04, 4.75, 4.4)
    }
    part("coat", coat ?: cloth, 0.0, top - 5.86, leanZ * .45, 8.124, 12.02, 4.182, tilt = lean)
    part("belt", DARK_OAK_PLANKS, 0.0, top - 10.655, -.11, 8.291, 1.477, 4.985, tilt = lean)
    part("buckle", GOLD_BLOCK, 0.0, top - 10.583, 2.53, 1.66, 1.254, .572, tilt = lean)
    val hy = top + 3.97
    val nod = if (pose == DomesticPose.BOW) .285 else pitch
    if (head != null) {
        // The FIXED head model is centred and measures half a block at unit scale.
        item("$key-head", head, x + leanZ * sine * unit, floor + hy * unit, z + leanZ * cosine * unit,
            16 * unit, yaw = yaw, tilt = nod, ticks = 4)
    } else {
        part("bust", STRIPPED_OAK_WOOD, 0.0, hy, leanZ, 8.0, 8.0, 8.0)
        part("hair", DARK_OAK_PLANKS, 0.0, hy + 3.234, leanZ, 8.21, 1.872, 8.19)
        for (s in listOf(-1, 1)) part("eye-$s", BLACK_CONCRETE, 1.98 * s, hy, leanZ + 4.05, 1.18, 1.02, .285)
    }
    suit.helm?.let { helmet ->
        // Leave the face open, including while looking up and down.
        part("cap", helmet, 0.0, hy + 3.966 * cos(nod), leanZ + 3.966 * sin(nod), 9.7, 1.551, 9.379, tilt = nod)
        for (s in listOf(-1, 1)) {
            part("temple-$s", helmet, s * 4.107, hy + .84 * cos(nod), leanZ + .84 * sin(nod), 1.02, 4.325, 8.78, tilt = nod)
        }
    }
}
