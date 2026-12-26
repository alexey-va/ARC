@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE") // Core's headless native presenter, real history and dispatch.

package ru.arc.helpcenter

import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import io.papermc.paper.connection.PlayerGameConnection
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.entity.Player
import ru.arc.backpacks.BackpackDesign
import ru.arc.backpacks.BackpackPosition
import ru.arc.backpacks.WardrobeBackpack
import ru.arc.config.ConfigManager
import ru.arc.core.BukkitTaskScheduler
import ru.arc.core.Tasks
import ru.arc.cosmetics.CosmeticCategory
import ru.arc.cosmetics.CosmeticChange
import ru.arc.cosmetics.CosmeticEntry
import ru.arc.cosmetics.CosmeticOption
import ru.arc.cosmetics.CosmeticsCoreGateway
import ru.arc.cosmetics.CosmeticsSnapshot
import ru.arc.cosmetics.ParticlePresetChange
import ru.arc.cosmetics.ParticlePresetOption
import ru.arc.cosmetics.ParticlePresetsSnapshot
import ru.arc.cosmetics.PlayerParticlesGateway
import ru.arc.cosmetics.WardrobeCollection
import ru.arc.cosmetics.WardrobeLook
import ru.arc.cosmetics.WardrobePreferences
import ru.arc.cosmetics.WardrobeService
import ru.arc.cosmetics.WardrobeSnapshot
import ru.arc.gui.ArcMenus
import ru.arc.gui.MenuEscapeBehavior
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogRuntime
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogSessionRegistration
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture

