package ru.arc.aurora

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.HeightMap
import org.bukkit.FluidCollisionMode
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.entity.Display
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Transformation
import org.bukkit.util.RayTraceResult
import org.bukkit.util.Vector
import org.joml.Quaternionf
import org.joml.Vector3f
import org.mockbukkit.mockbukkit.ServerMock
import org.mockbukkit.mockbukkit.entity.PlayerMock
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.ScheduledTask
import ru.arc.core.TaskScheduler
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.display.PaperVisualAudience
import ru.arc.paper.display.VisualDetail
import ru.arc.paper.particle.PaperViewerParticles
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class AuroraEngineTest : FreeSpec({
    "a turn or opaque wall skips a finite stroke in place without rewinding, repairing or replaying" {
        val settings = skySettings(points = 64, shape = AuroraShape.WAVE, packets = 8)
            .copy(nativeBudgetMicros = Int.MAX_VALUE)
        withEngine(settings, checkSight = true) { fixture ->
            fixture.event = settings.profiles
            fixture.advance(8)
            val world = fixture.player.world as EngineWorld
            val cursor = fixture.strokeCursors().single()
            val before = cursor.position
            (before > 0) shouldBe true
            val target = fixture.currentScenePoints()[32]
            fixture.look(target, away = true)
            val sent = fixture.locations.size
            val rays = world.rays
            fixture.advance(5)
            fixture.locations.size shouldBe sent
            cursor.position shouldBe before + 5
            world.rays shouldBe rays
            fixture.look(target)
            fixture.advance(1)
            fixture.locations.size shouldBe sent + 1
            fixture.locations.last() shouldBe fixture.currentScenePoints()[before + 5]

            world.wall = true
            fixture.paper.performTicks(6)
            fixture.advance(4)
            fixture.locations.size shouldBe sent + 1
            world.wall = false
            fixture.paper.performTicks(6)
            fixture.advance(1)
            fixture.locations.size shouldBe sent + 2
            fixture.locations.last() shouldBe fixture.currentScenePoints()[before + 10]
        }
    }

    "an even stroke interval still drops alternate distant heads and advances the full path" {
        val base = skySettings(points = 64, shape = AuroraShape.LINE, packets = 8)
        val profile = base.profiles.single().copy(updateTicks = 2)
        withEngine(base.copy(profiles = listOf(profile), nativeBudgetMicros = Int.MAX_VALUE), checkSight = true) { fixture ->
            fixture.event = fixture.settings.profiles
            fixture.advance(8)
            val target = fixture.currentScenePoints()[32]
            fixture.player.teleport(target.clone().add(0.0, 0.0, -55.0)) shouldBe true
            fixture.look(target)
            val cursor = fixture.strokeCursors().single()
            val before = cursor.position
            val sent = fixture.locations.size
            fixture.advance(20)
            cursor.position shouldBe before + 10
            fixture.locations.size shouldBe sent + 5
        }
    }

    "a private lantern resumes at its current age and slows only with horizontal distance" {
        val base = skySettings(points = 3, shape = AuroraShape.SKY_LANTERNS, packets = 3)
        val profile = base.profiles.single().copy(skyModel = AuroraSkyModel(), updateTicks = 3)
        withEngine(base.copy(profiles = listOf(profile), nativeBudgetMicros = Int.MAX_VALUE), checkSight = true) { fixture ->
            fixture.preview = fixture.settings.profiles
            fixture.advance(42)
            val key = fixture.activeModels.keys.single() as AuroraSkyView
            // More than 48 blocks vertically, but still full detail in the field's XZ radius.
            (abs(key.center.y - fixture.player.y) > 48.0) shouldBe true
            val before = fixture.modelUpdates.size
            fixture.advance(12)
            fixture.modelUpdates.size shouldBe before + 4
            fixture.look(key.center, away = true)
            val turn = fixture.modelUpdates.size
            fixture.advance(12)
            fixture.modelUpdates.size shouldBe turn
            fixture.activeModels shouldBe emptyMap()
            fixture.look(key.center)
            fixture.advance(1)
            fixture.activeModels.keys shouldBe setOf(key)
            fixture.modelUpdates.last().progress shouldBe fixture.currentSkyAge().toDouble() / (profile.sceneDurationTicks - 1)

            val far = key.center.clone().add(0.0, 0.0, -55.0)
            fixture.player.teleport(far) shouldBe true
            fixture.look(key.center)
            val start = fixture.modelUpdates.size
            fixture.advance(24)
            fixture.modelUpdates.size shouldBe start + 4
            fixture.activeModels.keys shouldBe setOf(key)
        }
    }

    "a shared show follows each spectator's view and skips distant particles while its owner looks away" {
        val base = skySettings(points = 64, shape = AuroraShape.LINE, packets = 36)
        withEngine(base.copy(viewersPerTick = 3, nativeBudgetMicros = Int.MAX_VALUE), highSky = true, checkSight = true) { fixture ->
            fixture.admin(true)
            val origin = fixture.player.location
            val near = fixture.joinAdditional("Near")
            val far = fixture.joinAdditional("Far", origin.clone().add(0.0, 0.0, -32.0))
            fixture.engine.startShowcase(fixture.player, AuroraShape.LINE) shouldBe true
            fixture.look(origin.clone().add(0.0, 16.0, 32.0), away = true)
            fixture.advance(70)
            val counts = fixture.emissions.groupingBy { it.viewer }.eachCount()
            counts.keys shouldBe setOf(near.uniqueId, far.uniqueId)
            (counts.getValue(far.uniqueId) in 1 until counts.getValue(near.uniqueId)) shouldBe true
            fixture.player.teleport(origin) shouldBe true
            fixture.advance(80)
            fixture.emissions.any { it.viewer == fixture.player.uniqueId } shouldBe true
        }
    }

    "turning away retires shared models only after the last spectator loses sight" {
        val base = skySettings(points = 3, shape = AuroraShape.SKY_LANTERNS, packets = 36)
        val profile = base.profiles.single().copy(skyModel = AuroraSkyModel(), updateTicks = 3)
        val settings = base.copy(profiles = listOf(profile), viewersPerTick = 2, nativeBudgetMicros = Int.MAX_VALUE)
        withEngine(settings, highSky = true, checkSight = true) { fixture ->
            fixture.admin(true)
            val origin = fixture.player.location
            val spectator = fixture.joinAdditional("Spectator")
            fixture.engine.startShowcase(fixture.player, profile.shape) shouldBe true
            fixture.look(origin.clone().add(0.0, 16.0, 32.0), away = true)
            fixture.advance(60)
            val visible = fixture.activeModels.keys.toSet()
            visible.isNotEmpty() shouldBe true
            spectator.teleport(fixture.player.location) shouldBe true
            val before = fixture.modelUpdates.size
            fixture.advance(8)
            fixture.activeModels shouldBe emptyMap()
            fixture.modelUpdates.size shouldBe before
            spectator.teleport(origin) shouldBe true
            fixture.advance(4)
            fixture.activeModels.keys.intersect(visible).isNotEmpty() shouldBe true
        }
    }

    "ordinary points share one transient sight test per patch and never reuse it for the next random anchor" {
        val base = engineSettings(points = 12)
        val profile = base.profiles.single().copy(verticalMin = 10.0, verticalMax = 10.0)
        withEngine(base.copy(profiles = listOf(profile), packetsPerViewer = 12, nativeBudgetMicros = Int.MAX_VALUE),
            checkSight = true) { fixture ->
            val world = fixture.player.world as EngineWorld
            fixture.permission(true)
            fixture.pass()
            world.rays shouldBe 1
            fixture.locations.size shouldBe 12
            world.wall = true
            fixture.advance(1)
            world.rays shouldBe 2
            fixture.locations.size shouldBe 12
        }
    }

    "selected track finishes all nine strokes under a one-packet cap and restarts until tick 3600" {
        val base = skySettings(points = 24, shape = AuroraShape.TRACK_PAIR)
        val track = base.profiles.single().copy(sceneDurationTicks = 40, skyTracers = 4, skyRefreshTicks = 12)
        withEngine(base.copy(profiles = listOf(track), nativeBudgetMicros = Int.MAX_VALUE), highSky = true) { fixture ->
            fixture.admin(true)
            fixture.engine.startShowcase(fixture.player, track.shape) shouldBe true
            var firstEmission = 0
            while (fixture.emissions.isEmpty() && firstEmission < 120) {
                fixture.advance(1)
                firstEmission++
            }
            fixture.emissions.isNotEmpty() shouldBe true
            val firstStrokes = fixture.strokeCursors()
            firstStrokes.size shouldBe AuroraShowcase.COPY_COUNT
            firstStrokes.map { it.position }.distinct().size shouldBe AuroraShowcase.COPY_COUNT
            repeat(700 - firstEmission) {
                val before = fixture.emissions.size
                fixture.advance(1)
                (fixture.emissions.size - before <= 1) shouldBe true
            }
            firstStrokes.all { it.position == track.points } shouldBe true
            val restarted = fixture.strokeCursors()
            restarted.size shouldBe firstStrokes.size
            restarted.zip(firstStrokes).none { (current, previous) -> current === previous } shouldBe true
            fixture.emissions.all { it.viewer == fixture.player.uniqueId && it.force } shouldBe true

            fixture.advance(AuroraShowcase.SELECTED_DURATION_TICKS.toInt() - 701)
            fixture.sceneRows(0).size shouldBe AuroraShowcase.COPY_COUNT
            val beforeExpiry = fixture.emissions.size
            fixture.advance(25)
            fixture.sceneRows(0) shouldBe emptyList()
            fixture.emissions.size shouldBe beforeExpiry
        }
    }

    "selected particle showcases share the same positions up to 64 blocks in the invocation world" {
        val base = skySettings(packets = 12)
        val point = base.profiles.single().copy(id = "point", count = 1)
        val curtain = point.copy(id = "curtain", shape = AuroraShape.AURORA_CURTAIN, points = 48, count = 2, skyTracers = 8)
        val settings = base.copy(profiles = listOf(point, curtain), viewersPerTick = 3, nativeBudgetMicros = Int.MAX_VALUE)
        withEngine(settings, highSky = true) { fixture ->
            val owner = fixture.player
            val origin = owner.location
            val atLimit = fixture.joinAdditional("AtShowcaseLimit", origin.clone().add(0.0, 0.0, -64.0))
            val outside = fixture.joinAdditional("OutsideShowcaseLimit", origin.clone().add(0.0, 64.01, 0.0))
            fixture.engine.startShowcase(atLimit, AuroraShape.POINT) shouldBe false
            fixture.admin(true)

            fun emissionsSince(index: Int) = fixture.emissions.drop(index).zip(fixture.locations.drop(index))
                .groupBy { it.first.viewer }

            fixture.engine.startShowcase(owner, AuroraShape.POINT) shouldBe true
            fixture.advance(100)
            fixture.sceneRows(0).map { it.split(',')[2] } shouldBe List(AuroraShowcase.COPY_COUNT) { point.id }
            val first = emissionsSince(0)
            first.keys shouldBe setOf(owner.uniqueId, atLimit.uniqueId)
            first.getValue(owner.uniqueId).map { it.second } shouldBe first.getValue(atLimit.uniqueId).map { it.second }
            fixture.emissions.all { it.count == 1 && it.force } shouldBe true

            val otherWorld = fixture.paper.addSimpleWorld("showcase-elsewhere")
            outside.teleport(Location(otherWorld, origin.x, origin.y, origin.z)) shouldBe true
            fixture.engine.changeWorld(outside.uniqueId)
            owner.teleport(origin.clone().apply { yaw = -90f }) shouldBe true
            val beforeReplacement = fixture.emissions.size
            fixture.engine.startShowcase(owner, AuroraShape.AURORA_CURTAIN) shouldBe true
            fixture.advance(130)
            val replacement = emissionsSince(beforeReplacement)
            replacement.keys shouldBe first.keys
            replacement.getValue(owner.uniqueId).map { it.second } shouldBe replacement.getValue(atLimit.uniqueId).map { it.second }
            replacement.values.flatten().all { (emission, location) -> emission.count == 2 && location.x - origin.x > 20.0 } shouldBe true
        }
    }

    "selected lanterns rotate all nine display groups under a cap smaller than one configured group" {
        val base = skySettings(points = 6, shape = AuroraShape.SKY_LANTERNS)
        val lantern = base.profiles.single().copy(sceneDurationTicks = 80, updateTicks = 4, skyModel = AuroraSkyModel())
        withEngine(base.copy(profiles = listOf(lantern)), highSky = true) { fixture ->
            val observer = fixture.joinAdditional("LanternObserver")
            fixture.admin(true)
            fixture.engine.startShowcase(fixture.player, AuroraShape.SKY_LANTERNS) shouldBe true
            repeat(270) {
                val before = fixture.modelUpdates.size
                fixture.advance(1)
                (fixture.modelUpdates.drop(before).sumOf { it.centers.size } <= 1) shouldBe true
            }
            val keys = fixture.modelUpdates.map { it.key }.toSet()
            keys.size shouldBe AuroraShowcase.COPY_COUNT
            fixture.modelUpdates.all { it.centers.size == 1 && it.viewer == fixture.player.uniqueId } shouldBe true
            fixture.retiredModels.map { it.key }.toSet() shouldBe keys
            fixture.activeModels.isNotEmpty() shouldBe true
            fixture.showcaseAudiences[fixture.player.uniqueId] shouldBe setOf(fixture.player.uniqueId, observer.uniqueId)
            fixture.emissions shouldBe emptyList()

            val beforeStop = fixture.modelUpdates.size
            fixture.engine.stopShowcase(fixture.player.uniqueId)
            fixture.activeModels shouldBe emptyMap()
            fixture.showcaseAudiences[fixture.player.uniqueId] shouldBe null
            fixture.advance(100)
            fixture.modelUpdates.size shouldBe beforeStop
        }
    }

    "the bundled glider sends all four moving parts in the ordinary field and retires on leaving range" {
        val bundled = AuroraConfig.parse(YamlConfiguration().apply {
            loadFromString(checkNotNull(javaClass.classLoader.getResourceAsStream("config.yml")).bufferedReader().use { it.readText() })
        })
        val profile = bundled.eventPresets.getValue("treasure-hunt").single { it.shape == AuroraShape.FEATHER_GLIDER }
        val settings = skySettings(packets = 36).copy(profiles = listOf(profile), nativeBudgetMicros = Int.MAX_VALUE)
        withEngine(settings, highSky = true) { fixture ->
            fixture.permission(true)
            fixture.loadChunks(8)
            fixture.advance(120)
            val key = fixture.activeModels.keys.single()
            val poses = fixture.modelUpdates.filter { it.key === key && it.scales.all { scale -> scale > 0f } }
            (poses.size >= 2) shouldBe true
            poses.all { it.indices == 0 until 4 && it.viewer == fixture.player.uniqueId } shouldBe true
            (poses.map { it.centers }.distinct().size > 1) shouldBe true
            fixture.emissions shouldBe emptyList()

            fixture.player.teleport(poses.last().centers.first().clone().add(0.0, 0.0, 86.0)) shouldBe true
            fixture.engine.tick()
            fixture.activeModels shouldBe emptyMap()
        }
    }

    "a one-request showcase visits all four stable parts of every glider within a single cycle" {
        val settings = skySettings(points = 4, shape = AuroraShape.FEATHER_GLIDER).copy(nativeBudgetMicros = Int.MAX_VALUE)
        withEngine(settings, highSky = true) { fixture ->
            fixture.admin(true)
            fixture.engine.startShowcase(fixture.player, AuroraShape.FEATHER_GLIDER) shouldBe true
            repeat(225) {
                val before = fixture.modelUpdates.size
                fixture.advance(1)
                (fixture.modelUpdates.drop(before).sumOf { it.centers.size } <= 1) shouldBe true
            }
            val copies = fixture.modelUpdates.groupBy { it.key }
            copies.size shouldBe AuroraShowcase.COPY_COUNT
            for (updates in copies.values) {
                updates.windowed(4).any { cycle ->
                    cycle.all { it.scales.single() > 0f } && cycle.zipWithNext().all { (a, b) -> a.progress < b.progress } &&
                        cycle.flatMap { it.indices }.toSet() == (0 until 4).toSet()
                } shouldBe true
            }
            fixture.engine.stopShowcase(fixture.player.uniqueId)
            fixture.activeModels shouldBe emptyMap()
        }
    }

    "changing viewers retires their shared displays without replacing the owner's scene" {
        val shape = AuroraShape.FEATHER_GLIDER
        val settings = skySettings(points = 4, shape = shape, packets = 36)
            .copy(viewersPerTick = 3, nativeBudgetMicros = Int.MAX_VALUE)
        withEngine(settings, highSky = true) { fixture ->
            val owner = fixture.player
            val guest = fixture.joinAdditional("ChangingWorld")
            val quitter = fixture.joinAdditional("QuittingShowcase")
            val origin = owner.location
            val otherWorld = fixture.paper.addSimpleWorld("showcase-destination")
            val destination = Location(otherWorld, origin.x, origin.y, origin.z)
            fixture.admin(true)
            fixture.engine.startShowcase(owner, shape) shouldBe true
            fixture.advance(160)
            val firstScene = fixture.activeModels.keys.toSet()
            firstScene.isNotEmpty() shouldBe true
            fixture.showcaseAudiences[owner.uniqueId] shouldBe setOf(owner.uniqueId, guest.uniqueId, quitter.uniqueId)

            guest.teleport(destination) shouldBe true
            fixture.engine.changeWorld(guest.uniqueId)
            fixture.showcaseAudiences[owner.uniqueId] shouldBe setOf(owner.uniqueId, quitter.uniqueId)
            fixture.engine.quit(quitter.uniqueId)
            fixture.showcaseAudiences[owner.uniqueId] shouldBe setOf(owner.uniqueId)
            fixture.activeModels.keys shouldBe firstScene

            fixture.engine.startShowcase(owner, shape) shouldBe true
            fixture.activeModels shouldBe emptyMap()
            fixture.advance(160)
            fixture.activeModels.isNotEmpty() shouldBe true
            fixture.activeModels.keys.intersect(firstScene) shouldBe emptySet()
            val beforeWorldChange = fixture.modelUpdates.size
            owner.teleport(destination) shouldBe true
            fixture.engine.changeWorld(owner.uniqueId)
            fixture.activeModels shouldBe emptyMap()
            fixture.showcaseAudiences[owner.uniqueId] shouldBe null
            fixture.advance(25)
            fixture.modelUpdates.size shouldBe beforeWorldChange
        }
    }

    "partial glider poses retain their private packet handles, materials and rotated item axes" {
        val profile = skySettings(points = 4, shape = AuroraShape.FEATHER_GLIDER).profiles.single()
        withEngine { fixture ->
            val packets = mockk<PaperPacketDisplays>()
            val handles = mutableListOf<PacketItemDisplay>()
            val materials = mutableListOf<Material>()
            every { packets.spawnItem(any(), any()) } answers {
                materials += arg<ItemStack>(1).type
                mockk<PacketItemDisplay>(relaxed = true).also(handles::add)
            }
            val displays = AuroraLanternDisplays(packets)
            val centers = List(profile.points) { fixture.player.location.clone().add(it.toDouble(), 2.0, 0.0) }
            val key = AuroraSkyView(PaperVisualAudience(8.0, 16.0, 16.0), centers.first(), 4.0)
            val yaw = 0.75
            val pitch = 0.3
            val size = 2.5
            for ((index, center) in centers.withIndex()) {
                displays.updateMiniature(key, fixture.player, profile, index, listOf(center), 0.4, yaw, pitch, size)
            }
            handles.size shouldBe profile.points
            for ((index, handle) in handles.withIndex()) {
                val part = AuroraSkyMiniatures.part(profile.shape, index, 0.4)
                materials[index] shouldBe part.material
                val rotation = Quaternionf().rotateY(yaw.toFloat()).rotateX(pitch.toFloat()).mul(part.rotation)
                val pose = Transformation(Vector3f(), rotation, Vector3f(part.scale).mul(size.toFloat()), Quaternionf())
                verify { handle.billboard = Display.Billboard.FIXED }
                verify { handle.itemDisplayTransform = ItemDisplay.ItemDisplayTransform.NONE }
                verify { handle.isVisibleByDefault = false }
                verify { handle.transformation = pose }
                verify(exactly = 1) { handle.showTo(fixture.player) }
            }
            displays.updateMiniature(key, fixture.player, profile, 2, centers.subList(2, 4), 0.6, yaw, pitch, size)
            handles.size shouldBe profile.points
            handles.take(2).forEach { handle -> verify(exactly = 0) { handle.teleport(any()) } }
            handles.drop(2).forEach { handle -> verify(exactly = 1) { handle.teleport(any()) } }
            displays.retain(fixture.player.uniqueId, emptySet())
            handles.forEach { handle -> verify(exactly = 1) { handle.remove() } }
        }
    }

    "an illustration follows the existing shared show and stamps its model only when spawning the figure" {
        val shape = AuroraShape.JU_FUFU_2D
        val model = AuroraSkyModel(Material.BOOK, 173)
        val settings = skySettings(shape = shape, points = AuroraSkyMiniatures.partCount(shape))
            .copy(nativeBudgetMicros = Int.MAX_VALUE, showcaseIllustrations = mapOf(shape to model))
        withEngine(settings, highSky = true) { fixture ->
            val player = fixture.player
            val observer = fixture.joinAdditional("IllustrationObserver")
            val packets = mockk<PaperPacketDisplays>(relaxed = true)
            val anchors = mutableSetOf<Location>()
            val handles = mutableListOf<Pair<ItemStack, PacketItemDisplay>>()
            every { packets.spawnItem(any(), any()) } answers {
                anchors += arg<Location>(0).clone()
                mockk<PacketItemDisplay>(relaxed = true).also { handles += arg<ItemStack>(1) to it }
            }
            val displays = AuroraLanternDisplays(packets)
            every { fixture.lanterns.setShowcaseAudience(any(), any()) } answers {
                displays.setShowcaseAudience(arg(0), arg(1))
            }
            every { fixture.lanterns.removeViewer(any()) } answers { displays.removeViewer(arg(0)) }
            every { fixture.lanterns.updateStory(any(), any(), any(), any(), any(), any(), any(), any()) } answers {
                val parts = arg<List<AuroraLanternDisplays.Part>>(4)
                parts.first().material shouldBe model.material
                parts.mapNotNull { it.customModelData } shouldBe listOf(model.customModelData)
                displays.updateStory(arg(0), arg(1), arg(2), arg(3), parts, arg(5), arg(6), arg(7))
            }

            fixture.admin(true)
            fixture.engine.startShowcase(player, shape) shouldBe true
            fixture.advance(shape.storyDurationTicks + 100)
            anchors.size shouldBe 1
            verify(exactly = 1) { packets.createDetailGroup(any(), any(), any(), any(), any()) }
            handles.size shouldBe AuroraSkyMiniatures.partCount(shape)
            val portrait = handles.filter { (item, _) -> item.itemMeta.hasCustomModelData() }.single().first
            portrait.type shouldBe model.material
            portrait.itemMeta.customModelData shouldBe model.customModelData
            handles.forEach { (_, handle) ->
                verify(exactly = 1) { handle.billboard = Display.Billboard.CENTER }
                verify(exactly = 1) { handle.audienceGroup = any() }
                verify(exactly = 0) { handle.teleport(any()) }
                verify(exactly = 0) { handle.showTo(player) }
                verify(exactly = 0) { handle.showTo(observer) }
            }

            fixture.engine.stopShowcase(player.uniqueId)
            handles.forEach { (_, handle) -> verify(exactly = 1) { handle.remove() } }
        }
    }

    "Ju Fufu keeps the vanilla face by default and substitutes only the configured 3D face" {
        val shape = AuroraShape.JU_FUFU
        val face = AuroraJuFufu.packFaceIndex
        val fallback = (0 until AuroraSkyMiniatures.partCount(shape)).filter {
            it != face && AuroraJuFufu.isPackFaceFallback(it)
        }
        fallback.isNotEmpty() shouldBe true
        for (model in listOf(null, AuroraSkyModel(Material.PAPER, 175))) {
            val settings = skySettings(shape = shape, points = AuroraSkyMiniatures.partCount(shape)).copy(
                nativeBudgetMicros = Int.MAX_VALUE,
                showcaseIllustrations = model?.let { mapOf(shape to it) }.orEmpty(),
            )
            withEngine(settings, highSky = true) { fixture ->
                fixture.admin(true)
                var visible: List<AuroraLanternDisplays.Part>? = null
                every { fixture.lanterns.updateStory(any(), any(), any(), any(), any(), any(), any(), any()) } answers {
                    val parts = arg<List<AuroraLanternDisplays.Part>>(4)
                    if (parts[face].transform.scale.lengthSquared() > 0f) visible = parts
                    true
                }
                fixture.engine.startShowcase(fixture.player, shape) shouldBe true
                fixture.advance(100)

                val parts = checkNotNull(visible)
                parts.mapNotNull { it.customModelData } shouldBe listOfNotNull(model?.customModelData)
                parts[face].customModelData shouldBe model?.customModelData
                parts[face].material shouldBe (model?.material ?: AuroraSkyMiniatures.part(shape, face, 0.5).material)
                fallback.any { parts[it].transform.scale.lengthSquared() > 0f } shouldBe (model == null)
                parts.indices.any { it !in fallback && it != face && parts[it].transform.scale.lengthSquared() > 0f } shouldBe true
            }
        }
    }

    for (shape in skyProcessions + listOf(AuroraShape.YOG_SOTHOTH, AuroraShape.BLINKING_EYE)) {
        "the bundled $shape showcase renders one large model within 100 ticks" {
            val bundled = AuroraConfig.parse(YamlConfiguration().apply {
                loadFromString(checkNotNull(javaClass.classLoader.getResourceAsStream("config.yml")).bufferedReader().use { it.readText() })
            })
            withEngine(bundled.copy(nativeBudgetMicros = 10000), highSky = true) { fixture ->
                fixture.loadChunks(5)
                fixture.admin(true)
                val visibleScenes = mutableSetOf<Any>()
                every { fixture.lanterns.updateStory(any(), any(), any(), any(), any(), any(), any(), any()) } answers {
                    val parts = arg<List<AuroraLanternDisplays.Part>>(4)
                    val visible = (arg<Int>(5) until arg<Int>(6)).any { parts[it].transform.scale.lengthSquared() > 0f }
                    if (visible) visibleScenes += arg<Any>(0)
                    visible
                }
                fixture.engine.startShowcase(fixture.player, shape) shouldBe true
                fixture.advance(100)
                visibleScenes.size shouldBe 1
            }
        }
    }

    "watching eyes keep eighteen shared anchors and face each client" {
        val shape = AuroraShape.WATCHING_EYES
        val settings = skySettings(shape = AuroraShape.FEATHER_GLIDER, points = 4)
            .copy(nativeBudgetMicros = Int.MAX_VALUE)
        withEngine(settings, highSky = true) { fixture ->
            fixture.loadChunks(5)
            fixture.admin(true)
            val player = fixture.player
            val world = player.world as EngineWorld
            world.flatHeightMapY = world.getHighestBlockYAt(player.location.blockX, player.location.blockZ, HeightMap.WORLD_SURFACE)
            val packets = mockk<PaperPacketDisplays>(relaxed = true)
            val handles = mutableListOf<PacketItemDisplay>()
            val anchors = mutableSetOf<Location>()
            every { packets.spawnItem(any(), any()) } answers {
                anchors += arg<Location>(0).clone()
                mockk<PacketItemDisplay>(relaxed = true).also { handles += it }
            }
            val displays = AuroraLanternDisplays(packets)
            var audience: Set<UUID>? = null
            every { fixture.lanterns.setShowcaseAudience(any(), any()) } answers {
                val owner = arg<UUID>(0)
                val members = arg<Set<UUID>?>(1)
                if (owner == player.uniqueId) audience = members
                displays.setShowcaseAudience(owner, members)
            }
            every { fixture.lanterns.removeViewer(any()) } answers { displays.removeViewer(arg(0)) }
            every { fixture.lanterns.updateStory(any(), any(), any(), any(), any(), any(), any(), any()) } answers {
                displays.updateStory(arg(0), arg(1), arg(2), arg(3), arg(4), arg(5), arg(6), arg(7))
            }

            fixture.engine.startShowcase(player, shape) shouldBe true
            fixture.advance(360)
            anchors.size shouldBe 18
            (handles.size in 18..(18 * 22)) shouldBe true
            val initialHandles = handles.toList()
            val observer = fixture.joinAdditional("EyeObserver", player.location.clone().add(14.0, 0.0, -6.0))
            fixture.advance(25)
            handles shouldBe initialHandles
            audience shouldBe setOf(player.uniqueId, observer.uniqueId)
            handles.forEach { handle ->
                verify(exactly = 1) { handle.billboard = Display.Billboard.CENTER }
                verify(exactly = 1) { handle.audienceGroup = any() }
                verify(exactly = 0) { handle.showTo(player) }
                verify(exactly = 0) { handle.showTo(observer) }
                verify(exactly = 0) { handle.teleport(any()) }
            }

            fixture.engine.stopShowcase(player.uniqueId)
            handles.forEach { handle -> verify(exactly = 1) { handle.remove() } }
        }
    }

    "the sky-wide tentacles reach overhead from seven stable shared sectors" {
        val bundled = AuroraConfig.parse(YamlConfiguration().apply {
            loadFromString(checkNotNull(javaClass.classLoader.getResourceAsStream("config.yml")).bufferedReader().use { it.readText() })
        })
        val shape = AuroraShape.ENDLESS_TENTACLES
        withEngine(bundled.copy(nativeBudgetMicros = 10000), highSky = true) { fixture ->
            fixture.loadChunks(6)
            fixture.admin(true)
            val owner = fixture.player
            val eye = owner.eyeLocation
            val world = owner.world as EngineWorld
            // The flat test world can answer a heightmap query without MockBukkit walking every block.
            world.flatHeightMapY = world.getHighestBlockYAt(eye.blockX, eye.blockZ, HeightMap.WORLD_SURFACE)
            val poses = mutableMapOf<Any, Location>()
            var groupsSent = 0
            var overhead = false
            every { fixture.lanterns.updateStory(any(), any(), any(), any(), any(), any(), any(), any()) } answers {
                val key = arg<Any>(0)
                val anchor = arg<Location>(3)
                val parts = arg<List<AuroraLanternDisplays.Part>>(4)
                poses.putIfAbsent(key, anchor)?.let { it shouldBe anchor }
                arg<AuroraProfile>(2).shape shouldBe shape
                arg<Int>(5) shouldBe 0
                arg<Int>(6) shouldBe AuroraSkyMiniatures.partCount(shape)
                (parts.size <= 40) shouldBe true
                groupsSent++
                val visible = parts.filter { it.transform.scale.lengthSquared() > 0f }
                overhead = overhead || visible.any { part ->
                    val offset = part.transform.translation
                    kotlin.math.hypot(anchor.x + offset.x - eye.x, anchor.z + offset.z - eye.z) < 15.0 &&
                        anchor.y + offset.y - eye.y > 20.0
                }
                visible.isNotEmpty()
            }
            fun tick(count: Int) = repeat(count) {
                groupsSent = 0
                fixture.advance(1)
                (groupsSent <= AuroraShowcase.STORY_COPIES_PER_VISIT) shouldBe true
            }

            fixture.engine.startShowcase(owner, shape) shouldBe true
            tick(200)
            poses.size shouldBe 7
            overhead shouldBe true
            val angles = poses.values.map { anchor ->
                val east = anchor.x - eye.x
                val south = anchor.z - eye.z
                (kotlin.math.hypot(east, south) in 41.9..54.1) shouldBe true
                kotlin.math.atan2(east, south)
            }.sorted()
            (angles + (angles.first() + 2.0 * Math.PI)).zipWithNext().forEach { (a, b) ->
                (b - a < Math.PI / 3) shouldBe true
            }

            val originalScenes = poses.keys.toSet()
            val lateViewer = fixture.joinAdditional("TentacleWatcher", owner.location.clone().add(15.0, 0.0, 8.0))
            owner.teleport(owner.location.clone().add(8.0, 0.0, 3.0).apply { yaw += 105f }) shouldBe true
            tick(48)
            poses.keys shouldBe originalScenes
            fixture.showcaseAudiences[owner.uniqueId] shouldBe setOf(owner.uniqueId, lateViewer.uniqueId)
            fixture.engine.stopShowcase(owner.uniqueId)
            tick(8)
            groupsSent shouldBe 0
        }
    }

    "the Death Star showcase stays at its launch height and keeps its firing orientation" {
        val bundled = AuroraConfig.parse(YamlConfiguration().apply {
            loadFromString(checkNotNull(javaClass.classLoader.getResourceAsStream("config.yml")).bufferedReader().use { it.readText() })
        })
        val shape = AuroraShape.DEATH_STAR
        withEngine(bundled.copy(nativeBudgetMicros = 10000), highSky = true) { fixture ->
            fixture.loadChunks(6)
            fixture.admin(true)
            val player = fixture.player
            val launch = player.location.apply { y = player.world.getHighestBlockYAt(blockX, blockZ) + 1.0 }
            player.teleport(launch) shouldBe true
            val anchor = player.eyeLocation.add(0.0, 14.9, 32.5)
            val launchFacing = Vector3f(0f, -14.9f, -32.5f).normalize()
            val scenes = mutableSetOf<Any>()
            var tick = 0
            var moved = false
            var firedAfterMove = false
            every { fixture.lanterns.updateStory(any(), any(), any(), any(), any(), any(), any(), any()) } answers {
                val key = arg<Any>(0)
                val actualAnchor = arg<Location>(3)
                val parts = arg<List<AuroraLanternDisplays.Part>>(4)
                arg<Int>(5) shouldBe 0
                arg<Int>(6) shouldBe parts.size
                (parts.first().transform.scale.lengthSquared() > 0f) shouldBe true
                val beam = parts.indexOfFirst { it.material == Material.LIME_STAINED_GLASS }
                val firing = beam >= 0 && parts[beam].transform.scale.x > 0f
                val started = fixture.sceneStart(key)
                val progress = ((tick - started) % shape.storyDurationTicks).toDouble() / (shape.storyDurationTicks - 1)
                check(actualAnchor.distanceSquared(anchor) < 1e-8) { "Death Star anchor $actualAnchor, expected $anchor" }
                for (index in if (firing) listOf(0, beam) else listOf(0)) {
                    // Remove the authored local motion to recover the world orientation of each part.
                    val local = AuroraSkyMiniatures.part(shape, index, progress)
                    val facing = Quaternionf(parts[index].transform.leftRotation).mul(Quaternionf(local.rotation).conjugate())
                    val forward = facing.transform(Vector3f(0f, 0f, 1f))
                    check(forward.distance(launchFacing) < 1e-4f) { "Death Star part $index changed its facing at tick $tick" }
                }
                scenes += key
                firedAfterMove = firedAfterMove || moved && firing
                true
            }
            fixture.engine.startShowcase(player, shape) shouldBe true

            fun advance(ticks: Int) = repeat(ticks) {
                tick++
                fixture.advance(1)
            }

            advance(200)
            scenes.size shouldBe 1
            player.teleport(launch.clone().add(20.0, 3.0, 0.0).apply { yaw = 90f }) shouldBe true
            moved = true
            advance(shape.storyDurationTicks)
            firedAfterMove shouldBe true
            scenes.size shouldBe 1
        }
    }

    "the shared fox showcase keeps its scenes and current poses as viewers enter, move and leave" {
        val shape = AuroraShape.CLOUD_FOX
        val count = AuroraSkyMiniatures.partCount(shape)
        val base = skySettings(points = count, shape = shape)
        val profile = base.profiles.single().copy(sceneDurationTicks = shape.storyDurationTicks, updateTicks = 3)
        withEngine(base.copy(profiles = listOf(profile), viewersPerTick = 2, nativeBudgetMicros = Int.MAX_VALUE), highSky = true) { fixture ->
            val player = fixture.player
            fixture.admin(true)
            val origin = player.location
            val eye = player.eyeLocation
            val panel = AuroraShowcase(player.world.uid, AuroraOffset(eye.x, eye.y, eye.z), eye.yaw,
                List(AuroraShowcase.COPY_COUNT) { profile }, AuroraShowcase.SELECTED_DURATION_TICKS)
            val slots = (0 until AuroraShowcase.COPY_COUNT).map(panel::pose)
            val low = slots[1].anchor
            Location(player.world, low.x, low.y + 3, low.z).block.type = Material.STONE
            val updates = mutableMapOf<Any, MutableList<Int>>()
            var tick = 0
            var sent = 0
            every { fixture.lanterns.updateStory(any(), any(), any(), any(), any(), any(), any(), any()) } answers {
                val key = arg<Any>(0)
                arg<Player>(1).uniqueId shouldBe player.uniqueId
                val anchor = arg<Location>(3)
                val parts = arg<List<AuroraLanternDisplays.Part>>(4)
                parts.size shouldBe count
                arg<Int>(5) shouldBe 0
                arg<Int>(6) shouldBe count
                arg<Int>(7) shouldBe 5
                sent += count
                updates.getOrPut(key) { mutableListOf() } += tick
                val slot = slots.single { abs(it.anchor.x - anchor.x) < 1e-8 && abs(it.anchor.z - anchor.z) < 1e-8 }
                (anchor.y > slot.anchor.y) shouldBe true
                val started = fixture.sceneStart(key)
                val t = ((tick - started) % profile.sceneDurationTicks).toDouble() / (profile.sceneDurationTicks - 1)
                val eyeNow = player.eyeLocation
                val normal = Vector3f((eyeNow.x - anchor.x).toFloat(), (eyeNow.y - anchor.y).toFloat(),
                    (eyeNow.z - anchor.z).toFloat()).normalize()
                val right = Vector3f(0f, 1f, 0f).cross(normal).normalize()
                val up = Vector3f(normal).cross(right)
                for (index in parts.indices step 5) {
                    val local = AuroraSkyMiniatures.part(shape, index, t)
                    val center = local.center
                    val expected = Vector3f(right).mul(center.x.toFloat()).fma(center.y.toFloat(), up)
                        .fma(center.z.toFloat(), normal).mul(slot.size.toFloat())
                    val actual = parts[index]
                    actual.material shouldBe local.material
                    // The renderer uses float quaternions, the oracle uses an independent orthonormal basis.
                    val distance = actual.transform.translation.distance(expected)
                    check(distance < 1e-4f) { "Pose differs by $distance blocks at tick $tick, part $index, progress $t" }
                    val plane = Quaternionf(actual.transform.leftRotation).mul(Quaternionf(local.rotation).conjugate())
                    (plane.transform(Vector3f(0f, 0f, 1f)).distance(normal) < 1e-4f) shouldBe true
                }
                parts.any { it.transform.scale.lengthSquared() > 0f }
            }
            fixture.engine.startShowcase(player, shape) shouldBe true
            fun advance(ticks: Int) {
                repeat(ticks) {
                    tick++
                    sent = 0
                    fixture.advance(1)
                    (sent <= count * AuroraShowcase.STORY_COPIES_PER_VISIT) shouldBe true
                }
            }
            advance(120)
            val originalScenes = updates.keys.toSet()
            originalScenes.size shouldBe AuroraShowcase.COPY_COUNT
            val watcher = fixture.joinAdditional("LateFoxObserver", origin.clone().add(9.0, 0.0, 0.0))
            advance(10)
            fixture.showcaseAudiences[player.uniqueId] shouldBe setOf(player.uniqueId, watcher.uniqueId)

            watcher.teleport(origin.clone().add(10.0, 2.0, 4.0).apply { yaw = 150f }) shouldBe true
            player.teleport(origin.clone().add(6.0, 3.0, 0.0)) shouldBe true
            advance(40)
            fixture.showcaseAudiences[player.uniqueId] shouldBe setOf(player.uniqueId, watcher.uniqueId)
            watcher.teleport(origin.clone().add(65.0, 0.0, 0.0)) shouldBe true
            advance(10)
            fixture.showcaseAudiences[player.uniqueId] shouldBe setOf(player.uniqueId)
            watcher.teleport(origin.clone().add(9.0, 0.0, 0.0)) shouldBe true
            player.teleport(origin.clone().add(65.0, 0.0, 0.0)) shouldBe true
            advance(60)
            fixture.showcaseAudiences[player.uniqueId] shouldBe setOf(watcher.uniqueId)
            updates.keys shouldBe originalScenes
            updates.values.all { phases -> phases.size > 20 && phases.zipWithNext().all { (a, b) -> b - a == 5 } } shouldBe true
            fixture.engine.stopShowcase(player.uniqueId)
            sent = 0
            fixture.advance(20)
            sent shouldBe 0
        }
    }

    "a story moves by metadata on one fixed private anchor, reusing even temporarily hidden parts" {
        withEngine { fixture ->
            val profile = skySettings(shape = AuroraShape.CLOUD_FOX).profiles.single()
            val anchor = fixture.player.location
            val packets = mockk<PaperPacketDisplays>()
            val handle = mockk<PacketItemDisplay>(relaxed = true)
            every { packets.spawnItem(anchor, any()) } returns handle
            val displays = AuroraLanternDisplays(packets)
            fun pose(x: Float, scale: Float) = AuroraLanternDisplays.Part(Material.BONE_BLOCK, Transformation(
                Vector3f(x, 2f, 0f), Quaternionf(), Vector3f(scale), Quaternionf()))
            val first = pose(-1f, 0.6f)
            val moved = pose(2f, 0.6f)
            val key = AuroraSkyView(PaperVisualAudience(8.0, 16.0, 16.0), anchor, 4.0)
            fun send(part: AuroraLanternDisplays.Part) =
                displays.updateStory(key, fixture.player, profile, anchor, listOf(part), 0, 1, 5)
            send(first) shouldBe true
            displays.updateStory(key, fixture.player, profile, anchor, listOf(moved), 0, 1, 5, delay = 3) shouldBe true
            verify { handle.interpolationDelay = 3 }
            verify { handle.transformation = moved.transform }
            send(pose(2f, 0f)) shouldBe false
            send(first) shouldBe true
            verify(exactly = 1) { packets.spawnItem(any(), any()) }
            verify(exactly = 1) { handle.showTo(fixture.player) }
            verify(exactly = 0) { handle.teleport(any()) }
            displays.removeViewer(fixture.player.uniqueId)
            verify(exactly = 1) { handle.remove() }
        }
    }

    "only Spawn winter stories lower their packet origin and keep the same world pose across slices" {
        withEngine { fixture ->
            val world = fixture.player.world as EngineWorld
            for ((name, shape, culled) in listOf(
                Triple("ambient", AuroraShape.SANTA_SLEIGH, false),
                Triple("rc_origin_spawn", AuroraShape.CLOUD_FOX, false),
                Triple("rc_origin_spawn", AuroraShape.CHRISTMAS_TREE, true),
                Triple("rc_origin_spawn", AuroraShape.SANTA_SLEIGH, true),
            )) {
                world.name = name
                val anchor = Location(world, 17.25, 115.125, -13.5)
                val centerY = if (shape == AuroraShape.CHRISTMAS_TREE) 1.0 else -1.0
                val key = AuroraSkyView(PaperVisualAudience(48.0, 112.0, 112.0), anchor.clone().add(0.0, centerY, 0.0), 16.0)
                val profile = skySettings(shape = shape).profiles.single()
                val packets = mockk<PaperPacketDisplays>()
                val origins = mutableListOf<Location>()
                val handles = List(2) { mockk<PacketItemDisplay>(relaxed = true) }
                every { packets.spawnItem(capture(origins), any()) } returnsMany handles
                val displays = AuroraLanternDisplays(packets)
                val offsets = listOf(-14.5f, 14.5f).map { it + centerY.toFloat() }
                val parts = offsets.map { y ->
                    AuroraLanternDisplays.Part(Material.SNOW_BLOCK, Transformation(Vector3f(1f, y, -2f),
                        Quaternionf().rotateX(0.3f), Vector3f(1.5f), Quaternionf()))
                }
                displays.updateStory(key, fixture.player, profile, anchor, parts, 0, 1, 4)
                displays.updateStory(key, fixture.player, profile, anchor, parts, 1, 2, 4)
                displays.updateStory(key, fixture.player, profile, anchor, parts.reversed(), 0, 2, 4)
                val shift = if (culled) (16.5 - centerY).toFloat() else 0f
                val size = if (culled) 33f else 0f
                anchor.y shouldBe 115.125
                origins shouldBe List(2) { anchor.clone().subtract(0.0, shift.toDouble(), 0.0) }
                handles.forEachIndexed { index, handle ->
                    parts[index].transform.translation.y shouldBe offsets[index]
                    verify(exactly = 1) { handle.displayWidth = size }
                    verify(exactly = 1) { handle.displayHeight = size }
                    verify(exactly = 1) { handle.viewRange = 2f }
                    verify(exactly = 0) { handle.teleport(any()) }
                    val poses = mutableListOf<Transformation>()
                    verify(exactly = 2) { handle.transformation = capture(poses) }
                    poses shouldBe listOf(index, 1 - index).map { i ->
                        val pose = parts[i].transform
                        Transformation(Vector3f(pose.translation).add(0f, shift, 0f), pose.leftRotation, pose.scale, pose.rightRotation)
                    }
                }
            }
        }
    }

    for ((shape, start, end) in listOf(
        Triple(AuroraShape.NIGHT_EXPRESS, 56, 68),
        Triple(AuroraShape.FLYING_UMBRELLAS, 19, 43),
        Triple(AuroraShape.LAMPLIGHTER, 364, 371),
        Triple(AuroraShape.FESTIVAL_DRAGON, 30, 89),
    )) {
        "a late $shape frame skips a hidden return without snapping the rest of the scene" {
            withEngine { fixture ->
                val profile = skySettings(shape = shape).profiles.single()
                val anchor = fixture.player.location
                val key = AuroraSkyView(PaperVisualAudience(8.0, 16.0, 16.0), anchor, 4.0)
                val packets = mockk<PaperPacketDisplays>()
                val displays = AuroraLanternDisplays(packets)
                val handles = List(2) { mockk<PacketItemDisplay>(relaxed = true) }
                every { packets.spawnItem(anchor, any()) } returnsMany handles
                fun pose(tick: Int) = List(AuroraSkyMiniatures.partCount(shape)) { slot ->
                    val part = AuroraSkyMiniatures.part(shape, slot, tick.toDouble() / (shape.storyDurationTicks - 1))
                    val c = part.center
                    val translation = Vector3f(c.x.toFloat(), c.y.toFloat(), c.z.toFloat()).mul(8f)
                    AuroraLanternDisplays.Part(part.material, Transformation(translation, part.rotation, part.scale, Quaternionf()),
                        cyclePhase = part.cyclePhase)
                }
                val before = pose(start)
                val after = pose(end)
                val returning = when (shape) {
                    AuroraShape.FLYING_UMBRELLAS -> 88
                    AuroraShape.LAMPLIGHTER -> 15
                    AuroraShape.FESTIVAL_DRAGON -> 126
                    else -> before.indices.first { i ->
                        before[i].transform.scale.x > 0f && after[i].transform.scale.x > 0f &&
                            before[i].transform.translation.distance(after[i].transform.translation) > 16f
                    }
                }
                (before[returning].transform.scale.x > 0f && after[returning].transform.scale.x > 0f) shouldBe true
                val pair = listOf(0, returning)
                fun send(frame: List<AuroraLanternDisplays.Part>, ticks: Int) =
                    displays.updateStory(key, fixture.player, profile, anchor, pair.map(frame::get), 0, 2, ticks)
                send(before, 3) shouldBe true
                handles.forEachIndexed { index, handle -> every { handle.transformation } returns before[pair[index]].transform }
                send(after, end - start) shouldBe true
                verify { handles[0].interpolationDuration = end - start }
                verify { handles[1].interpolationDuration = 0 }
            }
        }
    }

    "a rain shower keeps fourteen world-fixed groups, lifts a blocked sector locally and preserves world vertical" {
        val shape = AuroraShape.FROG_RAIN
        val count = AuroraSkyMiniatures.partCount(shape)
        val base = skySettings(points = count, shape = shape)
        val profile = base.profiles.single().copy(sceneDurationTicks = shape.storyDurationTicks, updateTicks = 3)
        withEngine(base.copy(profiles = listOf(profile), nativeBudgetMicros = Int.MAX_VALUE), highSky = true) { fixture ->
            val player = fixture.player
            fixture.admin(true)
            val eye = player.eyeLocation
            val countSlots = AuroraShowcase.copyCount(shape)
            val ring = AuroraShowcase(player.world.uid, AuroraOffset(eye.x, eye.y, eye.z), eye.yaw,
                List(countSlots) { profile }, AuroraShowcase.SELECTED_DURATION_TICKS)
            val slots = (0 until countSlots).map(ring::pose)
            val block = slots[0].anchor
            Location(player.world, block.x, block.y + 3.0, block.z).block.type = Material.STONE
            val frogs = mutableMapOf<Int, Int>()
            val lifts = mutableMapOf<Int, Double>()
            val identities = mutableSetOf<Any>()
            var tick = 0
            var sent = 0
            every { fixture.lanterns.updateStory(any(), any(), any(), any(), any(), any(), any(), any()) } answers {
                val key = arg<Any>(0)
                val anchor = arg<Location>(3)
                val parts = arg<List<AuroraLanternDisplays.Part>>(4)
                arg<Int>(5) shouldBe 0
                arg<Int>(6) shouldBe 33
                arg<Int>(7) shouldBe 7
                val i = slots.indexOfFirst { abs(it.anchor.x - anchor.x) < 1e-8 && abs(it.anchor.z - anchor.z) < 1e-8 }
                val slot = slots[i]
                val started = fixture.sceneStart(key)
                val t = ((tick - started) % profile.sceneDurationTicks).toDouble() / (profile.sceneDurationTicks - 1)
                for (body in listOf(0, 11, 22)) {
                    val local = AuroraSkyMiniatures.part(shape, body, t)
                    val transform = parts[body].transform
                    (abs(transform.translation.y - local.center.y * slot.size) < 1e-5) shouldBe true
                    val rotation = Quaternionf(transform.leftRotation).mul(Quaternionf(local.rotation).conjugate())
                    (rotation.transform(Vector3f(0f, 1f, 0f)).distance(Vector3f(0f, 1f, 0f)) < 1e-4f) shouldBe true
                }
                identities += key
                lifts[i] = anchor.y - slot.anchor.y
                frogs[i] = listOf(0, 11, 22).count { parts[it].transform.scale.lengthSquared() > 0f }
                sent += count
                true
            }
            fixture.engine.startShowcase(player, shape) shouldBe true
            repeat(300) {
                tick++
                if (tick == 160) player.teleport(player.location.clone().add(3.0, 1.0, 2.0)) shouldBe true
                sent = 0
                fixture.advance(1)
                (sent <= 66) shouldBe true
                if (tick > 140) {
                    frogs.size shouldBe 14
                    (frogs.values.sum() >= 30) shouldBe true
                }
            }
            identities.size shouldBe 14
            (lifts.getValue(0) > 3.0 && lifts.values.count { it == 0.0 } >= 7) shouldBe true
            fixture.engine.stopShowcase(player.uniqueId)
            sent = 0
            fixture.advance(20)
            sent shouldBe 0
        }
    }

    "field and private-preview pentagrams face the viewer's current eye while respecting the ordinary budget" {
        val shape = AuroraShape.INFERNAL_PENTAGRAM
        val count = AuroraSkyMiniatures.partCount(shape)
        val base = skySettings(points = count, shape = shape, packets = 36)
        val profile = base.profiles.single().copy(sceneDurationTicks = shape.storyDurationTicks)
        for (privatePreview in listOf(false, true)) {
            withEngine(base.copy(profiles = listOf(profile), nativeBudgetMicros = Int.MAX_VALUE), highSky = true) { fixture ->
                if (privatePreview) fixture.preview = fixture.settings.profiles else fixture.event = fixture.settings.profiles
                var tick = 0
                var sent = 0
                var afterMove = 0
                every { fixture.lanterns.updateStory(any(), any(), any(), any(), any(), any(), any(), any()) } answers {
                    val key = arg<Any>(0)
                    val first = arg<Int>(5)
                    sent += arg<Int>(6) - first
                    if (first == 0) {
                        val anchor = arg<Location>(3)
                        val started = fixture.sceneStart(key)
                        val t = (tick - started).toDouble() / (profile.sceneDurationTicks - 1)
                        val part = arg<List<AuroraLanternDisplays.Part>>(4).first()
                        val local = AuroraSkyMiniatures.part(shape, 0, t)
                        val plane = Quaternionf(part.transform.leftRotation).mul(Quaternionf(local.rotation).conjugate())
                        val eye = fixture.player.eyeLocation
                        val direction = Vector3f((eye.x - anchor.x).toFloat(), (eye.y - anchor.y).toFloat(),
                            (eye.z - anchor.z).toFloat()).normalize()
                        (plane.transform(Vector3f(0f, 0f, 1f)).distance(direction) < 1e-4f) shouldBe true
                        if (tick >= 90) afterMove++
                    }
                    true
                }
                repeat(150) {
                    tick++
                    if (tick == 90) fixture.player.teleport(fixture.player.location.clone().add(5.0, 4.0, 2.0)) shouldBe true
                    sent = 0
                    fixture.advance(1)
                    (sent <= 36) shouldBe true
                }
                (afterMove >= 2) shouldBe true
            }
        }
    }

    "a custom story field with one request per visit finishes one sampled pose before starting the next" {
        val shape = AuroraShape.CLOUD_FOX
        val count = AuroraSkyMiniatures.partCount(shape)
        val settings = skySettings(points = count, shape = shape, packets = 1).copy(nativeBudgetMicros = Int.MAX_VALUE)
        withEngine(settings, highSky = true) { fixture ->
            var pose: List<AuroraLanternDisplays.Part>? = null
            var next = 0
            var complete = 0
            var sent = 0
            every { fixture.lanterns.updateStory(any(), any(), any(), any(), any(), any(), any(), any()) } answers {
                val parts = arg<List<AuroraLanternDisplays.Part>>(4)
                arg<Int>(5) shouldBe next
                arg<Int>(6) shouldBe next + 1
                if (next == 0) {
                    (parts !== pose) shouldBe true
                    pose = parts
                } else (parts === pose) shouldBe true
                sent++
                next = (next + 1) % count
                if (next == 0) complete++
                true
            }
            fixture.permission(true)
            repeat(140) {
                sent = 0
                fixture.advance(1)
                (sent <= 1) shouldBe true
            }
            (complete >= 2) shouldBe true
        }
    }

    "the default showcase cycles through five fixed slots for both viewers under a one-point cap" {
        withEngine(showcaseSettings()) { fixture ->
            val observer = fixture.joinAdditional("OtherViewer")
            val audience = setOf(fixture.player.uniqueId, observer.uniqueId)
            fixture.admin(false)
            fixture.engine.startShowcase(fixture.player) shouldBe false
            fixture.admin(true)
            fixture.engine.setPersonallyEnabled(fixture.player, false)
            val previous = emptyList<AuroraProfile>()
            fixture.preview = previous
            fixture.engine.beginPreviewDrain(fixture.player.uniqueId, previous) shouldBe 0L
            fixture.engine.startShowcase(fixture.player) shouldBe true
            fixture.preview = null

            fun cycle(ticks: Int) {
                val before = fixture.emissions.size
                repeat(ticks) {
                    val sent = fixture.emissions.size
                    fixture.advance(1)
                    fixture.emissions.drop(sent).groupingBy { it.viewer }.eachCount().values.all { it == 1 } shouldBe true
                }
                val counts = fixture.emissions.drop(before).groupBy { it.viewer }.mapValues { (_, seen) -> seen.map { it.count }.toSet() }
                counts shouldBe audience.associateWith { (1..5).toSet() }
            }
            cycle(300)
            val slots = fixture.sceneRows(0)
            slots.size shouldBe 5
            slots.map { row -> row.split(',').subList(7, 10) }.toSet().size shouldBe 5
            val eyeY = fixture.player.eyeLocation.y
            fixture.locations.all { it.y > eyeY } shouldBe true
            fixture.player.teleport(fixture.player.location.apply { yaw = -90f }) shouldBe true
            cycle(80)
            fixture.sceneRows(0) shouldBe slots
            fixture.emissions.all { it.force } shouldBe true

            fixture.advance(AuroraShowcase.DURATION_TICKS.toInt() - 381)
            fixture.sceneRows(0) shouldBe slots
            val beforeExpiry = fixture.emissions.size
            fixture.advance(61)
            fixture.sceneRows(0) shouldBe emptyList()
            fixture.emissions.size shouldBe beforeExpiry
        }
    }

    "nearby showcases coexist with a private preview and the other owner's quit" {
        val base = skySettings(points = 12, shape = AuroraShape.LINE, packets = 8)
        val line = base.profiles.single().copy(id = "line", count = 2, skyRefreshTicks = 4)
        val point = line.copy(id = "point", shape = AuroraShape.POINT, points = 1, count = 1)
        val settings = base.copy(profiles = listOf(point, line), viewersPerTick = 3, nativeBudgetMicros = Int.MAX_VALUE)
        withEngine(settings, highSky = true) { fixture ->
            val guest = fixture.player
            val first = fixture.joinAdditional("PointShowcaseOwner", admin = true)
            val second = fixture.joinAdditional("LineShowcaseOwner", guest.location.add(3.0, 0.0, 0.0), admin = true)
            fixture.preview = listOf(engineSettings().profiles.single().copy(count = 3))
            fixture.engine.startShowcase(first, AuroraShape.POINT) shouldBe true
            fixture.engine.startShowcase(second, AuroraShape.LINE) shouldBe true
            fixture.advance(160)

            fun countsSince(index: Int) = fixture.emissions.drop(index).groupBy { it.viewer }
                .mapValues { (_, seen) -> seen.map { it.count }.toSet() }

            countsSince(0) shouldBe mapOf(guest.uniqueId to setOf(1, 2, 3), first.uniqueId to setOf(1, 2), second.uniqueId to setOf(1, 2))
            val beforeQuit = fixture.emissions.size
            fixture.engine.quit(first.uniqueId)
            fixture.advance(50)
            countsSince(beforeQuit) shouldBe mapOf(guest.uniqueId to setOf(2, 3), second.uniqueId to setOf(2))
        }
    }

    "showcase waits for loaded swept columns and ends when the panel cannot fit over a roof" {
        withEngine(showcaseSettings(), highSky = true) { fixture ->
            val world = fixture.player.world
            fixture.admin(true)
            world.unloadChunk(0, 2) shouldBe true
            fixture.engine.startShowcase(fixture.player) shouldBe true
            fixture.advance(80)
            world.isChunkLoaded(0, 2) shouldBe false
            fixture.emissions shouldBe emptyList()

            world.loadChunk(0, 2)
            for (x in -4..4) for (z in 29..35) world.getBlockAt(x, 106, z).type = Material.STONE
            fixture.advance(160)
            fixture.emissions.map { it.count }.toSet() shouldBe (1..5).toSet()
            val aboveRoof = fixture.locations.filter { it.blockX in -4..4 && it.blockZ in 29..35 }
            aboveRoof.isNotEmpty() shouldBe true
            aboveRoof.all { it.y > 107.0 } shouldBe true
            val heights = fixture.sceneRows(0).map { it.split(',')[8].toDouble() }.distinct()
            heights.size shouldBe 2
            heights.max() - heights.min() shouldBe 8.0

            val beforeStop = fixture.emissions.size
            fixture.engine.startShowcase(fixture.player) shouldBe true
            fixture.capture()
            fixture.engine.stopShowcase(fixture.player.uniqueId)
            fixture.completePlanning()
            fixture.advance(80)
            fixture.emissions.size shouldBe beforeStop
            fixture.sceneRows(0) shouldBe emptyList()

            for (x in -4..4) for (z in 29..35) world.getBlockAt(x, world.maxHeight - 1, z).type = Material.STONE
            fixture.engine.startShowcase(fixture.player) shouldBe true
            fixture.advance(160)
            fixture.blockedShowcases shouldBe listOf(fixture.player.uniqueId)
            fixture.emissions.size shouldBe beforeStop
            fixture.sceneRows(0) shouldBe emptyList()
        }
    }

    "a full sixty-second preview drains the visible lantern group through its tiny final pose without admitting another" {
        val base = skySettings(points = 3, shape = AuroraShape.SKY_LANTERNS, packets = 3)
        val settings = base.copy(profiles = base.profiles.map {
            it.copy(skyModel = AuroraSkyModel(), sceneDurationTicks = 600, spawnDelayTicks = 80, updateTicks = 4)
        })
        withEngine(settings) { fixture ->
            fixture.preview = settings.profiles
            fixture.advance(1200)
            val visible = fixture.activeModels.keys.toSet()
            visible.isNotEmpty() shouldBe true
            // The fixed field seed puts this group into scale-out before tick 1200 (about 0.67 scale).
            // It must have reached full size and still be plainly visible when admissions stop.
            visible.forEach { key ->
                fixture.modelUpdates.any { it.key === key && it.scales == listOf(1f, 1f, 1f) } shouldBe true
            }
            fixture.activeModels.values.all { it.scales.size == 3 && it.scales.all { scale -> scale > 0.5f } } shouldBe true
            val boundary = fixture.modelUpdates.size
            val remaining = fixture.engine.beginPreviewDrain(fixture.player.uniqueId, settings.profiles)
            (remaining in 1L..600L) shouldBe true
            fixture.activeModels.keys shouldBe visible
            fixture.advance(remaining.toInt())
            val tail = fixture.modelUpdates.drop(boundary)
            tail.isNotEmpty() shouldBe true
            tail.all { it.key in visible && it.centers.size == 3 } shouldBe true
            visible.forEach { key ->
                val last = tail.last { it.key === key }
                last.scales.all { it < 0.01f } shouldBe true
            }
            fixture.activeModels shouldBe emptyMap()
            fixture.retiredModels.filter { it.key in visible }.all { it.scales.all { scale -> scale < 0.01f } } shouldBe true
            val finished = fixture.modelUpdates.size
            // Even if the callback is delayed, the frozen admission set cannot restart the preview.
            fixture.advance(700)
            fixture.modelUpdates.size shouldBe finished
            fixture.preview = null
            fixture.engine.invalidate(fixture.player.uniqueId)
            fixture.advance(12)
            fixture.modelUpdates.size shouldBe finished
        }
    }

    "four six-lantern groups finish their existing flights after the sixty-second preview boundary" {
        val base = skySettings(points = 6, shape = AuroraShape.SKY_LANTERNS, packets = 36)
        val settings = base.copy(profiles = base.profiles.map {
            it.copy(skyModel = AuroraSkyModel(), sceneDurationTicks = 600, spawnDelayTicks = 80, updateTicks = 4)
        }, skyField = base.skyField.copy(maxScenes = 9, maxLanternScenes = 4))
        withEngine(settings) { fixture ->
            fixture.preview = settings.profiles
            fixture.advance(1200)
            val visible = fixture.activeModels.keys.toSet()
            visible.size shouldBe 4
            visible.forEach { key ->
                fixture.modelUpdates.any { it.key === key && it.scales == List(6) { 1f } } shouldBe true
            }
            val boundary = fixture.modelUpdates.size
            val remaining = fixture.engine.beginPreviewDrain(fixture.player.uniqueId, settings.profiles)
            (remaining in 1L..600L) shouldBe true
            fixture.activeModels.keys shouldBe visible
            fixture.advance(remaining.toInt())
            val tail = fixture.modelUpdates.drop(boundary)
            tail.isNotEmpty() shouldBe true
            tail.all { it.key in visible && it.centers.size == 6 } shouldBe true
            visible.forEach { key -> tail.last { it.key === key }.scales.all { it < 0.01f } shouldBe true }
            fixture.activeModels shouldBe emptyMap()
            val finished = fixture.modelUpdates.size
            fixture.advance(700)
            fixture.modelUpdates.size shouldBe finished
        }
    }

    "preview drain excludes queued plans and admitted zero-size lantern groups" {
        val base = skySettings(points = 3, shape = AuroraShape.SKY_LANTERNS, packets = 3)
        val settings = base.copy(profiles = base.profiles.map { it.copy(skyModel = AuroraSkyModel(), updateTicks = 4) })
        for (planned in listOf(false, true)) withEngine(settings) { fixture ->
            fixture.preview = settings.profiles
            fixture.capture()
            if (planned) { fixture.completePlanning(); fixture.engine.tick() }
            fixture.activeModels shouldBe emptyMap()
            fixture.engine.beginPreviewDrain(fixture.player.uniqueId, settings.profiles) shouldBe 0L
            fixture.advance(80)
            fixture.activeModels shouldBe emptyMap()
            fixture.modelUpdates.all { it.scales.all { scale -> scale == 0f } } shouldBe true
        }
    }

    "draining lanterns retire immediately on actor exits and never reappear after eligibility recovers" {
        val base = skySettings(points = 3, shape = AuroraShape.SKY_LANTERNS, packets = 3)
        val settings = base.copy(profiles = base.profiles.map { it.copy(skyModel = AuroraSkyModel(), updateTicks = 4) })
        for (exit in listOf("ping", "world", "quit", "toggle")) withEngine(settings) { fixture ->
            fixture.preview = settings.profiles
            fixture.advance(80)
            fixture.activeModels.isNotEmpty() shouldBe true
            (fixture.engine.beginPreviewDrain(fixture.player.uniqueId, settings.profiles) > 0L) shouldBe true
            val beforeExit = fixture.modelUpdates.size
            when (exit) {
                "ping" -> fixture.currentPing = 251
                "world" -> fixture.player.teleport(Location(fixture.paper.server.addSimpleWorld("other"), 0.5, 80.0, 0.5))
                "quit" -> fixture.engine.quit(fixture.player.uniqueId)
                else -> fixture.engine.setPersonallyEnabled(fixture.player, false)
            }
            fixture.advance(1)
            fixture.activeModels shouldBe emptyMap()
            fixture.currentPing = 50
            fixture.advance(300)
            fixture.modelUpdates.size shouldBe beforeExit
            fixture.activeModels shouldBe emptyMap()
        }
    }

    "a replacement preview cannot be drained by the old selection generation" {
        val base = skySettings(points = 3, shape = AuroraShape.SKY_LANTERNS, packets = 3)
        val settings = base.copy(profiles = base.profiles.map { it.copy(skyModel = AuroraSkyModel(), updateTicks = 4) })
        withEngine(settings) { fixture ->
            fixture.preview = settings.profiles
            fixture.advance(80)
            fixture.engine.beginPreviewDrain(fixture.player.uniqueId, settings.profiles)
            val replacement = settings.profiles.map { it.copy() }
            fixture.preview = replacement
            fixture.engine.invalidate(fixture.player.uniqueId)
            fixture.advance(80)
            val visible = fixture.activeModels.keys.toSet()
            visible.isNotEmpty() shouldBe true
            fixture.engine.beginPreviewDrain(fixture.player.uniqueId, settings.profiles) shouldBe 0L
            fixture.activeModels.keys shouldBe visible
            val before = fixture.modelUpdates.size
            fixture.advance(8)
            (fixture.modelUpdates.size > before) shouldBe true
        }
    }

    "ordinary lanterns recheck the destination biome before refreshing their models" {
        val base = skySettings(points = 3, shape = AuroraShape.SKY_LANTERNS, packets = 3)
        val settings = base.copy(profiles = base.profiles.map {
            it.copy(skyModel = AuroraSkyModel(), biomes = listOf("minecraft:plains"))
        })
        withEngine(settings) { fixture ->
            fixture.permission(true)
            fixture.player.location.block.biome = org.bukkit.block.Biome.PLAINS
            fixture.pass()
            repeat(32) { fixture.engine.tick() }
            fixture.modelUpdates.isNotEmpty() shouldBe true
            for (center in fixture.currentScenePoints()) {
                for (x in -2..2) for (y in -2..6) for (z in -2..2)
                    center.clone().add(x.toDouble(), y.toDouble(), z.toDouble()).block.biome = org.bukkit.block.Biome.DESERT
            }
            val sent = fixture.modelUpdates.size
            repeat(8) { fixture.engine.tick() }
            fixture.modelUpdates.size shouldBe sent
            fixture.player.location.block.biome shouldBe org.bukkit.block.Biome.PLAINS
        }
    }

    "lantern scenes update stable private model centers and retire on ping and invalidation" {
        val base = skySettings(points = 3, shape = AuroraShape.SKY_LANTERNS, packets = 3)
        val settings = base.copy(profiles = base.profiles.map { it.copy(skyModel = AuroraSkyModel(), updateTicks = 4) })
        withEngine(settings) { fixture ->
            fixture.event = settings.profiles
            fixture.pass()
            repeat(32) {
                if (fixture.queued.isNotEmpty()) fixture.completePlanning()
                fixture.engine.tick()
            }
            (fixture.modelUpdates.size >= 2) shouldBe true
            fixture.modelUpdates.all { it.centers.size == 3 } shouldBe true
            fixture.modelUpdates.map { it.key }.distinct().size shouldBe 1
            (fixture.modelUpdates.last().centers[0].y > fixture.modelUpdates.first().centers[0].y) shouldBe true
            fixture.locations shouldBe emptyList()
            val sent = fixture.modelUpdates.size
            fixture.currentPing = 251
            fixture.engine.tick()
            fixture.modelUpdates.size shouldBe sent
            verify(atLeast = 1) { fixture.lanterns.removeViewer(fixture.player.uniqueId) }
            fixture.engine.invalidate(fixture.player.uniqueId)
            verify(atLeast = 2) { fixture.lanterns.removeViewer(fixture.player.uniqueId) }
        }
    }

    "approaching and crossing a lantern group preserves all six members until their natural flight ends" {
        val base = skySettings(points = 6, shape = AuroraShape.SKY_LANTERNS, packets = 6)
        val settings = base.copy(profiles = base.profiles.map {
            it.copy(skyModel = AuroraSkyModel(), sceneDurationTicks = 600, updateTicks = 4, minDistance = 12.0)
        })
        withEngine(settings) { fixture ->
            fixture.preview = settings.profiles
            fixture.advance(240)
            val visible = fixture.activeModels.values.single()
            visible.scales shouldBe List(6) { 1f }
            val group = visible.key

            for (distance in listOf(10.0, 2.0, 0.0, -2.0, -10.0)) {
                val center = fixture.activeModels.getValue(group).centers.first()
                fixture.player.teleport(center.clone().add(distance, -fixture.player.eyeHeight, 0.0)) shouldBe true
                if (abs(distance) < 3.0)
                    (fixture.player.eyeLocation.distanceSquared(center) < 9.0) shouldBe true
                val before = fixture.modelUpdates.size
                fixture.advance(8)
                // Stable scene and member indices are the renderer's existing packet-handle identities.
                fixture.activeModels.keys shouldBe setOf(group)
                fixture.modelUpdates.drop(before).isNotEmpty() shouldBe true
                fixture.modelUpdates.drop(before).all { it.key === group && it.scales == List(6) { 1f } } shouldBe true
                fixture.retiredModels shouldBe emptyList()
            }

            val remaining = fixture.engine.beginPreviewDrain(fixture.player.uniqueId, settings.profiles)
            (remaining > 0L) shouldBe true
            fixture.advance(remaining.toInt() + settings.intervalTicks + 8)
            fixture.activeModels shouldBe emptyMap()
            fixture.modelUpdates.map { it.key }.toSet() shouldBe setOf(group)
            fixture.retiredModels.single().scales.all { it < 0.01f } shouldBe true
        }
    }

    "a close lantern group still retires as a whole when solid or liquid terrain obstructs its flight" {
        val base = skySettings(points = 6, shape = AuroraShape.SKY_LANTERNS, packets = 6)
        val settings = base.copy(profiles = base.profiles.map {
            it.copy(skyModel = AuroraSkyModel(), sceneDurationTicks = 600, updateTicks = 4)
        })
        for (obstacle in listOf(Material.STONE, Material.WATER)) withEngine(settings) { fixture ->
            fixture.preview = settings.profiles
            fixture.advance(240)
            val group = fixture.activeModels.keys.single()
            val center = fixture.activeModels.getValue(group).centers.first()
            fixture.player.teleport(center.clone().add(2.0, -fixture.player.eyeHeight, 0.0)) shouldBe true
            fixture.advance(8)
            fixture.activeModels.keys shouldBe setOf(group)
            (fixture.engine.beginPreviewDrain(fixture.player.uniqueId, settings.profiles) > 0L) shouldBe true

            val blocked = fixture.activeModels.getValue(group).centers.first()
            for (x in -1..1) for (y in -1..1) for (z in -1..1)
                blocked.clone().add(x.toDouble(), y.toDouble(), z.toDouble()).block.type = obstacle
            val before = fixture.modelUpdates.size
            fixture.advance(8)
            fixture.activeModels shouldBe emptyMap()
            fixture.retiredModels.single().key shouldBe group
            fixture.retiredModels.single().scales shouldBe List(6) { 1f }
            fixture.modelUpdates.size shouldBe before
        }
    }

    "lantern updates respect the shared visit cap and asynchronous teardown barrier" {
        val base = skySettings(points = 6, shape = AuroraShape.SKY_LANTERNS, packets = 6)
        val settings = base.copy(profiles = base.profiles.map { it.copy(skyModel = AuroraSkyModel()) })
        withEngine(settings) { fixture ->
            fixture.event = settings.profiles
            fixture.pass()
            repeat(32) { fixture.engine.tick() }
            fixture.modelUpdates.isNotEmpty() shouldBe true
            fixture.modelUpdates.all { it.centers.size == 6 } shouldBe true
            fixture.modelClose = CompletableFuture()
            val drain = fixture.engine.closeAsync()
            drain.isDone shouldBe false
            fixture.engine.closeAsync() shouldBe drain
            fixture.modelClose.complete(null)
            drain.isDone shouldBe true
            verify(exactly = 1) { fixture.lanterns.closeAsync() }
        }
        withEngine(settings.copy(skyPacketsPerViewer = 5, packetsPerViewer = 5)) { fixture ->
            fixture.event = fixture.settings.profiles
            fixture.pass()
            repeat(32) { fixture.engine.tick() }
            fixture.modelUpdates shouldBe emptyList()
        }
    }

    "private preview uses only its explicit viewer callback and remains subject to the ping gate" {
        withEngine(engineSettings().copy(viewersPerTick = 2)) { fixture ->
            fixture.joinAdditional("PreviewNeighbor")
            fixture.preview = fixture.settings.profiles
            fixture.capture()
            fixture.completePlanning()
            fixture.engine.tick()
            fixture.locations.size shouldBe 1
            fixture.player.hasPermission(fixture.settings.permission) shouldBe false
            if (fixture.queued.isEmpty()) fixture.waitForPlanning()
            fixture.completePlanning()
            fixture.currentPing = 251
            fixture.engine.tick()
            fixture.locations.size shouldBe 1
            fixture.currentPing = 50
            fixture.preview = null
            fixture.engine.invalidate(fixture.player.uniqueId)
            fixture.engine.tick()
            fixture.locations.size shouldBe 1
            fixture.emissions.map { it.viewer } shouldBe listOf(fixture.player.uniqueId)
        }
    }

    "four six-lantern groups share the existing packet budget without raising other profile caps" {
        val base = skySettings(points = 6, shape = AuroraShape.SKY_LANTERNS, packets = 36)
        val lantern = base.profiles.single().copy(id = "lantern", skyModel = AuroraSkyModel(), skyWeight = 8, updateTicks = 4)
        val jelly = lantern.copy(id = "jelly", shape = AuroraShape.JELLYFISH, skyModel = null, skyWeight = 1,
            points = 80, skyTracers = 12, updateTicks = 1)
        val wave = lantern.copy(id = "wave", shape = AuroraShape.WAVE, skyModel = null, skyWeight = 1,
            points = 80, skyTracers = 1, updateTicks = 1)
        val settings = base.copy(profiles = listOf(lantern, jelly, wave),
            skyField = base.skyField.copy(maxScenes = 9, maxPerProfile = 2, maxCelestialScenes = 2, maxLanternScenes = 4))
        withEngine(settings) { fixture ->
            fixture.preview = settings.profiles
            repeat(180) { tick ->
                val models = fixture.modelUpdates.size
                val particles = fixture.emissions.size
                fixture.advance(1)
                val requests = fixture.modelUpdates.drop(models).sumOf { it.centers.size } + fixture.emissions.size - particles
                (requests <= 36) shouldBe true
                (fixture.activeModels.size <= 4) shouldBe true
                val counts = fixture.sceneRows(tick).groupingBy { it.split(',')[2] }.eachCount()
                (counts.values.sum() <= 9) shouldBe true
                (counts.getOrDefault("jelly", 0) <= 2 && counts.getOrDefault("wave", 0) <= 2) shouldBe true
            }
            fixture.activeModels.size shouldBe 4
            fixture.activeModels.values.all { it.scales.size == 6 && it.scales.all { scale -> scale == 1f } } shouldBe true
            fixture.emissions.isNotEmpty() shouldBe true
        }
    }

    "ordinary effects require permission at capture and again before sending" {
        withEngine { fixture ->
            fixture.engine.tick()
            fixture.queued.size shouldBe 0
            fixture.locations.size shouldBe 0

            fixture.permission(true)
            fixture.capture()
            fixture.completePlanning()
            fixture.locations.size shouldBe 0
            fixture.permission(false)
            fixture.engine.tick()
            fixture.locations.size shouldBe 0

            fixture.permission(true)
            fixture.capture()
            fixture.completePlanning()
            fixture.engine.tick()
            fixture.locations.size shouldBe 1
            fixture.engine.submittedPackets shouldBe 1L
            fixture.emissions.single().force shouldBe false
        }
    }

    "events bypass ordinary permission and personal toggle but reject a current ping spike before sending" {
        withEngine { fixture ->
            fixture.engine.setPersonallyEnabled(fixture.player, false)
            fixture.event = fixture.settings.profiles
            fixture.currentPing = 50
            fixture.capture()
            fixture.completePlanning()
            fixture.currentPing = 251
            fixture.engine.tick()
            fixture.locations.size shouldBe 0
            (fixture.engine.pingSkipped > 0L) shouldBe true
            fixture.queued.size shouldBe 0

            fixture.currentPing = 50
            fixture.capture()
            fixture.completePlanning()
            fixture.engine.tick()
            fixture.locations.size shouldBe 1
            fixture.player.hasPermission(fixture.settings.permission) shouldBe false
            fixture.engine.personallyEnabled(fixture.player) shouldBe false
        }
    }

    "events also reject a recovered current ping while its rolling average is still too high" {
        val settings = engineSettings().copy(ping = AuroraPingSettings(250, 180, 3, 1))
        withEngine(settings) { fixture ->
            fixture.event = settings.profiles
            fixture.currentPing = 240
            repeat(3) { fixture.engine.tick() }
            fixture.queued.size shouldBe 0
            fixture.currentPing = 100
            fixture.engine.tick() // Average (240 + 240 + 100) / 3 remains above 180.
            fixture.queued.size shouldBe 0
            fixture.locations.size shouldBe 0

            fixture.capture() // Average (240 + 100 + 100) / 3 now allows the viewer.
            fixture.completePlanning()
            fixture.engine.tick()
            fixture.locations.size shouldBe 1
        }
    }

    "personal toggle invalidates pending ordinary work and re-enabling permits a fresh batch" {
        withEngine { fixture ->
            fixture.permission(true)
            fixture.capture()
            fixture.engine.setPersonallyEnabled(fixture.player, false)
            fixture.engine.personallyEnabled(fixture.player) shouldBe false
            fixture.completePlanning()
            fixture.engine.tick()
            fixture.locations.size shouldBe 0
            fixture.queued.size shouldBe 0
            verify(atLeast = 1) { fixture.emitter.invalidatePending() }

            fixture.engine.setPersonallyEnabled(fixture.player, true)
            fixture.engine.personallyEnabled(fixture.player) shouldBe true
            fixture.capture()
            fixture.completePlanning()
            fixture.engine.tick()
            fixture.locations.size shouldBe 1
        }
    }

    "ending or replacing an event fences its planned batch by the exact lease generation" {
        withEngine { fixture ->
            fixture.event = fixture.settings.profiles
            fixture.capture()
            fixture.event = null
            fixture.completePlanning()
            fixture.engine.tick()
            fixture.locations.size shouldBe 0
            fixture.queued.size shouldBe 0

            fixture.event = fixture.settings.profiles
            fixture.capture()
            fixture.event = fixture.settings.profiles.map { it.copy(id = "replacement") }
            fixture.completePlanning()
            fixture.engine.tick()
            fixture.locations.size shouldBe 0
            fixture.queued.size shouldBe 1 // A new generation may plan while the old one is discarded.
            fixture.completePlanning()
            fixture.engine.tick()
            fixture.locations.size shouldBe 1
        }
    }

    "quit while async work is queued prevents delivery and closes the viewer emitter" {
        withEngine { fixture ->
            fixture.permission(true)
            fixture.capture()
            fixture.engine.quit(fixture.player.uniqueId)
            fixture.completePlanning()
            fixture.engine.tick()
            fixture.locations.size shouldBe 0
            fixture.engine.viewerCount shouldBe 0
            verify(exactly = 1) { fixture.emitter.close() }
        }
    }

    "world change while async work is queued prevents delivery in the new world" {
        withEngine { fixture ->
            fixture.permission(true)
            fixture.capture()
            val destination = fixture.paper.addSimpleWorld("destination")
            fixture.player.teleport(Location(destination, 0.5, 80.0, 0.5)) shouldBe true
            fixture.completePlanning()
            fixture.engine.tick()
            fixture.locations.size shouldBe 0
            verify(atLeast = 1) { fixture.emitter.invalidatePending() }
        }
    }

    "closing while async work is queued prevents its completion from publishing a batch" {
        withEngine { fixture ->
            fixture.permission(true)
            fixture.capture()
            fixture.engine.close()
            fixture.completePlanning()
            fixture.engine.tick()
            fixture.locations.size shouldBe 0
            fixture.engine.viewerCount shouldBe 0
            verify(exactly = 1) { fixture.emitter.close() }
        }
    }

    "a dense profile cannot exceed the configured per-viewer packet cap" {
        val settings = engineSettings(points = 24).copy(attemptsPerViewer = 8, packetsPerViewer = 3)
        withEngine(settings) { fixture ->
            fixture.permission(true)
            fixture.capture()
            fixture.completePlanning()
            fixture.engine.tick()
            fixture.locations.size shouldBe 3
            fixture.engine.submittedPackets shouldBe 3L
        }
    }

    "a prepared wave advances one head per visit with at most one fresh repair despite worker delay" {
        val settings = skySettings(points = 24, shape = AuroraShape.WAVE, packets = 36)
        withEngine(settings) { fixture ->
            fixture.event = settings.profiles
            fixture.capture()
            fixture.completePlanning()
            val sent = List(35) {
                val before = fixture.locations.size
                fixture.engine.tick()
                fixture.locations.size - before
            }
            val afterAdmission = sent.dropWhile { it == 0 }
            afterAdmission.take(25) shouldBe listOf(1) + List(23) { 2 } + listOf(1)
            afterAdmission.drop(25).all { it == 0 } shouldBe true // Finite stroke; no cyclic overpainting.
            fixture.queued.size shouldBe 1 // The delayed refresh never stalled or burst the retained path.
            fixture.locations.toSet().size shouldBe 24
        }
    }

    "each retained profile honors its own cadence without filling the available packet cap" {
        val settings = skySettings(points = 24, packets = 36).let { original -> original.copy(skyField = original.skyField.copy(maxScenes = 2), profiles = listOf(
            original.profiles.single(), original.profiles.single().copy(id = "slower", updateTicks = 3, particle = Particle.ELECTRIC_SPARK),
        )) }
        withEngine(settings) { fixture ->
            fixture.event = settings.profiles
            fixture.capture()
            fixture.completePlanning()
            repeat(8) {
                if (fixture.emissions.map { it.particle }.toSet().size < 2) fixture.engine.tick()
            }
            fixture.locations.clear()
            fixture.emissions.clear()
            repeat(12) {
                val before = fixture.emissions.size
                fixture.engine.tick()
                (fixture.emissions.size - before <= 2) shouldBe true
            }
            fixture.emissions.count { it.particle == Particle.END_ROD } shouldBe 12
            fixture.emissions.count { it.particle == Particle.ELECTRIC_SPARK } shouldBe 4
        }
    }

    "three cube tracers and a repaired wave share the cap and finish without old-tail replay" {
        val settings = skySettings(points = 56, shape = AuroraShape.WAVE, packets = 5).let { original -> original.copy(skyField = original.skyField.copy(maxScenes = 2), profiles = listOf(
            original.profiles.single(), original.profiles.single().copy(id = "cube", shape = AuroraShape.CUBE,
                points = 96, skyTracers = 3, particle = Particle.FIREWORK),
        )) }
        withEngine(settings) { fixture ->
            fixture.event = settings.profiles
            fixture.capture()
            fixture.completePlanning()
            repeat(80) {
                val before = fixture.emissions.size
                fixture.engine.tick()
                val sent = fixture.emissions.drop(before)
                (sent.size <= 5) shouldBe true
                (sent.count { it.particle == Particle.END_ROD } <= 2) shouldBe true
                (sent.count { it.particle == Particle.FIREWORK } <= 3) shouldBe true
            }
            fixture.emissions.count { it.particle == Particle.FIREWORK } shouldBe 96
            fixture.locations.filterIndexed { index, _ -> fixture.emissions[index].particle == Particle.END_ROD }
                .toSet().size shouldBe 56
        }
    }

    "sky options control actual anchor geometry fresh repair and terrain clearance" {
        val options = AuroraSkyOptions(yawMinDegrees = 0.0, yawMaxDegrees = 0.0, scaleMin = 1.0, scaleMax = 1.0,
            rollRadians = 0.0, waveAmplitude = 0.0, waveSlope = 0.0, waveDepth = 0.0,
            strokeDrift = 0.0, strokeLift = 0.0)
        for (repair in listOf(false, true)) {
            val settings = skySettings(points = 8, shape = AuroraShape.WAVE, packets = 8).let { original ->
                original.copy(profiles = original.profiles.map { it.copy(skyOptions = options.copy(freshHeadRepair = repair)) })
            }
            withEngine(settings) { fixture ->
                fixture.event = settings.profiles
                fixture.capture()
                fixture.completePlanning()
                repeat(32) { fixture.engine.tick() }
                fixture.locations.size shouldBe if (repair) 16 else 8
                val ground = fixture.player.world.getHighestBlockYAt(8, 8, org.bukkit.HeightMap.WORLD_SURFACE)
                fixture.locations.all { it.y == ground + 10.0 && it.z == 8.0 } shouldBe true
                fixture.locations.minOf { it.x } shouldBe 6.0
                fixture.locations.maxOf { it.x } shouldBe 10.0
            }
        }
        val cautious = skySettings(points = 8, shape = AuroraShape.WAVE, packets = 8).let { original ->
            original.copy(profiles = original.profiles.map { it.copy(skyOptions = options.copy(terrainClearance = 12.0)) })
        }
        withEngine(cautious) { fixture ->
            fixture.roof(85)
            fixture.event = cautious.profiles
            fixture.capture()
            fixture.completePlanning()
            repeat(32) { fixture.engine.tick() }
            fixture.locations shouldBe emptyList()
        }
    }

    "a retained sky path keeps its creation anchor and facing when the viewer turns or moves" {
        val settings = skySettings(points = 8)
        withEngine(settings) { fixture ->
            fixture.event = settings.profiles
            fixture.capture()
            fixture.completePlanning()
            // Admission may yield to the native deadline; anchoring begins at the first submission.
            repeat(8) { if (fixture.locations.isEmpty()) fixture.engine.tick() }
            val first = fixture.locations.single()
            (first.z > 0.5) shouldBe true
            fixture.player.teleport(fixture.player.location.add(1.0, 0.0, 0.0).apply { yaw = 180f }) shouldBe true
            repeat(7) { fixture.engine.tick() }
            fixture.locations.size shouldBe 8
            fixture.locations.all { it.distance(first) < 0.3 } shouldBe true
            fixture.emissions.forEach { emission ->
                emission.force shouldBe true
                emission.count shouldBe 1
                emission.offsets shouldBe listOf(0.0, 0.0, 0.0, 0.0)
            }
        }
    }

    "walking flying and turning beyond the old capture fence never cuts a retained world path" {
        val settings = skySettings(points = 24, shape = AuroraShape.LINE, packets = 2)
        withEngine(settings) { fixture ->
            fixture.event = settings.profiles
            fixture.capture(); fixture.completePlanning()
            repeat(8) { if (fixture.locations.isEmpty()) fixture.engine.tick() }
            val first = fixture.locations.first().clone()
            fixture.player.teleport(fixture.player.location.add(6.0, 8.0, 0.0).apply { yaw = 180f }) shouldBe true
            repeat(40) { fixture.engine.tick() } // Later worker stays blocked while the observer moves.
            fixture.locations.size shouldBe 24
            fixture.locations.toSet().size shouldBe 24
            fixture.locations.all { it.distance(first) < 6.0 } shouldBe true
        }
    }

    "ordinary captured points still reject a viewer who moved beyond four blocks" {
        withEngine { fixture ->
            fixture.permission(true)
            fixture.capture(); fixture.completePlanning()
            fixture.player.teleport(fixture.player.location.add(6.0, 0.0, 0.0)) shouldBe true
            fixture.engine.tick()
            fixture.locations shouldBe emptyList()
        }
    }

    "automatic nights rest between full scenes while an explicit event with the same preset uses every slot" {
        val base = skySettings(points = 96, shape = AuroraShape.LINE, packets = 2)
        val settings = base.copy(
            nightSky = AuroraNightSkySettings(enabled = true, preset = "night"),
            eventPresets = mapOf("night" to base.profiles),
            skyField = base.skyField.copy(maxScenes = 9, maxPerProfile = 9),
        )
        withEngine(settings) { fixture ->
            fixture.player.world.time = 18000
            fixture.pass()
            fixture.sceneRows(0).size shouldBe 2
            fixture.advance(220)
            fixture.sceneRows(220).size shouldBe 2
            fixture.advance(50)
            fixture.sceneRows(270) shouldBe emptyList()

            fixture.event = settings.profiles
            fixture.pass()
            fixture.sceneRows(2).size shouldBe 9

            fixture.event = null
            fixture.pass()
            fixture.sceneRows(3).size shouldBe 2
        }
    }

    for ((fieldSize, simultaneous) in listOf(9 to 2, 5 to 1, 1 to 1)) {
        "night field of $fieldSize admits a third of its former starts over equal lifetimes" {
            val base = skySettings(points = 96, shape = AuroraShape.LINE, packets = 4)
            val settings = base.copy(
                nightSky = AuroraNightSkySettings(enabled = true, preset = "night"),
                eventPresets = mapOf("night" to base.profiles),
                skyField = base.skyField.copy(maxScenes = fieldSize, maxPerProfile = fieldSize),
            )
            withEngine(settings) { fixture ->
                fixture.player.world.time = 18000
                val starts = mutableSetOf<String>()
                var quiet = false
                repeat(72) {
                    fixture.pass()
                    val rows = fixture.sceneRows(it)
                    (rows.size <= simultaneous) shouldBe true
                    if (rows.isEmpty()) quiet = true
                    starts += rows.map { row -> row.split(',')[1] }
                }
                quiet shouldBe true
                // Three 240-tick lifetimes used to fill the whole night field three times.
                starts.size shouldBe maxOf(1, fieldSize / 2)
            }
        }
    }

    for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) {
        "a rare automatic night in $mode replaces one line, respects the visit cap and stops on opt-out" {
            val bundled = AuroraConfig.parse(YamlConfiguration().apply {
                loadFromString(checkNotNull(javaClass.classLoader.getResourceAsStream("config.yml")).bufferedReader().use { it.readText() })
            })
            val shape = AuroraShape.SKY_JELLIES
            val lines = skySettings(points = 96, shape = AuroraShape.LINE, packets = 18)
            val settings = bundled.copy(
                nightSky = bundled.nightSky.copy(enabled = true, preset = "night", rareShapes = listOf(shape), rareOneIn = 1),
                eventPresets = bundled.eventPresets + ("night" to lines.profiles),
                skyPacketsPerViewer = 18, nativeBudgetMicros = Int.MAX_VALUE,
                skyField = lines.skyField.copy(maxScenes = 9, maxPerProfile = 9),
            )
            withEngine(settings, highSky = true) { fixture ->
                fixture.player.world.time = 18000
                fixture.player.gameMode = mode
                var pose: List<AuroraLanternDisplays.Part>? = null
                var interpolation = 0
                var tick = 0
                var poseStart = 0
                var next = 0
                var complete = 0
                var sent = 0
                every { fixture.lanterns.updateStory(any(), any(), any(), any(), any(), any(), any(), any(), any()) } answers {
                    arg<AuroraProfile>(2).shape shouldBe shape
                    val parts = arg<List<AuroraLanternDisplays.Part>>(4)
                    val first = arg<Int>(5)
                    val end = arg<Int>(6)
                    first shouldBe next
                    if (first == 0) {
                        pose = parts
                        interpolation = arg<Int>(7)
                        poseStart = tick
                    } else {
                        (parts === pose) shouldBe true
                        arg<Int>(7) shouldBe interpolation
                    }
                    arg<Int>(8) shouldBe maxOf(0, poseStart + 6 - tick) // 120 parts, 18 per visit.
                    sent += end - first
                    next = end % parts.size
                    if (next == 0 && parts.any { it.transform.scale.lengthSquared() > 0f }) {
                        parts.size shouldBe AuroraSkyMiniatures.partCount(shape)
                        complete++
                    }
                    true
                }
                var interrupted = false
                repeat(160) {
                    tick++
                    sent = 0
                    val before = fixture.emissions.size
                    fixture.advance(1)
                    (sent + fixture.emissions.size - before <= settings.skyPacketsPerViewer) shouldBe true
                    if (!interrupted && complete >= 2 && next > 0) {
                        interrupted = true
                        fixture.currentPing = 500
                        fixture.advance(8)
                        fixture.currentPing = 50
                        next = 0 // The handles were removed. The next pose must begin with the head again.
                    }
                }
                interrupted shouldBe true
                (complete >= 3) shouldBe true
                val ordinary = lines.profiles.single().id
                val retained = fixture.sceneRows(0)
                retained.size shouldBe 2
                retained.count { it.split(',')[2] == ordinary } shouldBe 1

                clearMocks(fixture.lanterns, answers = false)
                fixture.engine.setPersonallyEnabled(fixture.player, false)
                fixture.advance(20)
                verify { fixture.lanterns.removeViewer(fixture.player.uniqueId) }
                fixture.engine.setPersonallyEnabled(fixture.player, true)
                fixture.event = settings.eventPresets.getValue("night")
                fixture.advance(100)
                fixture.sceneRows(1).map { it.split(',')[2] } shouldBe List(9) { ordinary }
                verify(exactly = 0) { fixture.lanterns.updateStory(any(), any(), any(), any(), any(), any(), any(), any(), any()) }
            }
        }
    }

    "a frozen personal evening rotates one festival figure within the ordinary night budget" {
        val bundled = AuroraConfig.parse(YamlConfiguration().apply {
            loadFromString(checkNotNull(javaClass.classLoader.getResourceAsStream("config.yml")).bufferedReader().use { it.readText() })
        })
        val shapes = listOf(AuroraShape.SANTA_SLEIGH, AuroraShape.CHRISTMAS_TREE)
        val field = skySettings(points = 96, shape = AuroraShape.LINE, packets = 18)
        val settings = bundled.copy(
            nightSky = bundled.nightSky.copy(
                enabled = true, preset = "night", festival = AuroraFestival("ambient", 640, shapes, timeStart = 12000),
            ),
            eventPresets = bundled.eventPresets + ("night" to field.profiles),
            skyPacketsPerViewer = 18, nativeBudgetMicros = Int.MAX_VALUE,
            skyField = field.skyField.copy(maxScenes = 5, maxPerProfile = 5),
        )
        withEngine(settings, highSky = true) { fixture ->
            fixture.player.world.time = 6000L
            fixture.player.setPlayerTime(12000L, false)
            val first = linkedMapOf<AuroraShape, Int>()
            val views = mutableMapOf<AuroraProfile, AuroraSkyView>()
            var tick = 0
            var sent = 0
            every { fixture.lanterns.updateStory(any(), any(), any(), any(), any(), any(), any(), any(), any()) } answers {
                first.putIfAbsent(arg<AuroraProfile>(2).shape, tick)
                views.putIfAbsent(arg(2), arg(0))
                sent += arg<Int>(6) - arg<Int>(5)
                true
            }
            repeat(980) {
                tick++
                val before = fixture.emissions.size
                sent = 0
                fixture.advance(1)
                (sent + fixture.emissions.size - before <= settings.skyPacketsPerViewer) shouldBe true
                if (tick % 40 == 0) (fixture.sceneRows(0).size <= 2) shouldBe true
            }
            first.keys.toList() shouldBe shapes
            // A cube stays inside its half-diagonal through any interpolated rotation. Center
            // and scale lerp, so the endpoint bound also covers skipped and intermediate poses.
            for ((profile, view) in views) {
                // Both bundled stories inherit the glider's fixed scale, independent of the cell seed.
                profile.skyOptions.scaleMin shouldBe 1.0
                profile.skyOptions.scaleMax shouldBe 1.0
                val extent = (0 until profile.sceneDurationTicks).maxOf { age ->
                    val t = age.toDouble() / (profile.sceneDurationTicks - 1)
                    (0 until profile.points).maxOf { index ->
                        val part = AuroraSkyMiniatures.part(profile.shape, index, t)
                        val p = part.center
                        if (part.scale.lengthSquared() == 0f) 0.0 else
                            kotlin.math.sqrt(p.x * p.x + p.y * p.y + p.z * p.z) + part.scale.length() * 0.5
                    }
                }
                (view.radius >= extent * profile.shapeSize) shouldBe true
            }
            (first.getValue(shapes[1]) - first.getValue(shapes[0]) >= 600) shouldBe true
            fixture.player.world.time shouldBe 6000L
            fixture.player.resetPlayerTime()
            fixture.advance(20)
            fixture.sceneRows(0) shouldBe emptyList()
            fixture.player.setPlayerTime(13000L, false)
            fixture.engine.setPersonallyEnabled(fixture.player, false)
            fixture.advance(25)
            fixture.sceneRows(0) shouldBe emptyList()
        }
    }

    "nearby viewers share world cell geometry despite different yaw and altitude" {
        val settings = skySettings(points = 12, shape = AuroraShape.LINE, packets = 2).copy(viewersPerTick = 2)
        withEngine(settings) { fixture ->
            fixture.event = settings.profiles
            val second = fixture.joinAdditional("ObserverTwo", fixture.player.location.add(1.0, 9.0, 0.0).apply { yaw = 180f }).uniqueId
            fixture.capture(); fixture.completePlanning()
            repeat(30) { fixture.engine.tick() }
            fun positions(id: java.util.UUID) = fixture.locations.filterIndexed { i, _ -> fixture.emissions[i].viewer == id }
            positions(second) shouldBe positions(fixture.player.uniqueId)
            positions(second).size shouldBe 12
        }
    }

    "whole scene culling cannot revive an old partial head on rapid reentry" {
        val settings = skySettings(points = 96, shape = AuroraShape.LINE, packets = 2)
        withEngine(settings) { fixture ->
            fixture.event = settings.profiles
            fixture.capture(); fixture.completePlanning()
            repeat(8) { fixture.engine.tick() }
            val previous = fixture.locations.first().clone()
            fixture.player.teleport(fixture.player.location.add(80.0, 0.0, 0.0)) shouldBe true
            val before = fixture.locations.size
            fixture.engine.tick()
            fixture.locations.size shouldBe before
            fixture.player.teleport(Location(fixture.player.world, 0.5, 80.0, 0.5)) shouldBe true
            repeat(45) {
                if (fixture.queued.isNotEmpty()) fixture.completePlanning()
                val count = fixture.locations.size
                fixture.engine.tick()
                (fixture.locations.size - count <= 1) shouldBe true
            }
            fixture.locations.drop(before).none { it.distance(previous) < 6.0 } shouldBe true
        }
    }

    "unloaded initial admission resumes after loading without rejecting its world cell" {
        withEngine(skySettings(points = 1)) { fixture ->
            fixture.event = fixture.settings.profiles
            fixture.capture(); fixture.completePlanning()
            fixture.player.world.unloadChunk(0, 0) shouldBe true
            repeat(12) { fixture.engine.tick() }
            fixture.locations shouldBe emptyList()
            fixture.player.world.isChunkLoaded(0, 0) shouldBe false
            fixture.player.world.loadChunk(0, 0)
            repeat(8) { fixture.engine.tick() }
            fixture.locations.size shouldBe 1
        }
    }

    "admission delayed across a field epoch retains its own full lifecycle" {
        val settings = skySettings(points = 40).let { original -> original.copy(profiles =
            original.profiles.map { it.copy(sceneDurationTicks = 40) }) }
        withEngine(settings) { fixture ->
            fixture.event = settings.profiles
            fixture.capture(); fixture.completePlanning()
            fixture.player.world.unloadChunk(0, 0) shouldBe true
            repeat(45) { fixture.engine.tick() }
            fixture.player.world.loadChunk(0, 0)
            repeat(8) { if (fixture.locations.isEmpty()) fixture.engine.tick() }
            val admittedId = fixture.sceneRows(0).single().split(',')[1]
            if (fixture.queued.isEmpty()) fixture.waitForPlanning()
            fixture.completePlanning()
            repeat(10) { fixture.engine.tick() }
            fixture.sceneRows(0).single().split(',')[1] shouldBe admittedId
            (fixture.locations.size >= 10) shouldBe true
        }
    }

    "a rejected cell in one world cannot suppress the corresponding clear cell after world change" {
        withEngine(skySettings(points = 24, shape = AuroraShape.WAVE)) { fixture ->
            for (x in 4..12) for (z in 4..12) {
                if (x != 8 || z != 8) fixture.player.world.getBlockAt(x, 94, z).type = Material.STONE
            }
            fixture.event = fixture.settings.profiles
            fixture.capture(); fixture.completePlanning()
            repeat(8) { fixture.engine.tick() }
            fixture.locations shouldBe emptyList()
            val other = fixture.paper.addSimpleWorld("clear-world")
            for (x in -4..4) for (z in -4..4) other.loadChunk(x, z)
            fixture.player.teleport(Location(other, 0.5, 80.0, 0.5)) shouldBe true
            fixture.engine.invalidate(fixture.player.uniqueId)
            repeat(30) {
                if (fixture.queued.isNotEmpty()) fixture.completePlanning()
                fixture.engine.tick()
            }
            fixture.locations.any { it.world == other } shouldBe true
        }
    }

    "planning a finite sky stroke never consumes an unattempted tail or rewinds a newer acknowledgement" {
        val cursor = AuroraSkyCursor(8)
        val planned = cursor.plan().let { pass -> List(8) { checkNotNull(pass.next()) } }
        checkNotNull(cursor.plan().next()).index shouldBe 0
        planned.take(3).forEach { it.attempted() }
        checkNotNull(cursor.plan().next()).index shouldBe 3
        planned.first().attempted() // A stale acknowledgement cannot rewind the path.
        checkNotNull(cursor.plan().next()).index shouldBe 3
        planned.drop(3).forEach { it.attempted() }
        cursor.plan().next() shouldBe null
    }

    "a one request cap preserves sky profile fairness without batching" {
        // Measure logical-tick fairness without timing MockBukkit/MockK against a real 10 ms slice.
        val settings = skySettings(points = 20, packets = 1).let { original -> original.copy(nativeBudgetMicros = Int.MAX_VALUE,
            skyField = original.skyField.copy(maxScenes = 3), profiles =
            listOf(Particle.END_ROD, Particle.ELECTRIC_SPARK, Particle.SMALL_FLAME).mapIndexed { index, particle ->
                original.profiles.single().copy(id = "sky_$index", particle = particle)
            }) }
        withEngine(settings) { fixture ->
            fixture.event = settings.profiles
            fixture.capture()
            fixture.completePlanning()
            repeat(12) {
                val before = fixture.emissions.size
                fixture.engine.tick()
                (fixture.emissions.size - before) shouldBe 1
            }
            settings.profiles.forEach { profile -> fixture.emissions.count { it.particle == profile.particle } shouldBe 4 }
        }
    }

    "viewer rotation cannot alias profile fairness at a one request cap" {
        val settings = skySettings(points = 192, packets = 1).let { original -> original.copy(viewersPerTick = 1, skyField = original.skyField.copy(maxScenes = 3), profiles =
            listOf(Particle.END_ROD, Particle.ELECTRIC_SPARK, Particle.SMALL_FLAME).mapIndexed { index, particle ->
                original.profiles.single().copy(id = "sky_$index", particle = particle)
            }) }
        withEngine(settings) { fixture ->
            fixture.event = settings.profiles
            val ids = listOf(fixture.player, fixture.joinAdditional("Second"), fixture.joinAdditional("Third")).map { it.uniqueId }
            repeat(75) {
                if (fixture.queued.isNotEmpty()) fixture.completePlanning()
                fixture.engine.tick()
            }
            ids.forEach { id ->
                val seen = fixture.emissions.filter { it.viewer == id }.map { it.particle }.toSet()
                seen shouldBe settings.profiles.map { it.particle }.toSet()
            }
        }
    }

    "a delayed scene remains empty until its own birth and expired strokes are not replayed" {
        val settings = skySettings(points = 60).let { original -> original.copy(profiles =
            original.profiles.map { it.copy(sceneDurationTicks = 40, spawnDelayTicks = 20) }) }
        withEngine(settings) { fixture ->
            fixture.event = settings.profiles
            fixture.capture()
            fixture.completePlanning()
            val sent = List(70) {
                val before = fixture.locations.size
                fixture.engine.tick()
                fixture.locations.size - before
            }
            sent.all { it in 0..1 } shouldBe true
            (sent.sum() in 38..40) shouldBe true
            sent.takeLast(10).all { it == 0 } shouldBe true
        }
    }

    "invalidating a retained path fences pending output but never uses the new viewing direction" {
        val settings = skySettings(points = 24)
        withEngine(settings) { fixture ->
            fixture.event = settings.profiles
            fixture.pass()
            repeat(24) { if (fixture.locations.isEmpty()) fixture.engine.tick() }
            (fixture.locations.single().z > 0.5) shouldBe true
            fixture.player.teleport(fixture.player.location.apply { yaw = 180f }) shouldBe true
            fixture.engine.invalidate(fixture.player.uniqueId)
            val before = fixture.locations.size
            if (fixture.queued.isNotEmpty()) fixture.completePlanning() // Complete any pre-invalidation worker.
            repeat(3) { fixture.engine.tick() }
            fixture.locations.size shouldBe before
            if (fixture.queued.isEmpty()) fixture.waitForPlanning()
            fixture.completePlanning()
            repeat(24) { if (fixture.locations.size == before) fixture.engine.tick() }
            (fixture.locations.size > before) shouldBe true
            (fixture.locations.last().z > 0.5) shouldBe true
        }
    }

    "mixed sky and ordinary emissions remain under the combined cap and both groups progress" {
        listOf(1, 4).forEach { cap ->
            val settings = skySettings(points = 48, packets = cap).let { original ->
                original.copy(attemptsPerViewer = 8, profiles = original.profiles + original.profiles.single().copy(
                    id = "ordinary", skyScene = false, particle = Particle.SMALL_FLAME, shape = AuroraShape.POINT, points = 1))
            }
            withEngine(settings) { fixture ->
                fixture.event = settings.profiles
                repeat(25) {
                    if (fixture.queued.isNotEmpty()) fixture.completePlanning()
                    val before = fixture.emissions.size
                    fixture.engine.tick()
                    val sent = fixture.emissions.drop(before)
                    (sent.size <= cap) shouldBe true
                    (sent.count { it.force } <= 1) shouldBe true
                }
                fixture.emissions.any { it.force } shouldBe true
                fixture.emissions.any { !it.force } shouldBe true
            }
        }
    }

    "bundled world figures preserve budgets through actual observer movement turns and cell crossings" {
        val bundled = AuroraConfig.parse(YamlConfiguration().apply {
            loadFromString(checkNotNull(javaClass.classLoader.getResourceAsStream("config.yml")).bufferedReader().use { it.readText() })
        }).copy(nativeBudgetMicros = 10000)
        withEngine(bundled, highSky = true) { fixture ->
            for (x in -8..24) for (z in -8..8) fixture.player.world.loadChunk(x, z)
            val profiles = bundled.eventPresets.getValue("treasure-hunt")
            fixture.event = profiles
            val timeline = StringBuilder("tick,particle,x,y,z\n")
            val observer = StringBuilder("tick,x,y,z,yaw\n")
            val scenes = StringBuilder("tick,id,profile,particle,cell_x,cell_z,epoch,x,y,z,starts_at,culled,rejected\n")
            repeat(1000) { tick ->
                val origin = when {
                    tick < 160 -> doubleArrayOf(0.5, 80.0, 0.5, 0.0)
                    tick < 320 -> { val t = (tick - 160).toDouble(); doubleArrayOf(0.5 + t * 0.1, 80.0 + 3.0 * kotlin.math.sin(t / 160.0 * Math.PI),
                        0.5 + t * 0.05, t / 160.0 * 180.0) }
                    tick < 480 -> { val t = (tick - 320).toDouble(); doubleArrayOf(16.5 + t * 0.5, 80.0 + t * 0.05, 8.5, 180.0 + t / 160.0 * 180.0) }
                    tick < 560 -> { val t = (tick - 480).toDouble(); doubleArrayOf(96.5 + t, 88.0, 8.5, 360.0 + t / 80.0 * 180.0) }
                    tick < 640 -> { val t = (tick - 560).toDouble(); doubleArrayOf(176.5 - t * 2.2, 88.0 - t * 0.1, 8.5 - t * 0.1, 540.0 + t / 80.0 * 180.0) }
                    else -> doubleArrayOf(0.5, 80.0, 0.5, (tick - 640).toDouble())
                }
                fixture.player.teleport(Location(fixture.player.world, origin[0], origin[1], origin[2], origin[3].toFloat(), 0f)) shouldBe true
                observer.append("$tick,${origin.joinToString(",")}\n")
                if (fixture.queued.isNotEmpty() && tick % 2 == 0) fixture.completePlanning()
                val before = fixture.emissions.size
                fixture.engine.tick()
                val sent = fixture.emissions.drop(before)
                (sent.size <= bundled.skyPacketsPerViewer) shouldBe true
                for (index in before until fixture.emissions.size) {
                    val at = fixture.locations[index]
                    timeline.append("$tick,${fixture.emissions[index].particle.name},${at.x},${at.y},${at.z}\n")
                }
                fixture.sceneRows(tick).forEach { scenes.append(it).append('\n') }
            }
            fixture.emissions.isNotEmpty() shouldBe true
            // Cell/profile assignments change with the catalog; a finite route need not visit every palette.
            // Keep supplemental palette coverage out of the full-preset movement CSV.
            fun materials(profile: AuroraProfile) = profile.skyPalette.map { it.particle }
                .ifEmpty { profile.skyHeadParticles.ifEmpty { listOf(profile.particle) } }
            for (profile in profiles) {
                if (materials(profile).all { material -> fixture.emissions.any { it.particle == material } }) continue
                fixture.event = listOf(profile)
                repeat(profile.spawnDelayTicks + profile.sceneDurationTicks + bundled.intervalTicks * 2) {
                    if (fixture.queued.isNotEmpty()) fixture.completePlanning()
                    val before = fixture.emissions.size
                    fixture.engine.tick()
                    (fixture.emissions.size - before <= bundled.skyPacketsPerViewer) shouldBe true
                }
            }
            fixture.emissions.map { it.particle }.toSet() shouldBe profiles.flatMap(::materials).toSet()
            System.getenv("ARCAURORA_PREVIEW_CSV")?.let { path ->
                val target = java.nio.file.Path.of(path)
                java.nio.file.Files.writeString(target, timeline)
                java.nio.file.Files.writeString(target.resolveSibling("observer-timeline.csv"), observer)
                java.nio.file.Files.writeString(target.resolveSibling("scene-timeline.csv"), scenes)
            }
        }
    }

    "celestial scenes submit current animated poses with typed palettes and expire without replay" {
        val bundled = AuroraConfig.parse(YamlConfiguration().apply {
            loadFromString(checkNotNull(javaClass.classLoader.getResourceAsStream("config.yml")).bufferedReader().use { it.readText() })
        })
        val profiles = bundled.eventPresets.getValue("treasure-hunt").filter { it.shape.isCelestial }
        profiles.map { it.shape }.toSet() shouldBe AuroraShape.active.filter { it.isCelestial && !it.followsTerrain }.toSet()
        for (profile in profiles) {
            val settings = bundled.copy(nativeBudgetMicros = Int.MAX_VALUE,
                skyField = bundled.skyField.copy(maxScenes = 1, maxPerProfile = 1))
            withEngine(settings, highSky = true) { fixture ->
                fixture.loadChunks(8)
                fixture.event = listOf(profile)
                val timeline = StringBuilder("tick,particle,x,y,z,rgb,to_rgb,size\n")
                val observer = StringBuilder("tick,x,y,z,yaw\n")
                val scenes = StringBuilder("tick,id,profile,particle,cell_x,cell_z,epoch,x,y,z,starts_at,culled,rejected\n")
                val finish = profile.sceneDurationTicks + profile.spawnDelayTicks + 160
                val middle = mutableListOf<Int>()
                val fading = mutableListOf<Int>()
                repeat(finish) { tick ->
                    if (tick == 1) fixture.completePlanning()
                    val before = fixture.emissions.size
                    fixture.engine.tick() // A single detached plan must animate independently of worker refresh.
                    val sent = fixture.emissions.drop(before)
                    (sent.size <= minOf(profile.skyTracers, settings.skyPacketsPerViewer)) shouldBe true
                    val progress = fixture.currentSkyAge().toDouble() / (profile.sceneDurationTicks - 1)
                    if (progress in 0.4..0.44) middle += sent.size
                    if (progress in 0.94..0.98) fading += sent.size
                    if (tick >= finish - 40) sent.size shouldBe 0
                    for (index in before until fixture.emissions.size) {
                        val emission = fixture.emissions[index]
                        val at = fixture.locations[index]
                        emission.force shouldBe true
                        emission.count shouldBe 1
                        emission.offsets shouldBe listOf(0.0, 0.0, 0.0, 0.0)
                        profile.skyPalette.any { it.particle == emission.particle && it.data == emission.data } shouldBe true
                        val dust = emission.data as? Particle.DustOptions
                        val color = (emission.data as? org.bukkit.Color)?.asRGB() ?: dust?.color?.asRGB()
                        val to = (emission.data as? Particle.DustTransition)?.toColor?.asRGB()
                        timeline.append("$tick,${emission.particle.name},${at.x},${at.y},${at.z},${color ?: ""},${to ?: ""},${dust?.size ?: 1.0f}\n")
                    }
                    fixture.sceneRows(tick).forEach { scenes.append(it).append('\n') }
                    val at = fixture.player.location
                    observer.append("$tick,${at.x},${at.y},${at.z},${at.yaw}\n")
                }
                (fixture.emissions.size > profile.points) shouldBe true
                fixture.emissions.map { it.particle }.toSet() shouldBe profile.skyPalette.map { it.particle }.toSet()
                if (profile.shape == AuroraShape.LIGHT_KNOT) {
                    (middle.isNotEmpty() && fading.isNotEmpty()) shouldBe true
                    (fading.average() < middle.average() * 0.5) shouldBe true
                }
                System.getenv("ARCAURORA_CELESTIAL_ENGINE_DIR")?.let { directory ->
                    val target = java.nio.file.Path.of(directory, profile.id)
                    java.nio.file.Files.createDirectories(target)
                    java.nio.file.Files.writeString(target.resolve("engine-timeline.csv"), timeline)
                    java.nio.file.Files.writeString(target.resolve("observer-timeline.csv"), observer)
                    java.nio.file.Files.writeString(target.resolve("scene-timeline.csv"), scenes)
                }
            }
        }
    }

    "celestial density remains inside the shared packet budget and aggregate scene limit" {
        val base = skySettings(points = 160, shape = AuroraShape.JELLYFISH, packets = 6)
        val celestial = base.profiles.single().copy(id = "celestial-a", skyTracers = 12)
        val legacy = celestial.copy(id = "legacy", shape = AuroraShape.POINT, skyTracers = 1)
        val profiles = listOf(celestial, celestial.copy(id = "celestial-b"), legacy)
        val settings = base.copy(profiles = profiles, nativeBudgetMicros = Int.MAX_VALUE,
            skyField = base.skyField.copy(maxScenes = 4, maxPerProfile = 4, maxCelestialScenes = 1))
        withEngine(settings) { fixture ->
            fixture.loadChunks(8)
            fixture.event = profiles
            repeat(100) { tick ->
                if (fixture.queued.isNotEmpty()) fixture.completePlanning()
                val before = fixture.emissions.size
                fixture.engine.tick()
                (fixture.emissions.size - before <= 6) shouldBe true
                val rows = fixture.sceneRows(tick)
                (rows.size <= 4) shouldBe true
                (rows.count { it.split(',')[2].startsWith("celestial-") } <= 1) shouldBe true
            }
            val rows = fixture.sceneRows(100)
            rows.size shouldBe 4
            rows.count { it.split(',')[2].startsWith("celestial-") } shouldBe 1
            fixture.emissions.isNotEmpty() shouldBe true
        }
    }

    "celestial admission rejects terrain reached only by the later swept depth and roll poses" {
        val base = skySettings(points = 96, shape = AuroraShape.JELLYFISH, packets = 4)
        val profile = base.profiles.single().copy(shapeSize = 8.0, skyTracers = 4,
            minDistance = 20.0, verticalMin = 32.0, verticalMax = 32.0,
            particle = Particle.SOUL_FIRE_FLAME, particleData = null)
        withEngine(base.copy(profiles = listOf(profile), nativeBudgetMicros = Int.MAX_VALUE)) { fixture ->
            fixture.loadChunks(8)
            fixture.event = listOf(profile)
            fixture.capture()
            fixture.completePlanning()
            fixture.obstructLaterCelestialFootprint()
            repeat(120) { fixture.engine.tick() }
            fixture.emissions.size shouldBe 0
        }
    }

    "celestial typed slots survive a one-packet cap and stop on ping event loss and culling" {
        val base = skySettings(points = 32, shape = AuroraShape.JELLYFISH, packets = 1)
        val dust = Particle.DustOptions(org.bukkit.Color.fromRGB(0x9988FF), 1.0f)
        val profile = base.profiles.single().copy(particle = Particle.DUST, particleData = dust, skyTracers = 4,
            skyPalette = listOf(AuroraParticleStyle(Particle.SOUL_FIRE_FLAME, null), AuroraParticleStyle(Particle.DUST, dust)))
        val settings = base.copy(profiles = listOf(profile), nativeBudgetMicros = Int.MAX_VALUE)
        withEngine(settings) { fixture ->
            fixture.event = settings.profiles
            repeat(110) { tick ->
                if (tick == 1) fixture.completePlanning()
                val before = fixture.emissions.size
                fixture.engine.tick()
                (fixture.emissions.size - before <= 1) shouldBe true
            }
            fixture.emissions.map { it.particle }.toSet() shouldBe setOf(Particle.DUST, Particle.SOUL_FIRE_FLAME)
            fixture.emissions.all { if (it.particle == Particle.DUST) it.data === dust else it.data == null } shouldBe true
            val before = fixture.emissions.size
            fixture.currentPing = 251
            repeat(5) { fixture.engine.tick() }
            fixture.emissions.size shouldBe before
            fixture.currentPing = 50
            fixture.player.teleport(Location(fixture.player.world, 200.0, 80.0, 200.0)) shouldBe true
            repeat(5) { fixture.engine.tick() }
            fixture.emissions.size shouldBe before
            fixture.player.teleport(Location(fixture.player.world, 0.5, 80.0, 0.5)) shouldBe true
            repeat(5) { fixture.engine.tick() }
            fixture.emissions.size shouldBe before // Culled figure cannot resume a partial pose.
            fixture.event = null
            repeat(5) { fixture.engine.tick() }
            fixture.emissions.size shouldBe before
        }
    }

    "custom outlines grow through two heads revisit every held point and expire without a backlog" {
        val bundled = AuroraConfig.parse(YamlConfiguration().apply {
            loadFromString(checkNotNull(javaClass.classLoader.getResourceAsStream("config.yml")).bufferedReader().use { it.readText() })
        })
        // Keep these historical shape contracts independently of the currently selected night palette.
        val crystal = bundled.eventPresets.getValue("treasure-hunt").single { it.id == "sky_crystal" }
            .copy(sceneDurationTicks = 360, spawnDelayTicks = 55)
        val profiles = listOf(crystal,
            crystal.copy(id = "sky_star", shape = AuroraShape.STAR, shapeSize = 5.5, points = 120,
                sceneDurationTicks = 340, spawnDelayTicks = 75),
            bundled.eventPresets.getValue("treasure-hunt").single { it.id == "sky_meteor" }
                .copy(particle = Particle.FIREWORK, sceneDurationTicks = 600, spawnDelayTicks = 160))
        for (profile in profiles) {
            val id = profile.id
            val settings = bundled.copy(nativeBudgetMicros = 10000,
                skyField = bundled.skyField.copy(maxScenes = 1, maxPerProfile = 1))
            withEngine(settings, highSky = true) { fixture ->
                fixture.loadChunks(8)
                fixture.event = listOf(profile)
                val timeline = StringBuilder("tick,particle,x,y,z\n")
                val observer = StringBuilder("tick,x,y,z,yaw\n")
                val scenes = StringBuilder("tick,id,profile,particle,cell_x,cell_z,epoch,x,y,z,starts_at,culled,rejected\n")
                val heldIndices = mutableSetOf<Int>()
                var firstEmissionCount = 0
                val emissionTicks = mutableSetOf<Int>()
                repeat(500) { tick ->
                    if (tick == 1) fixture.completePlanning()
                    val before = fixture.locations.size
                    fixture.engine.tick() // Only the first worker completes: the retained outline must pace itself.
                    val sent = fixture.locations.drop(before)
                    if (sent.isNotEmpty()) emissionTicks += tick
                    (sent.size <= 6) shouldBe true
                    if (sent.isNotEmpty() && firstEmissionCount == 0) firstEmissionCount = sent.size
                    val expected = fixture.currentScenePoints()
                    if (profile.skyRefreshTicks > 0 && tick in 180..227) for (at in sent) {
                        val index = expected.indices.minBy { expected[it].distanceSquared(at) }
                        (expected[index].distanceSquared(at) < 1e-18) shouldBe true
                        // The final closed-path sample shares the first point's position.
                        heldIndices += if (index == expected.lastIndex) 0 else index
                    }
                    if (tick >= 470) sent.size shouldBe 0
                    for (index in before until fixture.locations.size) {
                        val at = fixture.locations[index]
                        timeline.append("$tick,${fixture.emissions[index].particle.name},${at.x},${at.y},${at.z}\n")
                    }
                    fixture.sceneRows(tick).forEach { scenes.append(it).append('\n') }
                    val at = fixture.player.location
                    observer.append("$tick,${at.x},${at.y},${at.z},${at.yaw}\n")
                }
                firstEmissionCount shouldBe profile.skyTracers
                if (profile.skyRefreshTicks > 0) heldIndices.size shouldBe profile.points - 1
                else {
                    fixture.locations.size shouldBe 80
                    emissionTicks.size shouldBe 20
                    emissionTicks.max() - emissionTicks.min() shouldBe 19
                }
                System.getenv("ARCAURORA_CUSTOM_PREVIEW_DIR")?.let { directory ->
                    val target = java.nio.file.Path.of(directory, id)
                    java.nio.file.Files.createDirectories(target)
                    java.nio.file.Files.writeString(target.resolve("engine-timeline.csv"), timeline)
                    java.nio.file.Files.writeString(target.resolve("observer-timeline.csv"), observer)
                    java.nio.file.Files.writeString(target.resolve("scene-timeline.csv"), scenes)
                }
            }
        }
    }

    "chamber tracks submit their ordered heads once and expire after one finite cycle" {
        val bundled = AuroraConfig.parse(YamlConfiguration().apply {
            loadFromString(checkNotNull(javaClass.classLoader.getResourceAsStream("config.yml")).bufferedReader().use { it.readText() })
        })
        for (profile in bundled.eventPresets.getValue("treasure-hunt").filter { it.shape.isTrack }) {
            // This tests cursor pacing, not wall-clock speed on the host running the test.
            val settings = bundled.copy(nativeBudgetMicros = Int.MAX_VALUE,
                skyField = bundled.skyField.copy(maxScenes = 1, maxPerProfile = 1))
            withEngine(settings, highSky = true) { fixture ->
                fixture.loadChunks(8)
                fixture.event = listOf(profile)
                val timeline = StringBuilder("tick,particle,x,y,z\n")
                val observer = StringBuilder("tick,x,y,z,yaw\n")
                val scenes = StringBuilder("tick,id,profile,particle,cell_x,cell_z,epoch,x,y,z,starts_at,culled,rejected\n")
                val emissionTicks = mutableListOf<Int>()
                var expected = emptyList<Location>()
                repeat(260) { tick ->
                    if (tick == 1) fixture.completePlanning()
                    val before = fixture.locations.size
                    fixture.engine.tick() // The same retained scene keeps pacing without another worker completion.
                    val sent = fixture.locations.drop(before)
                    (sent.size <= profile.skyTracers) shouldBe true
                    if (sent.isNotEmpty()) {
                        emissionTicks += tick
                        if (expected.isEmpty()) expected = fixture.currentScenePoints()
                    }
                    for (index in before until fixture.locations.size) {
                        val at = fixture.locations[index]
                        (at.distanceSquared(expected[index]) < 1e-18) shouldBe true
                        fixture.emissions[index].particle shouldBe
                            (profile.skyHeadParticles.getOrNull(index % 2) ?: profile.particle)
                        fixture.emissions[index].data shouldBe null
                        timeline.append("$tick,${fixture.emissions[index].particle.name},${at.x},${at.y},${at.z}\n")
                    }
                    fixture.sceneRows(tick).forEach { scenes.append(it).append('\n') }
                    val at = fixture.player.location
                    observer.append("$tick,${at.x},${at.y},${at.z},${at.yaw}\n")
                }
                fixture.locations.size shouldBe profile.points
                emissionTicks.size shouldBe (profile.points + profile.skyTracers - 1) / profile.skyTracers
                emissionTicks.zipWithNext().all { (a, b) -> b - a == profile.updateTicks } shouldBe true
                System.getenv("ARCAURORA_TRACK_PREVIEW_DIR")?.let { directory ->
                    val target = java.nio.file.Path.of(directory, profile.id)
                    java.nio.file.Files.createDirectories(target)
                    java.nio.file.Files.writeString(target.resolve("engine-timeline.csv"), timeline)
                    java.nio.file.Files.writeString(target.resolve("observer-timeline.csv"), observer)
                    java.nio.file.Files.writeString(target.resolve("scene-timeline.csv"), scenes)
                }
            }
        }
    }

    "flyby keeps head colours under a one-point cap and leaves default payloads intact" {
        val dust = Particle.DustOptions(org.bukkit.Color.fromRGB(0xFF8040), 0.5f)
        for (palette in listOf(emptyList(), listOf(Particle.SOUL_FIRE_FLAME, Particle.FLAME))) {
            val original = skySettings(points = 24, shape = AuroraShape.TRACK_FLYBY, packets = 1)
            val profile = original.profiles.single().copy(particle = Particle.DUST, particleData = dust,
                skyTracers = 4, skyHeadParticles = palette)
            val settings = original.copy(nativeBudgetMicros = Int.MAX_VALUE, profiles = listOf(profile))
            withEngine(settings) { fixture ->
                fixture.event = settings.profiles
                repeat(50) { tick ->
                    if (tick == 1) fixture.completePlanning()
                    val before = fixture.emissions.size
                    fixture.engine.tick()
                    (fixture.emissions.size - before <= 1) shouldBe true
                }
                fixture.emissions.size shouldBe 24
                fixture.emissions.forEachIndexed { index, sent ->
                    sent.particle shouldBe (palette.getOrNull(index % 2) ?: Particle.DUST)
                    sent.data shouldBe if (palette.isEmpty()) dust else null
                }
            }
        }
    }

    "flyby terrain admission covers the highest fall and largest padding in its palette" {
        for (palette in listOf(emptyList(), listOf(Particle.FLAME, Particle.FIREWORK))) {
            val original = skySettings(points = 24, shape = AuroraShape.TRACK_FLYBY, packets = 4)
            val profile = original.profiles.single().copy(particle = Particle.FLAME, shapeSize = 0.1,
                verticalMin = 3.4, verticalMax = 3.4, skyTracers = 4, skyHeadParticles = palette)
            withEngine(original.copy(nativeBudgetMicros = Int.MAX_VALUE, profiles = listOf(profile)), highSky = true) { fixture ->
                fixture.event = listOf(profile)
                repeat(50) { tick ->
                    if (tick == 1) fixture.completePlanning()
                    fixture.engine.tick()
                }
                fixture.emissions.size shouldBe if (palette.isEmpty()) 24 else 0
            }
        }
    }

    "held cube refreshes revealed points after birth and stops replenishing before natural exit" {
        val settings = skySettings(points = 192, shape = AuroraShape.CUBE, packets = 12).let { original ->
            original.copy(profiles = original.profiles.map { it.copy(shapeSize = 6.0, verticalMin = 20.0,
                verticalMax = 20.0, skyTracers = 3, particle = Particle.FIREWORK, skyRefreshTicks = 24, sceneDurationTicks = 320) })
        }
        withEngine(settings) { fixture ->
            fixture.event = settings.profiles
            fixture.capture()
            fixture.completePlanning()
            val perTick = List(400) {
                val before = fixture.locations.size
                fixture.engine.tick() // Hold later worker work: pacing/refresh must not depend on it.
                fixture.locations.size - before
            }
            perTick.all { it in 0..11 } shouldBe true
            (perTick.take(120).sum() > 192) shouldBe true
            (perTick.slice(160..240).sum() >= 300) shouldBe true // Full contour sustained at 8..12 seconds.
            perTick.takeLast(40).all { it == 0 } shouldBe true
        }
    }

    "the minimum held scene duration supports both a proportional exit and no staged exit" {
        for (exitTicks in listOf(0, 40)) {
            val settings = skySettings(points = 12, shape = AuroraShape.LINE, packets = 4).let { original ->
                original.copy(profiles = original.profiles.map { it.copy(skyRefreshTicks = 12, sceneDurationTicks = 40,
                    skyOptions = it.skyOptions.copy(exitTicks = exitTicks)) })
            }
            withEngine(settings) { fixture ->
                fixture.event = settings.profiles
                fixture.capture()
                fixture.completePlanning()
                repeat(50) { fixture.engine.tick() }
                (fixture.locations.size > 12) shouldBe true
            }
        }
    }

    "a dropped advancing wave point is repaired next visit without keeping its older tail alive" {
        val settings = skySettings(points = 96, shape = AuroraShape.WAVE, packets = 12).let { original ->
            original.copy(profiles = original.profiles.map { it.copy(shapeSize = 6.0, verticalMin = 20.0,
                verticalMax = 20.0, skyRefreshTicks = 0, sceneDurationTicks = 160) })
        }
        withEngine(settings) { fixture ->
            fixture.event = settings.profiles
            fixture.capture()
            fixture.completePlanning()
            repeat(40) { fixture.engine.tick() }
            fixture.dropNextEmission = true
            fixture.engine.tick()
            val missing = checkNotNull(fixture.droppedEmission)
            val before = fixture.locations.size
            fixture.engine.tick()
            fixture.locations.drop(before).any { it == missing } shouldBe true
            repeat(180) { fixture.engine.tick() }
            fixture.locations.groupingBy { Triple(it.x, it.y, it.z) }.eachCount().values.all { it <= 2 } shouldBe true
            (fixture.locations.size <= 192) shouldBe true
            val stopped = fixture.locations.size
            repeat(80) { fixture.engine.tick() }
            fixture.locations.size shouldBe stopped // No whole-wave hold or old-tail refresh after the head exits.
        }
    }

    "a roof above otherwise free spawn centres rejects the whole sky candidate before its first point" {
        withEngine(skySettings(points = 48, shape = AuroraShape.WAVE)) { fixture ->
            for (x in 4..12) for (z in 4..12) {
                if (x != 8 || z != 8) fixture.player.world.getBlockAt(x, 94, z).type = Material.STONE
            }
            fixture.event = fixture.settings.profiles
            fixture.capture(); fixture.completePlanning()
            repeat(40) { fixture.engine.tick() }
            fixture.locations shouldBe emptyList()
        }
    }

    "new terrain retires an admitted figure and any replacement clears a different footprint" {
        val settings = skySettings(points = 24, packets = 8).let { original -> original.copy(profiles =
            original.profiles.map { it.copy(skyRefreshTicks = 12, sceneDurationTicks = 240) }) }
        withEngine(settings) { fixture ->
            fixture.event = settings.profiles
            fixture.pass()
            val before = fixture.locations.size
            (before > 0) shouldBe true
            val original = fixture.locations.last().clone()
            fixture.roof(original.blockY)
            repeat(30) {
                if (fixture.queued.isNotEmpty()) fixture.completePlanning()
                fixture.engine.tick()
            }
            fixture.locations.drop(before).none { it.distance(original) < 4.0 } shouldBe true
        }
    }

    "stationary high sky anchors are not mistaken for viewer movement and restarted each refresh" {
        val settings = skySettings(points = 1).let { original -> original.copy(profiles = original.profiles.map {
            it.copy(verticalMin = 64.0, verticalMax = 64.0, spawnDelayTicks = 0)
        }) }
        withEngine(settings, highSky = true) { fixture ->
            fixture.event = settings.profiles
            val originY = fixture.player.world.maxHeight - 66.0
            fixture.player.teleport(fixture.player.location.apply { y = originY }) shouldBe true
            repeat(24) {
                if (fixture.queued.isNotEmpty()) fixture.completePlanning()
                fixture.engine.tick()
            }
            fixture.locations.size shouldBe 1
            fixture.locations.single().y shouldBe fixture.player.world.getHighestBlockYAt(8, 8, org.bukkit.HeightMap.WORLD_SURFACE) + 64.0
        }
    }

    "the paper flotilla follows rain and water below a bridge while regular biome ambience continues" {
        val base = skySettings(points = 64, shape = AuroraShape.PAPER_FLOTILLA, packets = 16)
        val flotilla = base.profiles.single().copy(priority = 100, weather = AuroraWeather.RAIN, radius = 13.0,
            verticalMin = 0.0, verticalMax = 0.0, shapeSize = 0.5, skyTracers = 12)
        val ambient = engineSettings().profiles.single()
        val settings = base.copy(profiles = listOf(flotilla, ambient), nativeBudgetMicros = Int.MAX_VALUE)
        withEngine(settings) { fixture ->
            fixture.permission(true)
            val world = fixture.player.world
            world.setStorm(true)
            fixture.advance(25)
            fixture.emissions.isNotEmpty() shouldBe true
            fixture.emissions.none { it.force } shouldBe true

            world.setStorm(false)
            for (x in -12..12) for (z in -12..12) world.getBlockAt(x, 74, z).type = Material.WATER
            fixture.roof(78)
            fixture.advance(20)
            fixture.emissions.none { it.force } shouldBe true

            world.setStorm(true)
            val before = fixture.emissions.size
            fixture.advance(60)
            val wet = fixture.locations.filterIndexed { index, _ -> index >= before && fixture.emissions[index].force }
            wet.isNotEmpty() shouldBe true
            wet.all { it.y >= 74 + 8.0 / 9.0 } shouldBe true
            wet.any { it.blockY == 74 } shouldBe true // Above the water mesh, inside the water block coordinate.
            fixture.emissions.drop(before).any { !it.force } shouldBe true

            val obstructed = fixture.emissions.size
            fixture.roof(75)
            fixture.advance(30)
            fixture.emissions.drop(obstructed).none { it.force } shouldBe true
        }
    }

    "ordinary retained sky stops when the current viewer biome no longer selects its profile" {
        val settings = skySettings(points = 24).let { original -> original.copy(profiles =
            original.profiles.map { it.copy(biomes = listOf("minecraft:plains")) }) }
        withEngine(settings) { fixture ->
            fixture.permission(true)
            fixture.player.location.block.biome = org.bukkit.block.Biome.PLAINS
            fixture.pass()
            repeat(6) { if (fixture.locations.isEmpty()) fixture.engine.tick() }
            fixture.locations.size shouldBe 1
            fixture.player.location.block.biome = org.bukkit.block.Biome.DESERT
            repeat(4) { fixture.engine.tick() }
            fixture.locations.size shouldBe 1
        }
    }

    "retained sky paths recheck ping lease generation and quit before each native attempt" {
        val settings = skySettings(points = 24).copy(nativeBudgetMicros = Int.MAX_VALUE)
        withEngine(settings) { fixture ->
            fixture.event = settings.profiles
            fixture.pass()
            fixture.locations.size shouldBe 1
            fixture.currentPing = 251
            fixture.engine.tick()
            fixture.locations.size shouldBe 1
            fixture.currentPing = 50
            fixture.event = null
            repeat(3) { fixture.engine.tick() }
            fixture.locations.size shouldBe 1
            fixture.event = settings.profiles.map { it.copy() } // Equal values are not the same event generation.
            fixture.engine.tick()
            fixture.locations.size shouldBe 1
            fixture.engine.quit(fixture.player.uniqueId)
            fixture.engine.tick()
            fixture.locations.size shouldBe 1
            verify(exactly = 1) { fixture.emitter.close() }
        }
    }

})

