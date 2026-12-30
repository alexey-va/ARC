package ru.arc.hooks.citizens

import io.kotest.core.spec.style.StringSpec
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import io.mockk.verifyOrder
import net.citizensnpcs.api.CitizensAPI
import net.citizensnpcs.api.event.NPCSpawnEvent
import net.citizensnpcs.api.npc.MetadataStore
import net.citizensnpcs.api.npc.NPC
import net.citizensnpcs.api.npc.NPCRegistry
import net.citizensnpcs.trait.HologramTrait
import net.citizensnpcs.trait.text.Text
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.ComponentIteratorType
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.Entity
import org.bukkit.entity.TextDisplay
import ru.arc.config.ConfigManager
import ru.arc.core.TestTaskScheduler
import java.nio.file.Files
import java.util.UUID
import java.util.function.Consumer

class ArcNpcHologramServiceTest : StringSpec({
    "repeated reconciliation must not remove a reattached empty Citizens trait" {
        mockkStatic(CitizensAPI::class)
        try {
            val registry = mockk<NPCRegistry>()
            val npc = mockk<NPC>(relaxed = true)
            val data = mockk<MetadataStore>(relaxed = true)
            val trait = mockk<HologramTrait>(relaxed = true)
            every { CitizensAPI.getNPCRegistry() } returns registry
            every { registry.iterator() } answers { mutableListOf(npc).iterator() }
            every { npc.id } returns 12
            every { npc.uniqueId } returns UUID.fromString("00000000-0000-0000-0000-000000000012")
            every { npc.rawName } returns "Эдгар"
            every { npc.isSpawned } returns false
            every { npc.entity } returns null
            every { npc.data() } returns data
            every { data.get<Any>(NPC.Metadata.NAMEPLATE_VISIBLE, true) } returns false
            every { data.get<String>("arc_npc_hologram_backup_v1", "") } returns ""
            every { npc.getTraitNullable(Text::class.java) } returns null
            every { npc.getTraitNullable(HologramTrait::class.java) } returns trait
            every { trait.hologramRenderers } returns emptyList()
            every { trait.nameRenderer } returns null
            every { trait.lines } returns emptyList()
            every { trait.lineHeight } returns 0.25
            every { trait.viewRange } returns -1
            val store = mockk<NpcPresentationStore>(relaxed = true)
            every { store.load() } returns emptyMap()
            val service = ArcNpcHologramService(hologramConfig(), store, mockk(relaxed = true))

            repeat(100) { service.reconcileAll() }

            verify(exactly = 0) { npc.removeTrait(HologramTrait::class.java) }
            verify(exactly = 1) { store.save(any()) }
        } finally {
            unmockkStatic(CitizensAPI::class)
        }
    }

    "native text is saved before it is hidden and cleared, then survives repeated reconciliation" {
        withHologram(listOf("Мастер", "§6Эдгар")) { f ->
            f.service.reconcileAll()
            f.records.getValue(f.uuid).presentation.let {
                it.name shouldBe "§6Эдгар"
                it.nameVisible shouldBe true
                it.lines shouldBe listOf("Мастер")
            }
            verifyOrder {
                f.store.save(any())
                f.data.setPersistent(NPC.Metadata.NAMEPLATE_VISIBLE, false)
                f.trait.clear()
            }
            repeat(100) { f.service.reconcileAll() }
            f.service.summary(f.npc)?.get("lines") shouldBe listOf("Мастер")
            verify(exactly = 1) { f.trait.clear() }
            verify(exactly = 1) { f.store.save(any()) }
        }
    }

    "failed durable migration leaves native content untouched" {
        withHologram(listOf("Мастер")) { f ->
            every { f.store.save(any()) } throws IllegalStateException("disk unavailable")
            shouldThrow<IllegalStateException> { f.service.reconcileAll() }
            verify(exactly = 0) { f.data.setPersistent(NPC.Metadata.NAMEPLATE_VISIBLE, any()) }
            verify(exactly = 0) { f.trait.clear() }
            verify(exactly = 0) { f.npc.removeTrait(HologramTrait::class.java) }
        }
    }

    "legacy backup wins over an empty native trait" {
        val backup = """{"hadHologram":true,"hologramLines":["Подмастерье","§6Эдгар"],"lineHeight":0.3,"viewRange":32,"nameplateValue":"false","speechBubbles":true,"sendTextToChat":false}"""
        withHologram(legacyBackup = backup) { f ->
            f.service.reconcileAll()
            val record = f.records.getValue(f.uuid)
            record.legacyBackup shouldBe backup
            record.presentation.name shouldBe "§6Эдгар"
            record.presentation.lines shouldBe listOf("Подмастерье")
            f.service.desiredSpeechBubbles(f.npc) shouldBe true
        }
    }

    "ARC rename and an explicitly empty body survive restart without mutating the internal name" {
        withHologram(listOf("Мастер")) { f ->
            f.service.reconcileAll()
            f.service.patchName(f.npc, "§6Мастер Эдгар") shouldBe true
            f.service.clearHologram(f.npc) shouldBe true
            f.service.close()
            val restarted = ArcNpcHologramService(hologramConfig(), f.store, TestTaskScheduler())
            restarted.reconcileAll()
            restarted.desiredName(f.npc) shouldBe "§6Мастер Эдгар"
            restarted.summary(f.npc) shouldBe null
            verify(exactly = 0) { f.npc.name = any() }
            verify(exactly = 0) { f.npc.getOrAddTrait(HologramTrait::class.java) }
            verify(exactly = 0) { f.trait.addLine(any<String>()) }
        }
    }

    "temporary name hides are owner-scoped and leave persisted name and body alone" {
        val presentation = NpcPresentation(
            name = "§6Эдгар",
            nameVisible = true,
            lines = listOf("Мастер"),
        )
        var owners = emptySet<String>()
        owners = updatedTemporaryNameHideOwners(owners, "origin-workshop-sleep", true)
        owners = updatedTemporaryNameHideOwners(owners, "another-owner", true)
        npcHologramSource(presentation, owners.isNotEmpty()).let {
            it.name shouldBe null
            it.lines shouldBe presentation.lines
        }

        owners = updatedTemporaryNameHideOwners(owners, "origin-workshop-sleep", false)
        npcHologramSource(presentation, owners.isNotEmpty()).name shouldBe null
        owners = updatedTemporaryNameHideOwners(owners, "another-owner", false)
        npcHologramSource(presentation, owners.isNotEmpty()).let {
            it.name shouldBe presentation.name
            it.lines shouldBe presentation.lines
        }
    }

    "temporary name hiding does not patch the durable presentation catalog" {
        withHologram(listOf("Мастер", "§6Эдгар")) { f ->
            f.service.reconcileAll()

            f.service.setNameHiddenTemporarily(12, "origin-workshop-sleep", true) shouldBe true
            f.service.desiredNameplate(f.npc) shouldBe "true"
            f.service.setNameHiddenTemporarily(12, "origin-workshop-sleep", false) shouldBe true
            f.service.desiredNameplate(f.npc) shouldBe "true"

            verify(exactly = 1) { f.store.save(any()) }
        }
    }

    "empty stacks release their last layer once and resume immediately for speech and name changes" {
        withHologram { f ->
            val scene = DisplayScene(f)
            val name = scene.displays.single()
            f.service.setNameHiddenTemporarily(12, "sleep", true) shouldBe true
            f.scheduler.tick(10)
            verify(exactly = 1) { name.remove() }
            verify(exactly = 1) { f.npc.entity }
            f.service.debugSnapshot() shouldBe NpcHologramDebugSnapshot(1, 0, 1, 0, 0)

            f.service.showTemporaryBubble(12, listOf("Доброе утро"), 2) shouldBe true
            val bubble = scene.displays.last()
            bubble.y shouldBe 66.0
            f.scheduler.tick()
            f.service.hasTemporaryBubble(12) shouldBe false
            verify(exactly = 1) { bubble.remove() }
            verify(exactly = 2) { f.npc.entity }

            f.service.setNameHiddenTemporarily(12, "sleep", false) shouldBe true
            f.service.debugSnapshot() shouldBe NpcHologramDebugSnapshot(1, 1, 3, 0, 0)
            f.service.close()
            f.service.debugSnapshot() shouldBe NpcHologramDebugSnapshot(0, 0, 3, 0, 0)
        }
    }

    "a Citizens UUID can raise a hat wearer's name and speech without lifting other NPCs" {
        val root = Files.createTempDirectory("arc-hologram-layout")
        try {
            withHologram { f ->
                val file = Files.createDirectories(root.resolve("modules")).resolve("npc-holograms.yml")
                Files.writeString(file, """
                    layout:
                      name-offset: 0.20
                      name-offset-by-uuid:
                        ${f.uuid}: 0.60
                """.trimIndent())
                val scene = DisplayScene(f)
                val ordinary = scene.displays.single()
                ordinary.y shouldBe 66.0
                f.service.reload(ArcNpcHologramConfig.load(root))
                f.scheduler.tick()
                val raised = scene.displays.last()
                raised.y shouldBe 66.4
                f.service.showTemporaryBubble(12, listOf("Доброе утро"), 40) shouldBe true
                val bubble = scene.displays.last()
                bubble.y shouldBe raised.y + 0.26
                scene.position.y += 1.0
                f.scheduler.tick(2)
                raised.y shouldBe 67.4
                bubble.y shouldBe raised.y + 0.26

                Files.writeString(file, "layout:\n  name-offset-by-uuid:\n    ${UUID(0, 13)}: 0.60\n")
                ConfigManager.clear()
                f.service.reload(ArcNpcHologramConfig.load(root))
                f.scheduler.tick()
                scene.displays.takeLast(2).map { it.y } shouldBe listOf(67.0, 67.26)
            }
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }

    "service labels keep the role below the name, speech above it and other Citizens unchanged" {
        val root = Files.createTempDirectory("arc-service-label")
        try {
            withHologram(listOf("Подработка · ПКМ")) { f ->
                val file = Files.createDirectories(root.resolve("modules")).resolve("npc-holograms.yml")
                Files.writeString(file, """
                    layout:
                      service-label-uuids:
                        - ${f.uuid}
                        - 0-0-0-0-13
                        - malformed
                """.trimIndent())
                val config = ArcNpcHologramConfig.load(root)
                config.serviceLabelUuids shouldBe setOf(f.uuid)
                val scene = DisplayScene(f)
                scene.displays.map { it.y } shouldBe listOf(66.0, 66.26)
                verify { scene.displays.last().text(match<Component> { line ->
                    line.iterable(ComponentIteratorType.DEPTH_FIRST).none { it is TranslatableComponent }
                }) }

                f.service.reload(config)
                f.scheduler.tick()
                val (name, body) = scene.displays.takeLast(2)
                name.y shouldBe 66.26
                body.y shouldBe 66.0
                fun oneMouse(role: String) {
                    verify { body.text(match<Component> { line ->
                        val parts = line.iterable(ComponentIteratorType.DEPTH_FIRST)
                        val key = parts.filterIsInstance<TranslatableComponent>().singleOrNull()
                        parts.filterIsInstance<TextComponent>().joinToString("") { it.content() } == role &&
                            key?.key() == "arc.ui.control.rmb" && key.fallback() == "ПКМ" &&
                            (key.arguments().single().value() as TextComponent).content() == "\uE53C"
                    }) }
                }
                oneMouse("Подработка · ")
                f.service.patchHologram(f.npc, listOf("&7Кланы · &fПКМ")) shouldBe true
                oneMouse("Кланы · ")
                f.service.showTemporaryBubble(12, listOf("Обычная речь · ПКМ"), 2) shouldBe true
                name.y shouldBe 66.0
                body.y shouldBe 66.26
                verify { body.text(match<Component> { line ->
                    line.iterable(ComponentIteratorType.DEPTH_FIRST).filterIsInstance<TextComponent>()
                        .any { it.content() == "Обычная речь · ПКМ" }
                }) }
                f.scheduler.tick(2)
                name.y shouldBe 66.26
                body.y shouldBe 66.0
                for (layer in listOf(name, body)) verify(exactly = 2) { layer.teleportDuration = 0 }
                scene.position.y += 1.0
                f.scheduler.tick(2)
                name.y shouldBe 67.26
                body.y shouldBe 67.0
                for (layer in listOf(name, body)) verify(exactly = 2) { layer.teleportDuration = 2 }
                f.service.patchHologram(f.npc, listOf("&f\uE53C &eОткрыть")) shouldBe true
                oneMouse(" Открыть")
                f.service.setNameHiddenTemporarily(12, "sleep", true) shouldBe true
                verify(exactly = 1) { name.remove() }
                body.y shouldBe 67.0
                f.service.setNameHiddenTemporarily(12, "sleep", false) shouldBe true
                val restored = scene.displays.last()
                restored.y shouldBe 67.26
                f.service.patchHologram(f.npc, listOf("Мастер", "Подработка · ПКМ")) shouldBe true
                restored.y shouldBe 67.52
                f.service.clearHologram(f.npc) shouldBe true
                restored.y shouldBe 67.0
            }
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }

    "only the guide's two layers grow, keep clear of each other and use a pack-aware mouse hint" {
        val root = Files.createTempDirectory("arc-hologram-scale")
        try {
            withHologram(listOf("&f\uE53C &eВыбрать мир")) { f ->
                val file = Files.createDirectories(root.resolve("modules")).resolve("npc-holograms.yml")
                Files.writeString(file, """
                    display:
                      scale: 0.92
                      scale-by-uuid:
                        ${f.uuid}: 1.55
                        0-0-0-0-12: 0.8
                        ${UUID(0, 14)}: NaN
                        ${UUID(0, 15)}: 2.01
                        ${UUID(0, 16)}: 0.24
                """.trimIndent())
                val config = ArcNpcHologramConfig.load(root)
                config.scaleByUuid shouldBe mapOf(f.uuid to 1.55)
                val scene = DisplayScene(f)
                f.service.reload(config)
                f.scheduler.tick()
                val (name, body) = scene.displays.takeLast(2)
                name.y shouldBe 66.0
                body.y shouldBe 66.0 + 1.55 * 0.275
                for (layer in listOf(name, body)) verify(exactly = 1) {
                    layer.transformation = match { it.scale == org.joml.Vector3f(1.55f) }
                }
                verify { body.text(match<Component> { line ->
                    val key = line.iterable(ComponentIteratorType.DEPTH_FIRST).filterIsInstance<TranslatableComponent>().single()
                    key.key() == "arc.ui.control.rmb" && key.fallback() == "ПКМ"
                }) }
                f.service.reload(config.copy(scaleByUuid = mapOf(UUID(0, 13) to 1.55)))
                f.scheduler.tick()
                scene.displays.takeLast(2).map { it.y } shouldBe listOf(66.0, 66.26)
                for (layer in scene.displays.takeLast(2)) verify(exactly = 1) {
                    layer.transformation = match { it.scale == org.joml.Vector3f(0.92f) }
                }
            }
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }

    "the guide gets a pack heading with vanilla fallback even when only the font changes on reload" {
        val root = Files.createTempDirectory("arc-hologram-heading")
        try {
            withHologram(listOf("&f\uE53C &eВыбрать мир")) { f ->
                every { f.npc.rawName } returns "&6&lПроводник"
                val scene = DisplayScene(f)
                val file = Files.createDirectories(root.resolve("modules")).resolve("npc-holograms.yml")
                Files.writeString(file, """
                    display:
                      scale-by-uuid:
                        ${f.uuid}: 1.55
                      heading-scale-by-uuid:
                        ${f.uuid}: 1.12
                        ${UUID(0, 15)}: 2.01
                """.trimIndent())
                val config = ArcNpcHologramConfig.load(root)
                config.headingScaleByUuid shouldBe mapOf(f.uuid to 1.12)
                f.service.reload(config)
                f.scheduler.tick()
                val (name, body) = scene.displays.takeLast(2)
                body.y shouldBe name.y + 0.025 * 17 * 1.12
                verify {
                    name.transformation = match { it.scale == org.joml.Vector3f(1.12f) }
                    body.transformation = match { it.scale == org.joml.Vector3f(1.55f) }
                    name.text(match<Component> { line ->
                        line is TranslatableComponent && line.fallback() == "%s" &&
                            line.arguments().map { it.asComponent().font()?.asString() } == listOf(null, "arc:h2")
                    })
                }
                f.service.reload(config.copy(headingScaleByUuid = emptyMap()))
                f.scheduler.tick()
                val ordinary = scene.displays.takeLast(2).first()
                verify { ordinary.text(match<Component> { it !is TranslatableComponent && it.font() == null }) }
            }
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }

    "a bad height or abbreviated UUID cannot lift another label or suppress a valid entry" {
        val root = Files.createTempDirectory("arc-hologram-offsets")
        try {
            val jasper = UUID.fromString("f4484211-2f1f-4f93-84cc-02b496f518f7")
            val file = Files.createDirectories(root.resolve("modules")).resolve("npc-holograms.yml")
            Files.writeString(file, """
                layout:
                  name-offset-by-uuid:
                    ${jasper.toString().uppercase()}: 1.10
                    0-0-0-0-12: 1.15
                    invalid: 0.30
                    ${UUID(0, 14)}: NaN
                    ${UUID(0, 15)}: 2.01
                    ${UUID(0, 16)}: -0.01
            """.trimIndent())
            val config = ArcNpcHologramConfig.load(root)
            config.nameOffset shouldBe 0.20
            config.nameOffsetByUuid shouldBe mapOf(jasper to 1.10)
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }

    "stable layers avoid location allocations and still follow movement, invalidation and world changes" {
        withHologram(listOf("Мастер", "§6Эдгар")) { f ->
            val scene = DisplayScene(f)
            val (name, body) = scene.displays
            f.scheduler.tick(5)
            name.y shouldBe 66.0
            body.y shouldBe 66.26
            verify(exactly = 2) { scene.entity.location }
            verify(exactly = 1) { name.text(any<Component>()) }
            verify(exactly = 0) { body.teleport(any<Location>()) }

            scene.position.x += 1.0
            f.scheduler.tick(2)
            name.x shouldBe scene.position.x
            body.x shouldBe scene.position.x
            scene.position.x += 10.0
            f.scheduler.tick(2)
            verify { name.teleportDuration = 0 }
            verify { body.teleportDuration = 0 }
            every { body.isValid } returns false
            f.scheduler.tick(2)
            verify(exactly = 1) { body.remove() }
            verify(exactly = 0) { name.remove() }
            f.service.debugSnapshot() shouldBe NpcHologramDebugSnapshot(1, 2, 3, 1, 0)

            scene.position.world = scene.world()
            f.scheduler.tick(2)
            verify(exactly = 1) { name.remove() }
            scene.displays.last().world shouldBe scene.position.world
            f.service.debugSnapshot() shouldBe NpcHologramDebugSnapshot(1, 2, 5, 1, 0)
            every { f.npc.isSpawned } returns false
            f.scheduler.tick(2)
            f.service.debugSnapshot().activeLayers shouldBe 0
            every { f.npc.isSpawned } returns true
            f.scheduler.tick(2)
            f.service.debugSnapshot() shouldBe NpcHologramDebugSnapshot(1, 2, 7, 1, 0)
        }
    }

    "two immediate rejections skip one follow only, even when reconciliation also runs" {
        withHologram { f ->
            val scene = DisplayScene(f, acceptSpawns = false)
            f.scheduler.tick()
            f.service.debugSnapshot() shouldBe NpcHologramDebugSnapshot(1, 0, 2, 0, 2)
            scene.acceptSpawns = true
            f.service.reconcileAll()
            f.scheduler.tick(3)
            scene.displays.size shouldBe 2
            f.scheduler.tick()
            f.service.debugSnapshot() shouldBe NpcHologramDebugSnapshot(1, 1, 3, 0, 2)
            every { scene.displays.last().isValid } returns false
            f.scheduler.tick(2)
            f.service.debugSnapshot() shouldBe NpcHologramDebugSnapshot(1, 1, 4, 1, 2)
        }
    }

    "a rejected display that becomes valid during the delay is kept and followed immediately" {
        withHologram { f ->
            val scene = DisplayScene(f, acceptSpawns = false)
            f.scheduler.tick()
            val delayed = scene.displays.last()
            every { delayed.isValid } returns true
            scene.position.x += 1.0
            f.scheduler.tick(2)
            delayed.x shouldBe scene.position.x
            f.scheduler.tick(2)
            verify(exactly = 0) { delayed.remove() }
            f.service.debugSnapshot() shouldBe NpcHologramDebugSnapshot(1, 1, 2, 0, 2)
        }
    }

    "a change of chunk, world, content or NPC spawn immediately clears repeated failures" {
        withHologram { f ->
            val scene = DisplayScene(f, acceptSpawns = false)
            f.scheduler.tick()
            scene.position.x = -0.5
            f.scheduler.tick(2)
            scene.displays.size shouldBe 3
            f.scheduler.tick(2)
            scene.displays.size shouldBe 4
            scene.position.world = scene.world()
            f.scheduler.tick(2)
            scene.displays.size shouldBe 5
            f.scheduler.tick(2)
            f.service.patchName(f.npc, "Новое имя") shouldBe true
            scene.displays.size shouldBe 7
            f.scheduler.tick(2)
            scene.displays.size shouldBe 8
            scene.acceptSpawns = true
            f.service.onSpawn(mockk<NPCSpawnEvent> { every { npc } returns f.npc })
            f.scheduler.tick()
            f.service.debugSnapshot() shouldBe NpcHologramDebugSnapshot(1, 1, 9, 0, 8)
        }
    }

    "longer follow intervals never add a retry delay" {
        withHologram { f ->
            val scene = DisplayScene(f, acceptSpawns = false, followTicks = 3)
            f.scheduler.tick(2)
            scene.displays.size shouldBe 2
            scene.acceptSpawns = true
            f.scheduler.tick(3)
            f.service.debugSnapshot() shouldBe NpcHologramDebugSnapshot(1, 1, 3, 0, 2)
        }
    }

    "a reused numeric ID does not inherit the old UUID's presentation" {
        withHologram { f ->
            f.service.reconcileAll()
            f.service.patchName(f.npc, "Первый NPC")
            every { f.npc.uniqueId } returns UUID.randomUUID()
            every { f.npc.rawName } returns "Другой NPC"
            f.service.reconcileAll()
            f.service.desiredName(f.npc) shouldBe "Другой NPC"
            f.records.size shouldBe 2
        }
    }
})

private class HologramFixture(nativeLines: List<String>, legacyBackup: String) {
    val uuid: UUID = UUID.fromString("00000000-0000-0000-0000-000000000012")
    val registry = mockk<NPCRegistry>()
    val npc = mockk<NPC>(relaxed = true)
    val data = mockk<MetadataStore>(relaxed = true)
    val trait = mockk<HologramTrait>(relaxed = true)
    val store = mockk<NpcPresentationStore>()
    var records = emptyMap<UUID, NpcPresentationRecord>()
    val scheduler = TestTaskScheduler()
    val service: ArcNpcHologramService

    init {
        var lines = nativeLines
        var nativeNameVisible = true
        every { CitizensAPI.getNPCRegistry() } returns registry
        every { registry.iterator() } answers { mutableListOf(npc).iterator() }
        every { registry.getById(12) } returns npc
        every { npc.id } returns 12
        every { npc.uniqueId } returns uuid
        every { npc.rawName } returns "Эдгар"
        every { npc.isSpawned } returns false
        every { npc.entity } returns null
        every { npc.data() } returns data
        every { data.get<Any>(NPC.Metadata.NAMEPLATE_VISIBLE, true) } answers { nativeNameVisible }
        every { data.setPersistent(NPC.Metadata.NAMEPLATE_VISIBLE, false) } answers { nativeNameVisible = false }
        every { data.get<String>("arc_npc_hologram_backup_v1", "") } returns legacyBackup
        every { npc.getTraitNullable(Text::class.java) } returns null
        every { npc.getTraitNullable(HologramTrait::class.java) } returns trait
        every { trait.hologramRenderers } returns emptyList()
        every { trait.nameRenderer } returns null
        every { trait.lines } answers { lines }
        every { trait.clear() } answers { lines = emptyList() }
        every { trait.lineHeight } returns 0.25
        every { trait.viewRange } returns -1
        every { store.load() } answers { records }
        every { store.save(any()) } answers { records = firstArg() }
        service = ArcNpcHologramService(hologramConfig(), store, scheduler)
    }
}

private class DisplayScene(f: HologramFixture, var acceptSpawns: Boolean = true, followTicks: Long = 2) {
    val displays = mutableListOf<TextDisplay>()
    val entity = mockk<Entity>()
    val position = Location(world(), 1.0, 64.0, 1.0, 25f, 15f)

    init {
        every { f.npc.owningRegistry } returns f.registry
        every { f.npc.entity } returns entity
        every { f.npc.isSpawned } returns true
        every { entity.isValid } returns true
        every { entity.height } returns 1.8
        every { entity.world } answers { requireNotNull(position.world) }
        every { entity.x } answers { position.x }
        every { entity.y } answers { position.y }
        every { entity.z } answers { position.z }
        every { entity.location } answers { position.clone() }
        f.service.reload(hologramConfig().copy(followIntervalTicks = followTicks))
        f.scheduler.tick() // Initial reconciliation at tick 1.
    }

    fun world(): World {
        val world = mockk<World>()
        every { world.spawn(any<Location>(), eq(TextDisplay::class.java), any<Consumer<TextDisplay>>()) } answers {
            var at = firstArg<Location>().clone()
            val display = mockk<TextDisplay>(relaxed = true)
            every { display.world } returns world
            every { display.isValid } returns acceptSpawns
            every { display.x } answers { at.x }
            every { display.y } answers { at.y }
            every { display.z } answers { at.z }
            every { display.teleport(any<Location>()) } answers {
                at = firstArg<Location>().clone()
                true
            }
            thirdArg<Consumer<TextDisplay>>().accept(display)
            displays += display
            display
        }
        return world
    }
}

private fun withHologram(nativeLines: List<String> = emptyList(), legacyBackup: String = "", block: (HologramFixture) -> Unit) {
    mockkStatic(CitizensAPI::class)
    try {
        block(HologramFixture(nativeLines, legacyBackup))
    } finally {
        unmockkStatic(CitizensAPI::class)
    }
}

private fun hologramConfig() = ArcNpcHologramConfig(
    enabled = true, followIntervalTicks = 2, reconcileIntervalTicks = 40,
    teleportDurationTicks = 2, nameOffset = 0.20, bodyGap = 0.26,
    viewRange = 1f, scale = 0.92f, lineWidth = 230, backgroundAlpha = 112,
    speechDurationTicks = 100,
)