class HelpCenterCosmeticsControllerTest : FreeSpec({
    "native categories keep locked items inspectable and refresh after the exact captured action" {
        cosmeticsJourney { f ->
            f.open()
            f.screen.id shouldBe "help.cosmetics"
            f.click("category_hat")
            f.export("hats")
            f.click("item_1")
            f.export("locked-hat")
            f.ids() shouldBe emptyList()
            f.body().contains("Ещё не открыто") shouldBe true
            f.body().contains(WardrobeCollection.hint(f.locked.id)) shouldBe true
            f.changeCalls shouldBe 0
            f.click("back")
            f.click("item_0")
            f.export("hat-card")
            f.click("change")
            f.screen.id shouldBe "help.cosmetics.item"
            f.body().contains("Предмет надет") shouldBe true
            f.changeCalls shouldBe 1
            f.click("back")
            f.screen.id shouldBe "help.cosmetics.catalog.hat"
            f.click("back")
            f.screen.id shouldBe "help.cosmetics"
            f.export("wardrobe")
            f.closes shouldBe 0
        }
    }

    "three complete preset cycles return to the original cosmetics parent with both escape preferences" {
        for (escapeBack in listOf(true, false)) cosmeticsJourney(escapeBack) { f ->
            f.open()
            f.click("effects")
            repeat(3) {
                val inactive = f.screen.buttons.first { it.id.value.startsWith("preset_") && !f.plain(it.label).startsWith("✔") }
                f.click(inactive.id.value)
                f.body().contains("заменит текущие") shouldBe true
                f.click("apply")
                f.paper.performTicks(3)
                f.screen.id shouldBe "help.cosmetics.effects"
            }
            f.export("effects")
            f.click("back")
            f.screen.id shouldBe "help.cosmetics"
            f.closes shouldBe 0
            f.applyCalls shouldBe 3
        }
    }

    "late particle completion after native Back never reopens a dismissed action" {
        cosmeticsJourney { f ->
            f.open()
            f.click("effects")
            f.click("preset_0")
            val future = CompletableFuture<ParticlePresetChange>()
            f.pending = future
            f.click("apply")
            f.screen.buttons shouldBe emptyList()
            f.screen.id shouldBe "help.cosmetics.preset"
            f.click("back")
            f.screen.id shouldBe "help.cosmetics.effects"
            future.complete(ParticlePresetChange(true, f.particleSnapshot))
            f.paper.performTicks(3)
            f.screen.id shouldBe "help.cosmetics.effects"
            f.body().contains("Настройки эффектов обновлены") shouldBe false
        }
    }

    "native overlap copy and removal confirmation use actual snapshot semantics" {
        cosmeticsJourney { f ->
            f.particleSnapshot = f.particleSnapshot.copy(activeCount = 4, presetsReplaceActive = false,
                presets = f.particleSnapshot.presets.map { it.copy(active = true) })
            f.open()
            f.click("effects")
            f.click("preset_0")
            f.body().contains("добавятся к текущим") shouldBe true
            f.screen.buttons.map { it.id.value } shouldBe listOf("apply")
            f.click("back")
            f.click("reset")
            f.body().contains("4") shouldBe true
            f.export("reset-effects")
            f.click("confirm")
            f.paper.performTicks(3)
            f.particleSnapshot.activeCount shouldBe 0
            f.screen.id shouldBe "help.cosmetics.effects"
        }
    }

    "a native preset shadowed by a personal saved group stays inspectable without an impossible apply" {
        cosmeticsJourney { f ->
            f.particleSnapshot = f.particleSnapshot.copy(shadowedPresetIds = f.particleSnapshot.presets.map { it.id }.toSet())
            f.open()
            f.click("effects")
            f.click("preset_0")
            f.screen.buttons shouldBe emptyList()
            f.body().contains("совпадает имя") shouldBe true
            f.applyCalls shouldBe 0
        }
    }

    "the same native flow visits all backpack models, remembers the selected page and saves position once" {
        cosmeticsJourney { f ->
            f.open()
            f.body().contains("Котёнок") shouldBe true
            f.click("backpacks")
            f.export("backpacks-first")
            val labels = mutableSetOf<String>()
            while (true) {
                f.screen.buttons.filter { it.id.value.startsWith("design_") }.forEach {
                    labels.add(f.plain(it.label).removePrefix("✔ ").removeSuffix(" ›"))
                }
                if ("next" !in f.ids()) break
                f.click("next")
            }
            labels shouldBe BackpackDesign.entries.map { it.label }.toSet()
            labels.size shouldBe 41
            f.export("backpacks-last")
            f.click("design_0")
            f.export("backpack-card")
            f.complete("apply_design")
            f.designWrites shouldBe 1
            f.pack.design shouldBe BackpackDesign.entries[36]
            ("next" in f.ids()) shouldBe false
            f.click("position")
            f.export("position")
            f.click("position_trail")
            f.positionWrites shouldBe 0
            f.complete("position_front")
            f.positionWrites shouldBe 1
            f.pack.position shouldBe BackpackPosition.FRONT
            f.click("back")
            f.screen.id shouldBe "help.cosmetics.backpacks"
            f.click("back")
            f.screen.id shouldBe "help.cosmetics"
            f.closes shouldBe 0
        }
    }

    "unworn models remain inspectable without offering a change or an implicit equip" {
        cosmeticsJourney { f ->
            f.pack = f.pack.copy(design = null, size = 0)
            f.open()
            f.click("backpacks")
            ("position" in f.ids()) shouldBe false
            f.click("design_0")
            f.ids() shouldBe emptyList()
            f.body().contains("Сначала наденьте") shouldBe true
            f.designWrites shouldBe 0
        }
    }

    "the collection exposes unlock conditions, separates block companions and keeps the originating page" {
        cosmeticsJourney { f ->
            val blocks = listOf(
                "DIAMOND_BLOCK" to "Алмазный блок", "GOLD_BLOCK" to "Золотой блок",
                "EMERALD_BLOCK" to "Изумрудный блок", "REDSTONE_BLOCK" to "Редстоуновый блок",
                "LAPIS_BLOCK" to "Лазуритовый блок", "IRON_BLOCK" to "Железный блок",
                "NETHERITE_BLOCK" to "Незеритовый блок", "QUARTZ_BLOCK" to "Кварцевый блок",
                "COAL_BLOCK" to "Угольный блок", "GRASS_BLOCK" to "Дёрн",
                "DIRT" to "Земля", "STONE" to "Камень",
                "COBBLESTONE" to "Булыжник", "SAND" to "Песок",
                "GRAVEL" to "Гравий", "OAK_PLANKS" to "Дубовые доски",
                "BRICKS" to "Кирпичи", "SPONGE" to "Губка",
                "MELON" to "Арбуз", "HAY_BLOCK" to "Сноп сена",
                "BOOKSHELF" to "Книжная полка", "CRAFTING_TABLE" to "Верстак",
                "NETHERRACK" to "Незерак", "BASALT" to "Базальт",
                "POLISHED_BASALT" to "Полированный базальт", "BLACKSTONE" to "Чернит",
                "CRIMSON_NYLIUM" to "Багровый нилий", "WARPED_NYLIUM" to "Искажённый нилий",
                "GLOWSTONE" to "Светокамень", "MAGMA_BLOCK" to "Магма",
                "SOUL_SAND" to "Песок душ", "SOUL_SOIL" to "Почва душ",
                "END_STONE" to "Эндерняк", "PURPUR_BLOCK" to "Пурпур",
                "END_STONE_BRICKS" to "Эндерняковые кирпичи", "OBSIDIAN" to "Обсидиан",
                "CRYING_OBSIDIAN" to "Плачущий обсидиан",
            ).map { (material, name) ->
                val key = if (material == "END_STONE_BRICKS") "end_bricks" else material.lowercase()
                CosmeticOption(CosmeticEntry("balloon_$key", name, CosmeticCategory.BALLOON, material), false, false)
            }
            fun extra(id: String, name: String, category: CosmeticCategory, owned: Boolean = false) =
                CosmeticOption(CosmeticEntry(id, name, category), false, owned)
            val extras = listOf(
                extra("snow_fox_sleeping", "Спящий песец", CosmeticCategory.HAT, true),
                extra("witch_hat", "Шляпа ведьмы", CosmeticCategory.HAT, true),
                extra("squirrel_tail", "Беличий хвост", CosmeticCategory.BODY, true),
                extra("bee_nest", "Пчелиное гнездо", CosmeticCategory.BODY),
                extra("backpack", "Рюкзак", CosmeticCategory.BODY),
                extra("leather_backpack", "Кожаный рюкзак", CosmeticCategory.BODY),
                extra("wings_enderdragon", "Крылья дракона Края", CosmeticCategory.BODY),
                extra("arc_galaxy_wings", "Галактические Крылья", CosmeticCategory.BODY),
                extra("arc_dreadknight_wings", "Крылья Рыцаря Ужаса", CosmeticCategory.BODY),
                extra("arc_decease_wings", "Крылья Разложения", CosmeticCategory.BODY),
                extra("amogus_balloon", "Воздушный шар «Амогус»", CosmeticCategory.BALLOON),
                extra("ballon_cluster", "Связка шаров", CosmeticCategory.BALLOON),
                extra("locomotive", "Паровоз", CosmeticCategory.BALLOON),
            )
            f.wardrobe = f.wardrobe.copy(entries = (f.wardrobe.entries + extras + blocks).sortedBy { it.entry.name.lowercase() })
            f.particleSnapshot = f.particleSnapshot.copy(presets = WardrobeCollection.effects.entries.take(6).map { (id, name) ->
                ParticlePresetOption(id, name, false, canonicalId = id)
            })
            f.wardrobe = f.wardrobe.copy(entries = f.wardrobe.entries.map {
                if (it.entry == f.hat) it.copy(equipped = true) else it
            })
            f.particleSnapshot = f.particleSnapshot.copy(activeCount = 1, presets = f.particleSnapshot.presets.map {
                it.copy(active = it.id == "arc_meadow")
            })
            f.open()
            f.export("full-wardrobe")
            f.checkProgressPanel("Открыто украшений и эффектов", "12 / 63")
            f.ids().any { it in setOf("retry", "refresh") } shouldBe false
            f.click("category_balloon")
            f.ids() shouldBe listOf("balloons", "blocks")
            f.export("companions")
            f.checkProgressPanel("Открыто спутников")
            f.click("blocks")
            f.export("blocks-first")
            f.checkProgressPanel("Открыто")
            f.click("item_0")
            f.export("block-card")
            val card = GsonComponentSerializer.gson().serialize(f.screen.body.first().text)
            card.contains("minecraft:block/diamond_block") shouldBe true
            card.contains("show_item") shouldBe true
            f.click("back")
            repeat(3) { f.click("next") }
            f.export("blocks-last")
            f.click("item_0")
            f.ids() shouldBe emptyList()
            f.click("back")
            ("next" in f.ids()) shouldBe false
            f.click("back")
            f.screen.id shouldBe "help.cosmetics.catalog.balloon"
            f.click("back")
            f.click("collection")
            f.export("collection")
            f.checkProgressPanel("Открыто украшений и эффектов", "12 / 63")
            f.screen.buttons.none { f.plain(it.label).contains("[Недоступно]") } shouldBe true
            val bag = f.screen.buttons.single { it.id.value == "backpacks" }
            f.plain(bag.label).contains("41") shouldBe true
            f.plain(bag.tooltip).contains("не входят") shouldBe true
            f.click("effect_0")
            f.body().contains("сертификат") shouldBe true
            f.ids() shouldBe emptyList()
            f.export("locked-effect")
            f.click("back")
            f.click("next")
            f.click("item_8")
            f.click("back")
            f.screen.id shouldBe "help.cosmetics.collection"
            f.ids().contains("item_8") shouldBe true
            f.changeCalls shouldBe 0
            f.applyCalls shouldBe 0
        }
    }

    "save, replace, apply and delete use three real slots, with separate themed cards and blocked actions" {
        cosmeticsJourney { f ->
            f.open()
            f.click("looks")
            f.ids() shouldBe listOf("slot_0", "slot_1", "slot_2", "themes")
            f.click("slot_1")
            f.slots[1] shouldBe null
            f.complete("save")
            f.slots[1] shouldBe f.current().wornLook()
            f.export("looks")
            f.pack = f.pack.copy(design = BackpackDesign.PORTAL)
            f.click("slot_1")
            f.export("personal-look")
            f.click("replace")
            f.click("back")
            f.slots[1]?.design shouldBe BackpackDesign.CAT
            f.click("replace")
            f.complete("save")
            f.slots[1]?.design shouldBe BackpackDesign.PORTAL
            f.click("slot_1")
            f.complete("apply_look")
            f.appliedLook shouldBe f.slots[1]
            f.click("slot_1")
            f.click("remove_look")
            f.export("delete-confirmation")
            f.complete("delete")
            f.slots[1] shouldBe null
            f.click("themes")
            f.export("themes")
            f.ids().size shouldBe 6
            f.blocked = "Сначала наденьте рюкзак."
            f.click("theme_0")
            ("apply_look" in f.ids()) shouldBe false
            f.click("back")
            f.blocked = null
            f.click("theme_0")
            f.export("theme-card")
            f.complete("apply_look")
            f.appliedLook?.theme shouldBe true
            f.screen.id shouldBe "help.cosmetics.looks"
            f.click("back")
            f.screen.id shouldBe "help.cosmetics"
            f.closes shouldBe 0
        }
    }

    "visibility writes stay independent and a late slot result cannot reopen a closed confirmation" {
        cosmeticsJourney { f ->
            f.open()
            f.click("visibility")
            f.export("visibility")
            f.complete("show_own")
            f.preferences shouldBe WardrobePreferences(hideOwnBackpack = true)
            f.complete("show_others")
            f.preferences shouldBe WardrobePreferences(true, true)
            f.complete("visibility")
            f.particleSnapshot.visible shouldBe false
            f.preferences shouldBe WardrobePreferences(true, true)
            f.click("back")
            f.click("looks")
            f.pendingWardrobe = CompletableFuture<String>()
            f.click("slot_0")
            f.click("save")
            f.ids() shouldBe emptyList()
            f.click("back")
            f.click("back")
            f.pendingWardrobe!!.complete("Образ сохранён.")
            f.paper.performTicks(3)
            f.screen.id shouldBe "help.cosmetics"
            f.body().contains("Образ сохранён") shouldBe false
        }
    }

    "unavailable preferences hide writes and unknown results do not turn into success" {
        cosmeticsJourney { f ->
            f.storage = false
            f.open()
            f.click("backpacks")
            ("position" in f.ids() || "visibility" in f.ids()) shouldBe false
            f.click("back")
            f.click("visibility")
            f.ids() shouldBe listOf("visibility")
            f.click("back")
            f.storage = true
            f.click("looks")
            f.pendingWardrobe = CompletableFuture.failedFuture(IllegalStateException("unknown"))
            f.click("slot_2")
            f.complete("save")
            f.screen.id shouldBe "help.cosmetics.looks"
            f.body().contains("Не удалось подтвердить") shouldBe true
            f.slots[2] shouldBe null
            f.click("back")
            f.screen.id shouldBe "help.cosmetics"
        }
    }

    "wardrobe panels name only the providers available to this viewer" {
        cosmeticsJourney { f ->
            for (pack in listOf(true, false)) for (effects in listOf(true, false)) {
                f.pack = f.pack.copy(available = pack)
                f.particleSnapshot = f.particleSnapshot.copy(available = effects)
                f.open()
                val panel = f.plain(f.screen.body.first().text)
                panel.contains("Украшения") shouldBe true
                panel.contains("Рюкзак") shouldBe pack
                panel.contains("Эффекты", ignoreCase = true) shouldBe effects
                panel.contains("Рюкзак и эффекты") shouldBe (pack && effects)
                ("backpacks" in f.ids()) shouldBe pack
                ("effects" in f.ids()) shouldBe effects
            }
        }
    }

    "unavailable wardrobe never claims an empty equipped state or exposes mutation controls" {
        cosmeticsJourney { f ->
            f.wardrobe = CosmeticsSnapshot(false)
            f.open()
            f.body().contains("Ничего не надето") shouldBe false
            f.ids().none { it.startsWith("category_") || it == "equipped" } shouldBe true
            f.ids().contains("effects") shouldBe true
            f.ids().contains("retry") shouldBe true
            f.export("unavailable-wardrobe")
        }
    }
})

