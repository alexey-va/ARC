package ru.arc.weaving

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Sound
import org.bukkit.block.Barrel
import org.bukkit.block.Block
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.util.Vector
import ru.arc.paper.scene.SpatialSceneKey
import kotlin.math.abs

/** Short-lived authority checks always consult the block entity. Never retain a container snapshot. */
internal class ExhibitContext(
    val base: Block, val site: CabinetSite, private val runtime: ExhibitRuntime,
) {
    val key = SpatialSceneKey("exhibit:${base.world.uid}:${base.x}:${base.y}:${base.z}")
    val model = checkNotNull(site.design.exhibit).create()
    val owner get() = site.owner
    val product get() = site.product?.blueprint
    val now get() = Bukkit.getCurrentTick().toLong()
    val barrel: Barrel get() = checkNotNull(live())
    val loaded get() = base.world.isChunkLoaded(base.x shr 4, base.z shr 4)

    fun live() = if (!loaded) null else base.cabinetBarrel()?.takeIf { CabinetSite.read(it) == site }

    val nearby: List<Player> get() {
        val center = at(0, 1, 0)
        return base.world.getNearbyPlayers(center, 9.0).filter { player ->
            player.isOnline && !player.isDead && player.gameMode != GameMode.SPECTATOR && !player.isInvisible &&
                (!player.hasMetadata("vanished") || player.getMetadata("vanished").none { it.asBoolean() }) &&
                player.location.distanceSquared(center) <= 81.0
        }
    }

    fun tell(player: Player, message: String) {
        player.sendActionBar(Component.text(message, TextColor.color(0xFFE0A6)))
    }

    fun say(message: String) = nearby.forEach { tell(it, message) }

    fun sound(sound: Sound, pitch: Float = 1f, volume: Float = .6f) {
        base.world.playSound(at(0, 1, 0), sound, volume.coerceIn(0f, 1.5f), pitch.coerceIn(.5f, 2f))
    }

    fun at(x: Number, y: Number, z: Number): Location {
        val face = site.facing
        return Location(base.world, base.x + .5 + x.toDouble() * face.modZ + z.toDouble() * face.modX,
            base.y + y.toDouble(), base.z + .5 + z.toDouble() * face.modZ - x.toDouble() * face.modX)
    }

    fun local(loc: Location): Vector {
        val offset = loc.toVector().subtract(at(0, 0, 0).toVector())
        return localVector(offset)
    }

    private fun localVector(v: Vector) = with(site.facing) {
        Vector(v.x * modZ - v.z * modX, v.y, v.z * modZ + v.x * modX)
    }

    /** Hit planes for the lettered face and the board share a ray. Reach is checked before projecting. */
    fun aim(player: Player, left: Boolean, column: Int?): ExhibitClick {
        val eye = player.eyeLocation
        val v = localVector(eye.direction)
        val p = local(eye)
        val width = site.design.radius + .5
        val height = site.design.height.toDouble()
        val point = projectExhibit(p, v, model.faceZ, model.tableY, width, height, column)
        return ExhibitClick(player, left, point.x, point.y, point.z)
    }

    fun read(key: String): String? {
        val data = barrel.persistentDataContainer
        val tag = exhibitKey(key)
        if (!data.has(tag, PersistentDataType.STRING)) return null
        return data.get(tag, PersistentDataType.STRING)?.takeIf { it.length <= 4096 }
    }

    fun write(key: String, value: String?) {
        require(key.length in 1..48 && (value == null || value.length <= 4096))
        val tile = barrel
        val data = tile.persistentDataContainer
        val tag = exhibitKey(key)
        if (value == null) data.remove(tag) else data.set(tag, PersistentDataType.STRING, value)
        // The live tile and its native inventory are one persistence boundary.
        tile.update(false, false)
    }

    fun canBuild(player: Player, block: Block) = runtime.buildable(player, listOf(block))
    fun allows(player: Player, block: Block) = runtime.access.allows(player, block)
    fun selectCorners(player: Player, onSelect: (Block, Block) -> Unit) = runtime.select(this, player, onSelect)
    fun passage(open: Boolean) = runtime.passage(this, open)
    fun refresh(other: Block) = runtime.inventory(other)

    fun sit(player: Player, x: Number, y: Number, z: Number): Boolean {
        val point = at(x, y, z)
        point.yaw = (if (site.design == Cabinet.DUET) site.facing.oppositeFace else site.facing).throneYaw
        return runtime.seats.sitAt(player, base, point)
    }

    fun finish(player: Player, blueprint: String, title: String, supplies: Map<Material, Int>): Boolean {
        if (product != null || !site.design.makesProducts || player.uniqueId != owner || live() == null ||
            !player.isOnline || player.world != base.world || player.isDead || player.gameMode == GameMode.SPECTATOR ||
            supplies.isEmpty() || supplies.any { !it.key.isItem || it.key.isAir || it.value !in 1..256 } ||
            !allows(player, base)
        ) return false
        val piece = ExhibitProduct.create(blueprint, title) ?: return false
        val materials = supplies.map { (type, count) -> WorkshopMaterial(type.name, ItemStack(type), count) }
        val inventory = player.inventory
        val storage = inventory.storageContents
        val output = site.design.item(piece)
        when (val exchange = exchangeWorkshop(storage, output, materials, 1, player.gameMode == GameMode.CREATIVE)) {
            LoomPattern.Exchange.Missing -> {
                val missing = materials.first { it.count(storage) < it.need }
                player.sendActionBar(Component.text("Не хватает · ").append(Component.translatable(missing.sample.type.translationKey()))
                    .append(Component.text(" × ${missing.need - missing.count(storage)}")))
            }
            LoomPattern.Exchange.Full -> tell(player, "Освободи одно место в инвентаре")
            is LoomPattern.Exchange.Ready -> {
                inventory.storageContents = exchange.storage
                tell(player, "$title · Готово, поставь на пол")
                return true
            }
        }
        return false
    }
}

internal fun projectExhibit(
    eye: Vector, ray: Vector, faceZ: Double, tableY: Double?, width: Double, height: Double, column: Int?,
): Vector {
    if (column == -10 || column == 10) return Vector(column * .076, .64, 1.08)
    val front = if (eye.z < -.5) -faceZ else faceZ
    val t = if (abs(ray.z) < 1E-5) -1.0 else (front - eye.z) / ray.z
    val lateral = column?.toDouble() ?: 0.0
    val face = if (t in 0.0..7.5) eye.clone().add(ray.clone().multiply(t))
        else Vector(lateral, eye.y, front)
    var x = face.x
    var z = face.z
    if (tableY != null && abs(ray.y) > 1E-5) {
        val distance = (tableY - eye.y) / ray.y
        if (distance in 0.0..7.5) {
            val board = eye.clone().add(ray.clone().multiply(distance))
            if (abs(board.z) <= .74 && abs(board.x) <= width) {
                x = board.x
                z = board.z
            }
        }
    }
    return Vector(x.coerceIn(-width, width), face.y.coerceIn(0.0, height), z.coerceIn(-.74, .74))
}