private fun withEngine(settings: AuroraSettings = engineSettings(), highSky: Boolean = false,
    checkSight: Boolean = false, block: (EngineFixture) -> Unit) {
    failOnUnsupportedMockBukkitOperation {
        MockBukkitTestRuntime.open().use { paper ->
            EngineFixture(paper, settings, highSky, checkSight).use(block)
        }
    }
}

private class EngineFixture(
    val paper: MockBukkitTestRuntime, val settings: AuroraSettings, highSky: Boolean, checkSight: Boolean,
) : AutoCloseable {
    private val mainThread = Thread.currentThread()
    private val plugin = paper.createSimplePlugin("ArcAuroraEngineTest")
    private val world = EngineWorld(highSky).also { it.name = "ambient"; paper.server.addWorld(it) }
    val player = EnginePlayer(paper.server)
    var currentPing: Int
        get() = player.observedPing
        set(value) { player.observedPing = value }
    var event: List<AuroraProfile>? = null
    var preview: List<AuroraProfile>? = null
    var dropNextEmission = false
    var droppedEmission: Location? = null
    val locations = mutableListOf<Location>()
    val emissions = mutableListOf<ObservedEmission>()
    val blockedShowcases = mutableListOf<java.util.UUID>()
    val showcaseAudiences = mutableMapOf<UUID, Set<UUID>>()
    val queued = ArrayDeque<Runnable>()
    val emitter = mockk<PaperViewerParticles>(relaxed = true)
    val lanterns = mockk<AuroraLanternDisplays>(relaxed = true)
    val modelUpdates = mutableListOf<ObservedLantern>()
    val activeModels = mutableMapOf<Any, ObservedLantern>()
    val retiredModels = mutableListOf<ObservedLantern>()
    var modelClose = CompletableFuture.completedFuture<Void>(null)
    private val scheduler = mockk<TaskScheduler>()
    private val scope = LifecycleTaskScope(scheduler)
    private val attachment = player.addAttachment(plugin, settings.permission, false)
    val engine = AuroraEngine(plugin, scope, settings, { if (it == player.world.uid) event else null }, { emitter },
        { if (it == player.uniqueId) preview else null }, { lanterns }, onShowcaseBlocked = { blockedShowcases += it.uniqueId },
        // Geometry/cadence oracles observe every authored point independently of the camera.
        viewDetail = if (checkSight) AuroraSkyView::detail else { _, _ -> VisualDetail.FULL })

    init {
        every { lanterns.update(any(), any(), any(), any(), any(), any(), any()) } answers {
            requireMain()
            val model = arg<AuroraSkyModel>(2)
            val progress = arg<Double>(4)
            val centers = arg<List<Location>>(3)
            observeModel(ObservedLantern(arg(0), centers.map { it.clone() }, arg<Player>(1).uniqueId,
                centers.indices.map { AuroraLanternMotion.displayPose(it, progress, arg(5), model.scale, model.pivot).scale },
                centers.indices, progress))
        }
        every { lanterns.updateMiniature(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } answers {
            requireMain()
            val shape = arg<AuroraProfile>(2).shape
            val first = arg<Int>(3)
            val centers = arg<List<Location>>(4)
            val progress = arg<Double>(5)
            val indices = first until first + centers.size
            observeModel(ObservedLantern(arg(0), centers.map { it.clone() }, arg<Player>(1).uniqueId,
                indices.map { AuroraSkyMiniatures.part(shape, it, progress).scale.length() }, indices, progress))
        }
        every { lanterns.remove(any(), any()) } answers {
            requireMain()
            activeModels.remove(arg<AuroraSkyView>(1))?.let(retiredModels::add)
            Unit
        }
        every { lanterns.retain(any(), any()) } answers {
            requireMain()
            val viewer = arg<java.util.UUID>(0)
            val retained = arg<Set<Any>>(1)
            activeModels.values.filter { it.viewer == viewer && it.key !in retained }.forEach {
                activeModels.remove(it.key); retiredModels += it
            }
        }
        every { lanterns.removeViewer(any()) } answers {
            requireMain()
            val viewer = arg<java.util.UUID>(0)
            activeModels.values.filter { it.viewer == viewer }.forEach { activeModels.remove(it.key); retiredModels += it }
            showcaseAudiences.remove(viewer)
        }
        every { lanterns.setShowcaseAudience(any(), any()) } answers {
            requireMain()
            val owner = arg<UUID>(0)
            val audience = arg<Set<UUID>?>(1)
            if (audience == null) showcaseAudiences.remove(owner) else showcaseAudiences[owner] = audience.toSet()
        }
        every { lanterns.closeAsync() } answers { modelClose }
        every { scheduler.runAsync(any()) } answers {
            queued.addLast(firstArg())
            mockk<ScheduledTask>(relaxed = true)
        }
        every { emitter.emit(any<Player>(), any<Location>(), any<Particle>(), any<Int>(),
            any<Double>(), any<Double>(), any<Double>(), any<Double>(), any(), any<Boolean>()) } answers {
            requireMain()
            if (dropNextEmission) {
                dropNextEmission = false
                droppedEmission = arg<Location>(1).clone()
                return@answers Unit
            }
            locations += arg<Location>(1).clone()
            emissions += ObservedEmission(arg<Particle>(2), arg<Int>(3),
                listOf(arg<Double>(4), arg<Double>(5), arg<Double>(6), arg<Double>(7)), arg<Boolean>(9), arg<Player>(0).uniqueId,
                arg<Any?>(8))
        }
        paper.server.addPlayer(player)
        player.teleport(Location(world, 0.5, 80.0, 0.5)) shouldBe true
        for (x in -4..4) for (z in -4..4) world.loadChunk(x, z)
        world.isChunkLoaded(0, 0) shouldBe true
        world.getBlockAt(0, 80, 0).type shouldBe Material.AIR
        world.getBlockAt(0, 82, 0).isPassable shouldBe true
        // Read the native fixture once outside the bounded tick to avoid first-use class loading there.
        world.getBlockAt(0, 80, 0).biome.key.toString()
        world.getBlockAt(0, 80, 0).lightFromSky
        engine.personallyEnabled(player) shouldBe true
        player.hasPermission(settings.permission) shouldBe false
        engine.join(player)
    }

    fun joinAdditional(name: String, at: Location = player.location, admin: Boolean = false): EnginePlayer {
        val extra = EnginePlayer(paper.server, name)
        paper.server.addPlayer(extra)
        extra.addAttachment(plugin, AURORA_ADMIN_PERMISSION, admin)
        extra.teleport(at) shouldBe true
        engine.join(extra)
        return extra
    }

    private fun observeModel(observed: ObservedLantern) {
        modelUpdates += observed
        if (observed.scales.any { it > 0f }) activeModels[observed.key] = observed
        else activeModels.remove(observed.key)?.let(retiredModels::add)
    }

    /** Export the actual retained Main scene state; reflection is confined to this diagnostic fixture. */
    fun sceneRows(tick: Int): List<String> {
        fun field(target: Any, name: String): Any? = target.javaClass.getDeclaredField(name).also { it.isAccessible = true }.get(target)
        val viewers = field(engine, "viewers") as Map<*, *>
        val viewer = viewers[player.uniqueId] ?: return emptyList()
        val sky = field(viewer, "sky") ?: return emptyList()
        return (field(sky, "scenes") as List<*>).filterNotNull().map { scene ->
            val profile = field(scene, "profile") as AuroraProfile
            val cell = field(scene, "cell") as AuroraSkyCell
            val epoch = field(scene, "epoch") as Long
            val surface = field(scene, "surfaceY") as Int?
            val start = field(scene, "startsAt") as Long
            val culled = (field(scene, "culled") as java.util.concurrent.atomic.AtomicBoolean).get()
            val rejected = (field(scene, "rejected") as java.util.concurrent.atomic.AtomicBoolean).get()
            listOf(tick, "${cell.x}:${cell.z}:$epoch:${profile.id}", profile.id, profile.particle.name,
                cell.x, cell.z, epoch, field(scene, "x"), (field(scene, "y") as Double) + (surface ?: 0), field(scene, "z"),
                if (start == Long.MAX_VALUE) -1 else start, culled, rejected).joinToString(",")
        }
    }

    fun strokeCursors(): List<AuroraSkyCursor> {
        fun field(target: Any, name: String): Any? = target.javaClass.getDeclaredField(name).also { it.isAccessible = true }.get(target)
        val viewer = (field(engine, "viewers") as Map<*, *>)[player.uniqueId] ?: return emptyList()
        val sky = field(viewer, "sky") ?: return emptyList()
        return (field(sky, "scenes") as List<*>).filterNotNull().map { field(it, "cursor") as AuroraSkyCursor }
    }

    /** Current world-space path for the single-scene native-submission oracle; test-only reflection. */
    fun currentScenePoints(): List<Location> {
        fun field(target: Any, name: String): Any? = target.javaClass.getDeclaredField(name).also { it.isAccessible = true }.get(target)
        val viewer = (field(engine, "viewers") as Map<*, *>)[player.uniqueId] ?: return emptyList()
        val sky = field(viewer, "sky") ?: return emptyList()
        val scene = (field(sky, "scenes") as List<*>).firstOrNull() ?: return emptyList()
        val surface = field(scene, "surfaceY") as Int? ?: return emptyList()
        val age = (field(engine, "age") as Long) - (field(scene, "startsAt") as Long)
        if (age < 0) return emptyList()
        val motion = field(scene, "motion") as List<*>
        val shift = motion[minOf(age.toInt(), motion.lastIndex)] as AuroraOffset
        val nx = field(scene, "normalX") as Double
        val nz = field(scene, "normalZ") as Double
        return (field(scene, "path") as List<*>).map { raw ->
            val p = raw as AuroraOffset
            Location(player.world, (field(scene, "x") as Double) + (p.x + shift.x) * nz + (p.z + shift.z) * nx,
                (field(scene, "y") as Double) + surface + p.y + shift.y,
                (field(scene, "z") as Double) - (p.x + shift.x) * nx + (p.z + shift.z) * nz)
        }
    }

    fun roof(y: Int) { for (x in -12..12) for (z in -12..12) world.getBlockAt(x, y, z).type = Material.STONE }

    fun sceneStart(view: Any): Long {
        fun field(target: Any, name: String): Any? = target.javaClass.getDeclaredField(name).also { it.isAccessible = true }.get(target)
        val viewer = checkNotNull((field(engine, "viewers") as Map<*, *>)[player.uniqueId])
        val sky = checkNotNull(field(viewer, "sky"))
        val scene = (field(sky, "scenes") as List<*>).filterNotNull().single { field(it, "view") === view }
        return field(scene, "startsAt") as Long
    }

    fun currentSkyAge(): Long {
        fun field(target: Any, name: String): Any? = target.javaClass.getDeclaredField(name).also { it.isAccessible = true }.get(target)
        val viewer = (field(engine, "viewers") as Map<*, *>)[player.uniqueId] ?: return -1
        val sky = field(viewer, "sky") ?: return -1
        val scene = (field(sky, "scenes") as List<*>).firstOrNull() ?: return -1
        val start = field(scene, "startsAt") as Long
        return if (start == Long.MAX_VALUE) -1 else (field(engine, "age") as Long) - start
    }

    /** Put a roof above a future pose, beyond every first-pose horizontal sample. */
    fun obstructLaterCelestialFootprint() {
        fun field(target: Any, name: String): Any? = target.javaClass.getDeclaredField(name).also { it.isAccessible = true }.get(target)
        val viewer = checkNotNull((field(engine, "viewers") as Map<*, *>)[player.uniqueId])
        val scene = (field(viewer, "skyScenes") as Map<*, *>).values.first()!!
        val nx = field(scene, "normalX") as Double
        val nz = field(scene, "normalZ") as Double
        val x = field(scene, "x") as Double
        val z = field(scene, "z") as Double
        val path = (field(scene, "path") as List<*>).map { it as AuroraOffset }
        val xs = path.map { x + it.x * nz + it.z * nx }
        val zs = path.map { z - it.x * nx + it.z * nz }
        val minX = kotlin.math.floor(xs.min() - 0.5).toInt()
        val maxX = kotlin.math.floor(xs.max() + 0.5).toInt()
        val minZ = kotlin.math.floor(zs.min() - 0.5).toInt()
        val maxZ = kotlin.math.floor(zs.max() + 0.5).toInt()
        val later = (field(scene, "columns") as List<*>).filterNotNull().first { column ->
            val cx = field(column, "x") as Int; val cz = field(column, "z") as Int
            cx !in minX..maxX || cz !in minZ..maxZ
        }
        val cx = field(later, "x") as Int; val cz = field(later, "z") as Int
        (cx != kotlin.math.floor(x).toInt() || cz != kotlin.math.floor(z).toInt()) shouldBe true
        world.getBlockAt(cx, 100, cz).type = Material.STONE
    }

    fun loadChunks(radius: Int) { for (x in -radius..radius) for (z in -radius..radius) world.loadChunk(x, z) }

    fun permission(granted: Boolean) = attachment.setPermission(settings.permission, granted)

    fun look(target: Location, away: Boolean = false) {
        val direction = target.toVector().subtract(player.eyeLocation.toVector())
        if (away) direction.multiply(-1)
        player.teleport(player.location.setDirection(direction)) shouldBe true
    }

    fun admin(granted: Boolean) = attachment.setPermission(AURORA_ADMIN_PERMISSION, granted)

    fun capture() {
        queued.size shouldBe 0
        engine.tick()
        queued.size shouldBe 1
    }

    fun waitForPlanning() {
        queued.size shouldBe 0
        repeat(settings.intervalTicks + 1) {
            engine.tick()
            if (queued.isNotEmpty()) return
        }
        error("No planning task was captured within the configured interval")
    }

    fun pass() {
        waitForPlanning()
        completePlanning()
        engine.tick()
    }

    fun advance(ticks: Int) {
        repeat(ticks) {
            if (queued.isNotEmpty()) completePlanning()
            engine.tick()
        }
    }

    /** Only the captured Runnable runs on the worker; Paper capture/delivery stays on this test thread. */
    fun completePlanning() {
        val work = queued.removeFirst()
        CompletableFuture.runAsync { work.run() }.get(5, TimeUnit.SECONDS)
    }

    override fun close() {
        engine.close()
        scope.close()
        clearMocks(emitter, lanterns, scheduler)
    }

    private fun requireMain() {
        check(Thread.currentThread() === mainThread) { "Native viewer access or emission escaped the main test thread" }
    }
}

internal class EngineWorld(highSky: Boolean) : org.mockbukkit.mockbukkit.world.WorldMock(
    Material.DIRT, 0, if (highSky) 192 else 128, if (highSky) 64 else 5,
) {
    var flatHeightMapY: Int? = null
    var rays = 0
    var wall = false

    // Pinned MockBukkit lacks Paper's filtered block ray. Simulate a solid wall in the first half block.
    override fun rayTraceBlocks(start: io.papermc.paper.math.Position, direction: Vector, maxDistance: Double,
        fluidCollisionMode: FluidCollisionMode, ignorePassableBlocks: Boolean,
        canCollide: java.util.function.Predicate<in org.bukkit.block.Block>?): RayTraceResult? {
        rays++
        return if (!wall || maxDistance < 0.5) null else
            RayTraceResult(start.toLocation(this).toVector().add(direction.clone().normalize().multiply(0.5)))
    }

    override fun getHighestBlockYAt(x: Int, z: Int, heightMap: HeightMap): Int =
        flatHeightMapY ?: super.getHighestBlockYAt(x, z, heightMap)

    override fun getUID(): java.util.UUID = java.util.UUID.fromString("00000000-0000-0000-0000-000000000001")
}

private data class ObservedEmission(val particle: Particle, val count: Int, val offsets: List<Double>, val force: Boolean,
    val viewer: java.util.UUID, val data: Any?)

private data class ObservedLantern(val key: Any, val centers: List<Location>, val viewer: java.util.UUID, val scales: List<Float>,
    val indices: IntRange, val progress: Double)

/** Override the one controlled observation without spying on MockBukkit's inherited entity methods. */
internal class EnginePlayer(server: ServerMock, name: String = "AuroraViewer") : PlayerMock(server, name) {
    private val mainThread = Thread.currentThread()
    var observedPing = 50
    override fun isChunkSent(chunkKey: Long) = true

    override fun getPing(): Int {
        check(Thread.currentThread() === mainThread) { "Ping was read outside the main test thread" }
        return observedPing
    }
}

private fun engineSettings(points: Int = 1): AuroraSettings = AuroraConfig.parse(YamlConfiguration().apply {
    loadFromString("""
        interval-ticks: 1
        viewers-per-tick: 1
        attempts-per-viewer: 1
        packets-per-viewer: 1
        native-budget-micros: 10000
        ping:
          window-samples: 3
          sample-interval-ticks: 1
        profiles:
          ambient:
            particle: minecraft:end_rod
            biomes: ['*']
            worlds: ['*']
            radius: 4
            min-distance: 2
            vertical-min: 2
            vertical-max: 2
            shape: POINT
            points: $points
    """.trimIndent())
})

private fun skySettings(points: Int = 1, shape: AuroraShape = AuroraShape.POINT, packets: Int = 1): AuroraSettings =
    engineSettings().let { original ->
        original.copy(intervalTicks = 10, packetsPerViewer = packets, skyPacketsPerViewer = packets,
            skyField = AuroraSkyFieldSettings(cellSize = 16.0, jitter = 0.0, viewDistance = 48.0, maxScenes = 1, maxPerProfile = 1), profiles = original.profiles.map { it.copy(
            skyScene = true, sceneDurationTicks = 240, motionPeriodTicks = 400, updateTicks = 1, spawnDelayTicks = 0,
            radius = 64.0, minDistance = 2.0, verticalMin = 10.0, verticalMax = 10.0,
            shape = shape, shapeSize = 2.0, points = points, count = 1, offsetX = 0.0, offsetY = 0.0, offsetZ = 0.0, speed = 0.0,
        ) })
    }

private fun showcaseSettings(): AuroraSettings {
    val base = skySettings(points = 64)
    val shapes = listOf(
        AuroraShape.SKY_STITCH, AuroraShape.AURORA_CURTAIN,
        AuroraShape.INVISIBLE_HARE, AuroraShape.PAPER_FLOTILLA, AuroraShape.TUMBLEWEED,
    )
    val profiles = shapes.mapIndexed { index, shape ->
        base.profiles.single().copy(id = shape.name.lowercase(), shape = shape, count = index + 1,
            skyTracers = 12, sceneDurationTicks = 80, weather = AuroraWeather.THUNDER, worlds = listOf("different"))
    }
    return base.copy(viewersPerTick = 2, profiles = profiles.drop(2),
        eventPresets = mapOf("treasure-hunt" to profiles.take(2)),
        skyField = base.skyField.copy(viewDistance = 16.0, cullHysteresis = 0.0, maxCelestialScenes = 1))
}