private fun cosmeticsJourney(escapeBack: Boolean = true, block: (CosmeticsJourney) -> Unit) {
    MockBukkitTestRuntime.open().use { paper ->
        val root = Files.createTempDirectory("cosmetics-dialog-")
        val plugin = paper.createSimplePlugin("CosmeticsDialog")
        Tasks.install(BukkitTaskScheduler(plugin))
        ConfigManager.clear()
        val player = spyk<Player>(paper.addPlayer("Viewer"))
        val f = CosmeticsJourney(paper, player)
        every { player.isOnline } returns true
        every { player invokeNoArgs "closeDialog" } answers { f.closes++; Unit }
        val navigation = HelpCenterNavigation(plugin)
        val settings = HelpCenterConfig.load(root).snapshot().copy(decorationFont = "arc:dialog_ui")
        ArcMenus.configureDialogDecoration(settings.decorationFont)
        val connection = mockk<PlayerGameConnection> { every { this@mockk.player } returns player }
        PaperDialogRuntime(plugin) { _, screen, registered -> f.screen = screen; f.registration = registered }.use { dialogs ->
            val close = PaperDialogButton(PaperDialogActionId.of("close_menu"), Component.text("Закрыть"),
                width = 200, closeDialogBeforeAction = true, onClick = {})
            val controller = HelpCenterCosmeticsController(settings, navigation, { viewer, screen ->
                // Match ArcMenus.openDialog: an explicit returning footer owns native Escape too.
                val footerBack = MenuEscapeBehavior.footerGoesBack(screen, escapeBack)
                dialogs.openInFlow(viewer, ArcMenus.prepareDialog(screen, footerBack, close),
                    navigation.returnTarget(viewer), { navigation.visit(viewer) }, !footerBack)
            }, f.cosmetics, f.particles, f.service)
            f.open = {
                dialogs.beginFlow(player)
                controller.open(player) {}
            }
            f.click = { id ->
                val button = (f.screen.buttons + listOfNotNull(f.screen.exitButton)).single { it.id.value == id }
                button.closeDialogBeforeAction shouldBe false
                val key = f.registration.key(button.id)
                dialogs.onCustomClick(mockk {
                    every { commonConnection } returns connection
                    every { identifier } returns Key.key(key)
                    every { dialogResponseView } returns null
                })
            }
            try { block(f) } finally {
                controller.close()
                navigation.close()
                ArcMenus.configureDialogDecoration("")
            }
        }
        Tasks.reset()
        ConfigManager.clear()
        root.toFile().deleteRecursively()
    }
}

