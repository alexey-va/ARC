package ru.arc.weaving

import org.bukkit.Material
import org.bukkit.Material.*
import org.bukkit.Sound
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal class GothicDock : Exhibit() {
    override val metal = true
    override val publicUse = true
    override val hint = "ПКМ повернёт штурвал и выпустит корабль из дока"
    private var start: Long? = null
    private var age = 0

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        if (start != null) return c.tell(a.player, "Идёт полёт · корабль вернётся в док")
        start = c.now
        c.sound(Sound.BLOCK_CHAIN_PLACE, .64f)
        c.tell(a.player, "Зажимы расходятся · смотри на двигатели слева")
    }

    override fun tick(c: ExhibitContext): Boolean {
        val elapsed = c.now - (start ?: return false)
        val old = age
        age = elapsed.coerceIn(0, 204).toInt()
        if (old < 12 && age >= 12) c.sound(Sound.BLOCK_PISTON_CONTRACT, .55f)
        if (old < 38 && age >= 38) c.sound(Sound.ITEM_ELYTRA_FLYING, .62f, .51f)
        if (old < 186 && age >= 186) c.sound(Sound.BLOCK_PISTON_EXTEND, .64f)
        if (age >= 204) {
            start = null
            age = 0
        }
        return true
    }

    override fun draw(f: ExhibitFrame) = drawStage(f, age)

    internal fun drawStage(f: ExhibitFrame, t: Int) {
        val steer = gothicEase(t / 19.0) * gothicEase((204 - t) / 18.0)
        val open = gothicEase((t - 9) / 21.0) * gothicEase((197 - t) / 21.0)
        val power = gothicEase((t - 24) / 14.0) * gothicEase((165 - t) / 25.0)
        val travel = gothicEase((t - 39) / 56.0) * gothicEase((174 - t) / 52.0)
        val turn = steer * 1.43
        f.box("wheel-mount", CHISELED_DEEPSLATE, 0, 1.149, .116, .534, .326, .471)
        f.box("shaft", EXPOSED_COPPER, 0, 1.182, .36, .134, .134, .316)
        for (i in 0..7) {
            val a = i * PI / 4 + turn
            f.box("rim$i", GOLD_BLOCK, .273 * cos(a), 1.182 + .273 * sin(a), .563, .054, .239,
                .047 + i % 2 * .013, roll = a, ticks = 4)
            f.box("handle$i", EXPOSED_COPPER, .312 * cos(a), 1.182 + .312 * sin(a), .543, .157, .046,
                .059, roll = a, ticks = 4)
            if (i < 4) {
                f.box("spoke$i", GOLD_BLOCK, 0, 1.182, .510 + .006 * i, .504, .032, .034, roll = a, ticks = 4)
            }
        }
        f.box("hub", NETHERITE_BLOCK, 0, 1.182, .547, .177, .177, .105, roll = turn, ticks = 4)
        f.box("pilot", if (open > .8) SEA_LANTERN else REDSTONE_BLOCK, 0, 1.182, .603, .091, .091, .058,
            roll = turn + PI / 4, lit = true, ticks = 4)

        for (s in listOf(-1, 1)) {
            val x = s * 2.209
            f.box("foot$s", POLISHED_BLACKSTONE, x, .158, -.133, .57, .316, .944)
            f.box("plinth$s", CHISELED_DEEPSLATE, x, .604, -.117, .451, .668, .837)
            f.box("post$s", DEEPSLATE_TILES, x, 2.061, -.134, .364, 2.324, .667)
            f.box("rail$s", EXPOSED_COPPER, x, 2.026, .208, .154, 2.295, .142)
            f.box("cable$s", GOLD_BLOCK, x, 2.026, .29, .046, 2.306, .038)
            f.box("capital$s", NETHERITE_BLOCK, x, 3.244, -.112, .543, .283, .846)
            f.box("finial$s", POLISHED_BLACKSTONE, x, 3.71, -.13, .206, .666, .354)
            f.box("lamp$s", OCHRE_FROGLIGHT, x, 4.071, -.122, .16, .16, .217, roll = PI / 4, lit = true)
            val z = -.204 + s * .006
            f.beam("rib$s", POLISHED_DEEPSLATE, x, 3.218, z, s * 1.491, 4.053, z, .283)
            f.beam("vault$s", NETHERITE_BLOCK, s * 1.576, 4.006, z - .043, 0, 4.779, z - .043, .322)
            f.beam("arch-trim$s", GOLD_BLOCK, x, 3.247, z + .196, s * 1.526, 4.012, z + .196, .066)
            f.beam("vault-trim$s", GOLD_BLOCK, s * 1.551, 4.002, z + .212, 0, 4.751, z + .212, .064)
            f.box("node$s", GOLD_BLOCK, s * 1.536, 4.029, .042, .231, .231, .132, roll = PI / 4)
            f.box("node-gem$s", OXIDIZED_COPPER, s * 1.536, 4.029, .123, .11, .11, .092, roll = PI / 4)
            // Telescoping jaws grip the lower hull, then retreat into the pylons.
            f.box("arm$s", POLISHED_BLACKSTONE, 1.85 * s, 1.794, -.122, .85, .247, .398)
            f.box("piston$s", IRON_BLOCK, s * (1.479 + .45 * open), 1.794, .015, .77, .111, .224, ticks = 4)
            val grip = s * (1.139 + .612 * open)
            f.box("clamp$s", EXPOSED_COPPER, grip, 1.865, .154, .199, .348, .336, ticks = 4)
            f.box("grip$s", GOLD_BLOCK, grip, 2.008, .29, .245, .066, .109, ticks = 4)
        }
        f.box("arch-key", GILDED_BLACKSTONE, 0, 4.668, -.039, .414, .414, .364, roll = PI / 4)
        f.box("arch-star", SEA_LANTERN, 0, 4.668, .144, .182, .182, .085, roll = PI / 4, lit = true)
        val pitch = .127 * sin(PI * travel)
        val scale = 1 - .583 * travel
        val originX = .975 * travel
        val originY = 2.23 + 1.012 * travel + .047 * sin(t * .179) * travel
        val originZ = -.11 + .568 * travel
        fun part(k: String, m: Material, u: Double, v: Double, d: Double, w: Double, h: Double, l: Double,
                 angle: Double = .0, lit: Boolean = false) {
            f.box("ship-$k", m, originX + (u * cos(pitch) - v * sin(pitch)) * scale,
                originY + (v * cos(pitch) + u * sin(pitch)) * scale, originZ + d * scale,
                w * scale, h * scale, l * scale, roll = angle + pitch, lit = lit, ticks = 4)
        }
        part("hull", POLISHED_BLACKSTONE, .0, .0, .0, 2.921, .369, .531)
        part("keel", DEEPSLATE_TILES, -.103, -.227, .001, 2.344, .182, .371)
        part("gondola", EXPOSED_COPPER, -.14, -.331, .004, 1.266, .119, .257)
        part("stern", GILDED_BLACKSTONE, -1.279, .143, .0, .47, .489, .573)
        part("prow", BONE_BLOCK, 1.36, .067, .0, .358, .499, .571, -.191)
        part("ram", GOLD_BLOCK, 1.59, -.072, .0, .144, .397, .392, -.209)
        part("flank", GOLD_BLOCK, -.021, .122, .277, 2.762, .051, .059)
        part("stripe", RED_NETHER_BRICKS, -.007, -.035, .28, 2.792, .143, .074)
        for (i in -4..4) part("port$i", OCHRE_FROGLIGHT, i * .291, -.037, .317, .116, .074, .036, lit = true)
        part("deck", GOLD_BLOCK, -.091, .228, .0, 2.427, .102, .481)
        part("nave", POLISHED_DEEPSLATE, -.185, .469, -.011, 1.785, .467, .389)
        part("roof", DARK_PRISMARINE, -.16, .716, -.011, 1.742, .117, .365)
        for (i in -2..2) {
            val u = i * .323 - .182
            val h = when (i) { 0 -> .793; -2, 2 -> .501; else -> .321 }
            part("glass$i", LIGHT_BLUE_CONCRETE, u, .468, .202, .123, .287, .056, lit = true)
            part("gothic$i", SEA_LANTERN, u, .621, .208, .091, .091, .062, PI / 4, true)
            part("spire$i", if (i == 0) CHISELED_DEEPSLATE else DARK_PRISMARINE, u, .743 + h * .33,
                -.059, .201, h * .75, .244)
            part("cap$i", GOLD_BLOCK, u, .716 + .74 * h, -.063, .224, .046, .278)
            part("needle$i", EXPOSED_COPPER, u, .777 + .829 * h, -.056, .089, .263, .114)
        }
        part("lantern", SEA_LANTERN, -.182, 1.601, -.057, .093, .093, .101, PI / 4, true)
        for (s in listOf(-1, 1)) {
            val v = .066 + s * .139
            part("engine$s", EXPOSED_COPPER, -1.553, v, -.015, .201, .199, .384)
            part("jet$s", if (power > .2) SEA_LANTERN else WARPED_WART_BLOCK,
                -1.672, v, -.016, .091, .139, .273, lit = power > .1)
            if (power > 0) {
                val plume = power * (.272 + .102 * sin(.49 * t + s))
                part("flame$s", LIGHT_BLUE_STAINED_GLASS, -1.71 - plume / 2, v, -.012, plume, .106, .167, lit = true)
                part("spark$s", SEA_LANTERN, -1.69 - plume * .317, v, .082, plume * .694, .063, .082, lit = true)
            }
        }
    }
}