private class CosmeticsJourney(val paper: MockBukkitTestRuntime, val player: Player) {
    lateinit var screen: PaperDialogScreen
    lateinit var registration: PaperDialogSessionRegistration
    lateinit var open: () -> Unit
    lateinit var click: (String) -> Unit
    var closes = 0
    var changeCalls = 0
    var applyCalls = 0
    var pending: CompletableFuture<ParticlePresetChange>? = null
    val hat = CosmeticEntry("cowboy_hat", "Ковбойская шляпа", CosmeticCategory.HAT, "potion:300003")
    val locked = CosmeticEntry("chef_hat", "Колпак повара", CosmeticCategory.HAT, "potion:400006")
    val backpack = CosmeticEntry("red_parrot", "Красный попугай", CosmeticCategory.BODY, "potion:400003")
    val balloon = CosmeticEntry("star_kite", "Воздушный змей «Звезда»", CosmeticCategory.BALLOON, "potion:400016")
    var wardrobe = CosmeticsSnapshot(true, listOf(CosmeticOption(hat, false, true), CosmeticOption(locked, false, false),
        CosmeticOption(backpack, true, true), CosmeticOption(balloon, true, true)),
        mapOf(CosmeticCategory.HAT to 1, CosmeticCategory.BODY to 3, CosmeticCategory.BALLOON to 2), true)
    var particleSnapshot = ParticlePresetsSnapshot(true, listOf(
        ParticlePresetOption("northern_lights", "Северное сияние", false),
        ParticlePresetOption("sparkles", "Золотые искры", false),
    ), 0, true)
    var pack = WardrobeBackpack(true, BackpackDesign.CAT, BackpackPosition.TRAIL, BackpackDesign.entries, 18)
    var preferences = WardrobePreferences()
    val slots = MutableList<WardrobeLook?>(WardrobeLook.SLOT_COUNT) { null }
    var storage = true
    var blocked: String? = null
    var designWrites = 0
    var positionWrites = 0
    var appliedLook: WardrobeLook? = null
    var pendingWardrobe: CompletableFuture<String>? = null

    fun current() = WardrobeSnapshot(wardrobe, particleSnapshot, pack, slots.toList(),
        WardrobeCollection.themes(wardrobe, pack.design != null), preferences, backpackObscured = false,
        canSave = storage && wardrobe.available && pack.available && particleSnapshot.available, storageReady = storage)

    val service = mockk<WardrobeService> {
        every { snapshot(player) } answers { current() }
        every { blocked(any(), any()) } answers { this@CosmeticsJourney.blocked }
        every { design(player, any(), any()) } answers {
            designWrites++
            pack = pack.copy(design = thirdArg<BackpackDesign>())
            CompletableFuture.completedFuture("Новый облик — «${pack.design?.label}».")
        }
        every { position(player, any(), any()) } answers {
            positionWrites++
            pack = pack.copy(position = thirdArg<BackpackPosition>())
            CompletableFuture.completedFuture("Положение изменено.")
        }
        every { preferences(player, any(), any()) } answers {
            preferences = thirdArg<WardrobePreferences>()
            CompletableFuture.completedFuture("Видимость изменена.")
        }
        every { save(player, any(), any()) } answers {
            pendingWardrobe ?: run {
                slots[thirdArg<Int>()] = secondArg<WardrobeSnapshot>().wornLook()
                CompletableFuture.completedFuture("Образ сохранён.")
            }
        }
        every { delete(player, any(), any()) } answers {
            slots[thirdArg<Int>()] = null
            CompletableFuture.completedFuture("Образ удалён.")
        }
        every { apply(player, any(), any()) } answers {
            appliedLook = thirdArg<WardrobeLook>()
            CompletableFuture.completedFuture("Образ надет.")
        }
        every { close() } returns Unit
    }
    val cosmetics = mockk<CosmeticsCoreGateway> {
        every { canOpen(player) } returns true
        every { snapshot(player) } answers { wardrobe }
        every { change(player, any(), any()) } answers {
            changeCalls++
            val entry = secondArg<CosmeticEntry>()
            val equip = thirdArg<Boolean>()
            wardrobe = wardrobe.copy(entries = wardrobe.entries.map { if (it.entry == entry) it.copy(equipped = equip) else it })
            CosmeticChange.APPLIED
        }
    }
    val particles = mockk<PlayerParticlesGateway> {
        every { snapshot(player) } answers { particleSnapshot }
        every { applyPreset(player, any(), any()) } answers {
            applyCalls++
            pending ?: run {
                val id = secondArg<String>()
                particleSnapshot = particleSnapshot.copy(activeCount = 2,
                    presets = particleSnapshot.presets.map { it.copy(active = it.id == id) })
                CompletableFuture.completedFuture(ParticlePresetChange(true, particleSnapshot))
            }
        }
        every { setVisible(player, any()) } answers {
            particleSnapshot = particleSnapshot.copy(visible = secondArg<Boolean>())
            CompletableFuture.completedFuture(ParticlePresetChange(true, particleSnapshot))
        }
        every { reset(player, any()) } answers {
            particleSnapshot = particleSnapshot.copy(activeCount = 0, presets = particleSnapshot.presets.map { it.copy(active = false) })
            CompletableFuture.completedFuture(ParticlePresetChange(true, particleSnapshot))
        }
        every { close() } returns Unit
    }

    fun ids() = screen.buttons.map { it.id.value }
    fun complete(id: String) {
        click(id)
        paper.performTicks(3)
    }

    fun plain(component: Component): String = PlainTextComponentSerializer.plainText().serialize(component)
    fun body(): String = screen.body.joinToString("\n") { plain(it.text) }

    fun checkProgressPanel(label: String, counter: String = "/") {
        val progress = screen.body.single { plain(it.text).contains(label) }
        val lines = plain(progress.text).lines()
        lines.size shouldBe 4
        GsonComponentSerializer.gson().serialize(progress.text).contains("arc:dialog_panel_plum") shouldBe true
        lines[1].contains(label) shouldBe true
        lines[1].contains(counter) shouldBe true
        // Each violet segment has a left and a right half, whether filled or empty.
        lines[2].codePoints().filter { it in 0xF9140..0xF9143 }.count() shouldBe 40L
    }

    /** Compiled screen source for a renderer; deliberately separate from live-client acceptance. */
    fun export(name: String) {
        val legacy = LegacyComponentSerializer.builder().character('&').hexColors().build()
        val gson = GsonComponentSerializer.gson()
        fun fields(component: (Component) -> Any) = mapOf(
            "title" to component(screen.title), "columns" to screen.columns,
            "body" to screen.body.map { mapOf("text" to component(it.text), "width" to it.width) },
            "buttons" to screen.buttons.map { mapOf("id" to it.id.value, "text" to component(it.label),
                "tooltip" to component(it.tooltip), "width" to it.width) },
            "exit" to screen.exitButton?.let { mapOf("text" to component(it.label), "width" to it.width) },
        )
        val output = Path.of("build/reports/cosmetics-dialog")
        Files.createDirectories(output)
        Files.writeString(output.resolve("$name.json"), GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create().toJson(mapOf(
            "content" to fields(legacy::serialize),
            "components" to fields { JsonParser.parseString(gson.serialize(it)) },
        )))
    }
}
