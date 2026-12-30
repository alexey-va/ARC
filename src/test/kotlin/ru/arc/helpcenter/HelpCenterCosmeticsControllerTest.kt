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
import io.papermc.paper.dialog.DialogResponseView
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.ObjectComponent
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.`object`.PlayerHeadObjectContents
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.GameMode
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
import ru.arc.cosmetics.SkinChoice
import ru.arc.cosmetics.SkinResult
import ru.arc.cosmetics.WardrobeCollection
import ru.arc.cosmetics.WardrobeLook
import ru.arc.cosmetics.WardrobeParticlesGateway
import ru.arc.cosmetics.WardrobePreferences
import ru.arc.cosmetics.WardrobeService
import ru.arc.cosmetics.WardrobeSkins
import ru.arc.cosmetics.WardrobeSnapshot
import ru.arc.cosmetics.wardrobePresets
import ru.arc.gui.ArcMenus
import ru.arc.gui.MenuEscapeBehavior
import ru.arc.paper.menu.DialogTextLayout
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
    "skin choices use the catalog textures and restore the wardrobe after repeated changes" {
        cosmeticsJourney(escapeBack = false) { f ->
            f.open()
            ("skins" in f.ids()) shouldBe false
            f.skinAccess = true
            f.open()
            f.checkSkinIcon("skins")
            f.export("wardrobe-skins")
            f.screen.body.single().width shouldBe 298
            f.click("skins")
            f.screen.id shouldBe "help.cosmetics.skins"
            f.screen.columns shouldBe 3
            f.ids().takeLast(3) shouldBe listOf("skin_previous", "skin_wardrobe", "skin_next")
            f.export("skins")
            f.screen.buttons.none { it.id.value.startsWith("fill_skin_") } shouldBe true
            fun frame(id: String): Int {
                val label = f.screen.buttons.single { it.id.value == id }.label
                return PlainTextComponentSerializer.plainText().serialize(label).codePoints().toArray()
                    .first { it in 0xF9000..0xF904F }
            }
            (0..11).map { frame("skin_$it") }.distinct() shouldBe listOf(0xF904C)
            listOf("skin_nickname", "skin_upload", "skin_reset").map(::frame) shouldBe
                List(3) { 0xF902C }
            wardrobePresets.take(12).forEachIndexed { index, preset ->
                val label = f.screen.buttons.single { it.id.value == "skin_$index" }.label
                val head = label.iterable(ComponentIteratorType.DEPTH_FIRST).filterIsInstance<ObjectComponent>().single()
                    .contents() as PlayerHeadObjectContents
                head.profileProperties().single().value() shouldBe preset.texture
                head.hat() shouldBe true
                f.plain(label).endsWith(preset.name) shouldBe true
            }
            listOf("skin_nickname", "skin_upload", "skin_reset").forEach(f::checkSkinIcon)
            f.skinChanges.size shouldBe 0
            f.complete("skin_2")
            f.skinChanges.single() shouldBe SkinChoice.Preset(wardrobePresets[2].id)
            f.body().contains("Скин сохранён") shouldBe true
            repeat(3) { round ->
                f.click("skin_reset")
                if (round == 0) f.export("skins-reset")
                f.checkSkinIcon("skin_clear")
                f.skinResult = SkinResult.CLEARED
                f.complete("skin_clear")
                f.skinChanges.last() shouldBe SkinChoice.Clear
                f.screen.id shouldBe "help.cosmetics.skins"
                f.body().contains("Выбор скина сброшен") shouldBe true
            }
            f.click("back")
            f.screen.id shouldBe "help.cosmetics"
            f.closes shouldBe 0
        }
    }

    "skin forms keep rejected inputs and the decorated account link through the native dispatcher" {
        cosmeticsJourney { f ->
            f.skinAccess = true
            f.openSkins()
            f.screen.id shouldBe "help.cosmetics.skins.direct"
            f.export("skins-direct")
            f.screen.buttons.none { it.isDecoration } shouldBe true
            f.screen.buttons.chunked(3).forEach { row -> row.map { it.width } shouldBe listOf(96, 100, 100) }
            f.checkSkinIcon("skin_wardrobe")
            val wardrobe = f.screen.buttons.single { it.id.value == "skin_wardrobe" }
            PlainTextComponentSerializer.plainText().serialize(wardrobe.label).codePoints()
                .anyMatch { it == 0xF902C } shouldBe true
            f.click("skin_nickname")
            f.screen.inputs.single().maxLength shouldBe 16
            f.checkSkinIcon("skin_apply")
            f.export("skins-nickname")
            f.body().lines().count { it.isNotBlank() } shouldBe 1
            for (bad in listOf("", "bad name")) {
                f.submitSkin(bad, SkinResult.INVALID_NAME)
                f.screen.id shouldBe "help.cosmetics.skins.nickname"
                f.screen.inputs.single().initial shouldBe bad
                f.body().contains("от 3 до 16") shouldBe true
            }
            f.submitSkin("Alice_23", SkinResult.APPLIED)
            f.skinChanges.last() shouldBe SkinChoice.Nickname("Alice_23")
            f.screen.id shouldBe "help.cosmetics.skins.direct"
            f.click("skin_upload")
            f.export("skins-upload")
            f.body().lines().count { it.isNotBlank() } shouldBe 4
            val field = f.screen.inputs.single()
            field.maxLength shouldBe 512
            (requireNotNull(DialogTextLayout.naturalWidth(field.label)) <= field.width - 8) shouldBe true
            val gson = GsonComponentSerializer.gson()
            val panel = gson.deserialize(gson.serialize(f.screen.body.single().text))
            panel.iterable(ComponentIteratorType.DEPTH_FIRST).mapNotNull { it.clickEvent() }.distinct() shouldBe
                listOf(ClickEvent.openUrl("https://rus-crafting.ru/account"))
            f.submitSkin("bad.png", SkinResult.INVALID_URL)
            f.screen.id shouldBe "help.cosmetics.skins.upload"
            f.screen.inputs.single().initial shouldBe "bad.png"
            f.export("skins-upload-error")
            f.submitSkin("https://example.org/skin.png", SkinResult.SAVED)
            f.skinChanges.last() shouldBe SkinChoice.Upload("https://example.org/skin.png")
            f.body().contains("Перезайдите") shouldBe true
            f.click("skin_wardrobe")
            f.screen.id shouldBe "help.cosmetics"
            f.click("skins")
            f.screen.id shouldBe "help.cosmetics.skins"
            f.click("back")
            f.screen.id shouldBe "help.cosmetics"
            f.closes shouldBe 0
        }
    }

    "skin pages wrap, retain exact heads and selection, and restore the current page after a form" {
        cosmeticsJourney { f ->
            f.skinAccess = true
            f.openSkins()
            f.click("skin_previous")
            f.ids().first() shouldBe "skin_84"
            f.click("skin_next")
            val seen = mutableListOf<String>()
            repeat(8) { page ->
                f.export("skins-page-${page + 1}")
                f.screen.columns shouldBe 3
                f.plain(f.screen.title).contains("${page + 1} / 8") shouldBe true
                f.ids().takeLast(3) shouldBe listOf("skin_previous", "skin_wardrobe", "skin_next")
                val cards = f.screen.buttons.dropLast(6)
                cards.size shouldBe if (page == 7) 9 else 12
                cards.forEach { card ->
                    val preset = wardrobePresets[seen.size]
                    card.id.value shouldBe "skin_${seen.size}"
                    val head = card.label.iterable(ComponentIteratorType.DEPTH_FIRST).filterIsInstance<ObjectComponent>().single()
                    (head.contents() as PlayerHeadObjectContents).profileProperties().single().value() shouldBe preset.texture
                    seen += preset.id
                }
                f.click("skin_next")
            }
            seen shouldBe wardrobePresets.map { it.id }
            f.skinChanges.size shouldBe 0
            f.click("skin_previous")
            f.click("skin_nickname")
            f.click("back")
            f.ids().first() shouldBe "skin_84"
            f.complete("skin_92")
            f.skinChanges.single() shouldBe SkinChoice.Preset("sandwich")
            f.ids().first() shouldBe "skin_84"
        }
    }

    "removing upload and reset keeps the shared landscape only on the incomplete grid" {
        cosmeticsJourney { f ->
            f.skinAccess = true
            f.skinExtras = false
            f.open()
            f.click("skins")
            f.screen.columns shouldBe 3
            f.screen.buttons.takeLast(2).all { it.isDecoration } shouldBe true
            f.openSkins()
            f.screen.columns shouldBe 3
            val fillers = f.screen.buttons.takeLast(2)
            fillers.all { it.isDecoration && it.width == 100 && it.tooltip == Component.empty() } shouldBe true
            PlainTextComponentSerializer.plainText().serialize(fillers.last().label).codePoints()
                .filter { it == 0xF9090 }.count() shouldBe 1L
        }
    }

    "skin access is rechecked and late completions cannot reopen a dismissed tab" {
        cosmeticsJourney(decorated = false) { f ->
            f.openSkins()
            f.ids() shouldBe listOf("skin_wardrobe")
            f.skinAccess = true
            f.open()
            f.click("skins")
            f.click("skin_upload")
            f.skinExtras = false
            f.submitSkin("https://example.org/skin.png", SkinResult.APPLIED)
            f.skinChanges.size shouldBe 0
            f.ids().none { it == "skin_upload" || it == "skin_reset" } shouldBe true
            f.screen.buttons.none { GsonComponentSerializer.gson().serialize(it.label).contains("arc:dialog") } shouldBe true
            f.skinPending = CompletableFuture()
            f.click("skin_0")
            f.click("back")
            f.skinPending!!.complete(SkinResult.APPLIED)
            f.paper.performTicks(3)
            f.screen.id shouldBe "help.cosmetics"
            f.closes shouldBe 0
        }
    }

    "native categories keep locked items inspectable and refresh after the exact captured action" {
        cosmeticsJourney { f ->
            f.open()
            f.screen.id shouldBe "help.cosmetics"
            f.checkProgressPanel("Открыто украшений и эффектов")
            f.click("category_hat")
            f.export("hats")
            f.checkProgressPanel("Открыто", "1 / 2")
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
            f.body().contains("F5") shouldBe true
            f.changeCalls shouldBe 1
            f.click("back")
            f.screen.id shouldBe "help.cosmetics.catalog.hat"
            f.click("back")
            f.screen.id shouldBe "help.cosmetics"
            f.export("wardrobe")
            f.closes shouldBe 0
        }
    }

    "the sleeping fox replaces the cowboy hat in both modes and rejects a stale selection" {
        cosmeticsJourney { f ->
            val fox = CosmeticEntry("snow_fox_sleeping", "Спящий песец", CosmeticCategory.HAT, "potion:400005")
            f.wardrobe = f.wardrobe.copy(entries = f.wardrobe.entries.map {
                if (it.entry == f.hat) it.copy(equipped = true) else it
            } + CosmeticOption(fox, false, true))
            val captured = f.wardrobe
            every { f.player.gameMode } returns GameMode.CREATIVE
            f.open()
            f.click("category_hat")
            f.click("item_1")
            f.body().contains("Снимется") shouldBe true
            f.body().contains(f.hat.name) shouldBe true
            f.plain(f.screen.title) shouldBe fox.name
            f.body().contains("творческом") shouldBe false
            f.body().contains("F5") shouldBe false
            f.ids() shouldBe listOf("change")
            f.export("replace-hat-creative")
            f.wardrobe = captured.copy(entries = captured.entries.map { it.copy(equipped = it.entry == f.locked) })
            f.click("change")
            f.lastSelection shouldBe captured
            f.wardrobe.equipped(CosmeticCategory.HAT).single().entry shouldBe f.locked
            f.body().contains("Состояние изменилось") shouldBe true
            f.ids() shouldBe emptyList()

            for (mode in listOf(GameMode.CREATIVE, GameMode.SURVIVAL)) {
                f.wardrobe = captured
                every { f.player.gameMode } returns mode
                f.click("back")
                f.click("item_1")
                f.plain(f.screen.title) shouldBe fox.name
                f.body().contains(f.hat.name) shouldBe true
                if (mode == GameMode.SURVIVAL) f.export("replace-hat")
                f.click("change")
                f.wardrobe.equipped(CosmeticCategory.HAT).single().entry shouldBe fox
                f.body().contains("творческом") shouldBe false
                f.body().contains("F5") shouldBe true
                if (mode == GameMode.CREATIVE) f.export("equipped-fox-creative")
                f.click("change")
                f.wardrobe.equipped(CosmeticCategory.HAT) shouldBe emptyList()
                f.body().contains("F5") shouldBe false
            }
            f.click("back")
            f.click("back")
            f.screen.id shouldBe "help.cosmetics"
            f.closes shouldBe 0
        }
    }

    "retired bags never appear in the collection but an equipped one can still be removed" {
        cosmeticsJourney { f ->
            val bag = CosmeticEntry("leather_backpack", "Кожаный рюкзак", CosmeticCategory.BODY)
            val before = WardrobeIndex(f.current()).total
            f.wardrobe = f.wardrobe.copy(entries = f.wardrobe.entries + CosmeticOption(bag, true, false))
            WardrobeIndex(f.current()).total shouldBe before
            f.open()
            f.click("category_body")
            f.screen.buttons.none { bag.name in f.plain(it.label) } shouldBe true
            f.click("back")
            f.click("equipped")
            f.click(f.screen.buttons.single { bag.name in f.plain(it.label) }.id.value)
            f.plain(f.screen.buttons.single().label) shouldBe "Снять"
            f.click("change")
            f.wardrobe.equippedIds().contains(bag.id) shouldBe false
            f.screen.id shouldBe "help.cosmetics.catalog.equipped"
            f.screen.buttons.none { bag.name in f.plain(it.label) } shouldBe true
            f.click("back")
            f.screen.id shouldBe "help.cosmetics"
        }
    }

    "three complete preset cycles return to the original cosmetics parent with both escape preferences" {
        for (escapeBack in listOf(true, false)) cosmeticsJourney(escapeBack) { f ->
            f.open()
            f.click("effects")
            repeat(3) { round ->
                // The native atlas object precedes the caption and its selection marker.
                val options = f.screen.buttons.filter { it.id.value.startsWith("preset_") }
                val selected = options.filter { '✔' in f.plain(it.label) }
                selected.size shouldBe f.particleSnapshot.activeCount
                val target = f.particleSnapshot.presets.first { !it.active }
                val inactive = options.single { f.plain(it.label).endsWith("${target.name} ›") }
                ('✔' in f.plain(inactive.label)) shouldBe false
                f.click(inactive.id.value)
                f.plain(f.screen.title) shouldBe target.name
                f.ids() shouldBe listOf("apply")
                f.body().contains("нельзя") shouldBe false
                if (round == 0) f.export("effect-card")
                else f.body().contains("заменит", ignoreCase = true) shouldBe true
                f.click("apply")
                f.paper.performTicks(3)
                f.screen.id shouldBe "help.cosmetics.effects"
                f.particleSnapshot.presets.single { it.active }.id shouldBe target.id
                val checked = f.screen.buttons.single { it.id.value.startsWith("preset_") && '✔' in f.plain(it.label) }
                f.plain(checked.label).endsWith("✔ ${target.name} ›") shouldBe true
            }
            f.export("effects")
            f.click("back")
            f.screen.id shouldBe "help.cosmetics"
            f.closes shouldBe 0
            f.applyCalls shouldBe 3
        }
    }

    "all nine owned effects use their own card, including a long description while particles are hidden" {
        cosmeticsJourney { f ->
            f.particleSnapshot = f.particleSnapshot.copy(
                presets = WardrobeCollection.effects.map { (id, name) -> ParticlePresetOption(id, name, false) },
                visible = false,
            )
            f.open()
            f.click("effects")
            f.export("all-effects")
            val effects = f.ids().filter { it.startsWith("preset_") }
            effects.size shouldBe 9
            val names = mutableSetOf<String>()
            for (id in effects) {
                f.click(id)
                val title = f.plain(f.screen.title)
                names.add(title)
                f.body().contains("скрыли частицы") shouldBe true
                f.ids() shouldBe listOf("apply")
                if (title == WardrobeCollection.effects.getValue("arc_wayfarer")) f.export("long-effect")
                f.click("back")
                f.screen.id shouldBe "help.cosmetics.effects"
            }
            names shouldBe WardrobeCollection.effects.values.toSet()
            f.applyCalls shouldBe 0
        }
    }

    "the decoration opt-out keeps the same actions and plain facts without private font characters" {
        cosmeticsJourney(decorated = false) { f ->
            f.open()
            f.plain(f.screen.title) shouldBe "Гардероб"
            f.screen.body.size shouldBe 1
            f.body().contains("Открыто украшений и эффектов") shouldBe true
            val contents = listOf(f.screen.title, f.screen.body.single().text) + f.screen.buttons.map { it.label }
            contents.none { Regex("\\p{Co}").containsMatchIn(PlainTextComponentSerializer.plainText().serialize(it)) } shouldBe true
            f.click("category_hat")
            f.click("item_0")
            f.ids() shouldBe listOf("change")
            f.click("back")
            f.screen.id shouldBe "help.cosmetics.catalog.hat"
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

    "a selected effect can be inspected and removed without reapplying it" {
        cosmeticsJourney { f ->
            f.particleSnapshot = f.particleSnapshot.copy(activeCount = 1,
                presets = f.particleSnapshot.presets.map { it.copy(active = it.id == "arc_meadow") })
            f.open()
            f.click("effects")
            f.click("preset_0")
            f.plain(f.screen.title).contains("Светлячки") shouldBe true
            f.screen.buttons shouldBe emptyList()
            f.export("active-effect")
            f.click("back")
            f.click("reset")
            f.checkEffectRemoval()
            f.body().contains("Светлячки") shouldBe true
            f.body().contains("нельзя") shouldBe false
            f.export("reset-effects")
            f.click("remove_effect")
            f.paper.performTicks(3)
            f.particleSnapshot.activeCount shouldBe 0
            f.screen.id shouldBe "help.cosmetics.effects"
        }
    }

    "rank slots let players add up to the limit, remove one and replace the entire selection" {
        for (limit in listOf(2, 3, 5)) cosmeticsJourney { f ->
            f.particleSnapshot = f.particleSnapshot.copy(limit = limit)
            val ids = f.particleSnapshot.presets.map { it.id }
            f.open()
            f.click("effects")
            f.body().contains("0 из $limit") shouldBe true
            f.openEffect(ids.first())
            f.ids() shouldBe listOf("apply")
            f.complete("apply")
            for (index in 1 until limit) {
                f.openEffect(ids[index])
                f.ids() shouldBe listOf("add_effect", "apply")
                f.body().contains("$index из $limit") shouldBe true
                if (index == limit - 1) f.export("add-effect-$limit")
                f.complete("add_effect")
                f.particleSnapshot.activeIds() shouldBe ids.take(index + 1).toSet()
            }
            f.screen.buttons.count { it.id.value.startsWith("preset_") && '✔' in f.plain(it.label) } shouldBe limit
            f.body().contains("$limit из $limit") shouldBe true
            f.export("effects-full-$limit")
            f.openEffect(ids[limit])
            f.ids() shouldBe listOf("apply")
            f.plain(f.screen.buttons.single().label) shouldBe "Заменить все"
            f.body().contains("Все места заняты") shouldBe true
            if (limit == 5) f.export("replace-five-effects")
            f.click("back")
            f.openEffect(ids[1])
            f.ids() shouldBe listOf("remove_one")
            if (limit == 5) f.export("remove-one-effect")
            f.complete("remove_one")
            f.particleSnapshot.activeIds() shouldBe (ids.take(limit).toSet() - ids[1])
            f.openEffect(ids[1])
            f.complete("add_effect")
            f.openEffect(ids[limit])
            f.complete("apply")
            f.particleSnapshot.activeIds() shouldBe setOf(ids[limit])
            f.applyCalls shouldBe 2
            f.click("back")
            f.screen.id shouldBe "help.cosmetics"
        }
    }

    "multi-effect looks preview real removals, block a lossy save and require confirmation to clear" {
        cosmeticsJourney { f ->
            f.slots[0] = f.current().wornLook()
            f.particleSnapshot = f.particleSnapshot.copy(limit = 5, activeCount = 5,
                presets = f.particleSnapshot.presets.mapIndexed { i, option -> option.copy(active = i < 5) })
            val selected = f.particleSnapshot.activeIds()
            f.open()
            f.click("looks")
            f.ids() shouldBe listOf("slot_0", "themes")
            f.body().contains("только один эффект") shouldBe true
            f.export("multi-effect-looks")
            f.click("slot_0")
            ("replace" in f.ids()) shouldBe false
            f.body().contains("Снимутся эффекты") shouldBe true
            f.export("multi-effect-personal-look")
            f.click("back")
            f.click("themes")
            f.click("theme_0")
            val removed = f.body().replace(Regex("\\s+"), " ").substringAfter("Снимутся эффекты")
            for (id in selected) {
                val name = WardrobeCollection.effects.getValue(id)
                removed.contains(name) shouldBe (id != "arc_angler")
            }
            f.export("multi-effect-theme")
            repeat(3) { f.click("back") }
            f.click("effects")
            f.click("reset")
            f.checkEffectRemoval("Снять все эффекты")
            f.export("reset-five-effects")
            val warning = f.body().replace(Regex("\\s+"), " ")
            selected.all { WardrobeCollection.effects.getValue(it) in warning } shouldBe true
            f.click("back")
            f.particleSnapshot.activeIds() shouldBe selected
            f.click("reset")
            f.complete("remove_effect")
            f.particleSnapshot.activeIds() shouldBe emptySet()
            f.particleSnapshot.activeCount shouldBe 0
            f.click("back")
            f.click("looks")
            ("slot_1" in f.ids()) shouldBe true
            f.slots[0]?.particle shouldBe null
        }
    }

    "an active legacy effect can be removed without adding a phantom item to the collection" {
        cosmeticsJourney { f ->
            val count = WardrobeIndex(f.current()).total
            f.slots[0] = f.current().wornLook()
            f.particleSnapshot = f.particleSnapshot.copy(activeCount = 1, legacyId = "legacy_arrows", limit = 5)
            fun checkWarning(operation: String) {
                val warning = f.body().replace(Regex("\\s+"), " ")
                warning.contains("После $operation прежний эффект нельзя выбрать снова") shouldBe true
                warning.contains("legacy_arrows") shouldBe false
            }
            f.open()
            f.click("looks")
            f.ids() shouldBe listOf("slot_0", "themes")
            f.click("slot_0")
            checkWarning("снятия")
            f.export("legacy-personal-look")
            f.click("back")
            f.click("themes")
            f.click("theme_0")
            checkWarning("замены")
            f.export("legacy-theme-card")
            repeat(3) { f.click("back") }
            f.screen.id shouldBe "help.cosmetics"
            f.click("effects")
            f.body().contains("Прежний эффект") shouldBe true
            f.ids().count { it.startsWith("preset_") } shouldBe 6
            WardrobeIndex(f.current()).total shouldBe count
            f.click("preset_0")
            f.ids() shouldBe listOf("apply")
            checkWarning("замены")
            f.export("legacy-replace")
            f.click("back")
            f.particleSnapshot.legacyId shouldBe "legacy_arrows"
            f.click("reset")
            f.checkEffectRemoval()
            checkWarning("снятия")
            f.export("legacy-reset")
            f.complete("remove_effect")
            f.particleSnapshot.activeCount shouldBe 0
            f.particleSnapshot.legacyId shouldBe null
            f.applyCalls shouldBe 0
        }
    }

    "the same native flow visits all backpack models, remembers the selected page and saves position once" {
        cosmeticsJourney { f ->
            f.open()
            f.body().contains("Котёнок") shouldBe true
            f.click("backpacks")
            f.screen.columns shouldBe 3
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

            f.pack = f.pack.copy(design = BackpackDesign.PUMPKIN)
            f.click("backpacks")
            f.screen.columns shouldBe 2
            f.screen.buttons.any { f.plain(it.label) == "✔ Тыква со сладостями ›" } shouldBe true
            f.export("backpacks-long-selected")
            f.click("next")
            f.click("previous")
            f.screen.columns shouldBe 2
            f.designWrites shouldBe 1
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
                extra("wings_enderdragon", "Крылья дракона Края", CosmeticCategory.BODY),
                extra("arc_galaxy_wings", "Галактические Крылья", CosmeticCategory.BODY),
                extra("arc_dreadknight_wings", "Крылья Рыцаря Ужаса", CosmeticCategory.BODY),
                extra("arc_decease_wings", "Крылья Разложения", CosmeticCategory.BODY),
                extra("amogus_balloon", "Воздушный шар «Амогус»", CosmeticCategory.BALLOON),
                extra("ballon_cluster", "Связка шаров", CosmeticCategory.BALLOON),
                extra("locomotive", "Паровоз", CosmeticCategory.BALLOON),
            )
            f.wardrobe = f.wardrobe.copy(entries = (f.wardrobe.entries + extras + blocks).sortedBy { it.entry.name.lowercase() })
            f.wardrobe = f.wardrobe.copy(entries = f.wardrobe.entries.map {
                if (it.entry == f.hat) it.copy(equipped = true) else it
            })
            f.particleSnapshot = f.particleSnapshot.copy(activeCount = 1, presets = f.particleSnapshot.presets.map {
                it.copy(active = it.id == "arc_meadow")
            })
            f.open()
            f.export("full-wardrobe")
            val heading = f.body().lines().indexOfFirst { "Украшения" in it }
            (heading >= 0) shouldBe true
            f.body().lines()[heading + 1].isBlank() shouldBe true
            f.body().lines()[heading + 2].contains("Голова") shouldBe true
            f.checkProgressPanel("Открыто украшений и эффектов", "12 / 61")
            f.screen.columns shouldBe 3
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
            f.screen.columns shouldBe 2
            f.body().contains("Нет открытых предметов") shouldBe true
            f.screen.buttons.any { "Эндерняковые кирпичи" in f.plain(it.label) } shouldBe true
            f.click("item_0")
            f.ids() shouldBe emptyList()
            f.click("back")
            ("next" in f.ids()) shouldBe false
            f.click("back")
            f.screen.id shouldBe "help.cosmetics.catalog.balloon"
            f.click("back")
            f.click("collection")
            f.export("collection")
            f.checkProgressPanel("Открыто украшений и эффектов", "12 / 61")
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
            f.body().lines().any { "Для меня" in it && "Скрыт" in it } shouldBe true
            f.body().contains("Положение") shouldBe false
            f.click("backpacks")
            f.body().contains("Скрыт") shouldBe true
            f.export("backpacks-hidden")
            f.click("visibility")
            f.export("visibility")
            fun ownLabel() = f.plain(f.screen.buttons.single { it.id.value == "show_own" }.label)
            ownLabel() shouldBe "○ Видеть свой рюкзак"
            f.complete("show_own")
            f.preferences shouldBe WardrobePreferences(hideOwnBackpack = false)
            ownLabel() shouldBe "✔ Видеть свой рюкзак"
            f.click("back")
            f.screen.id shouldBe "help.cosmetics.backpacks"
            f.body().contains("Виден") shouldBe true
            f.export("backpacks-visible")
            f.click("back")
            f.screen.id shouldBe "help.cosmetics"
            f.body().lines().any { "Положение" in it && f.pack.position.label in it } shouldBe true
            f.body().contains("Для меня") shouldBe false
            f.export("wardrobe-visible")
            f.click("backpacks")
            f.click("visibility")
            f.complete("show_own")
            f.preferences shouldBe WardrobePreferences(hideOwnBackpack = true)
            ownLabel() shouldBe "○ Видеть свой рюкзак"
            f.complete("show_others")
            f.preferences shouldBe WardrobePreferences(true, true)
            f.complete("visibility")
            f.particleSnapshot.visible shouldBe false
            f.preferences shouldBe WardrobePreferences(true, true)
            f.click("back")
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

    "without CosmeticsCore the wardrobe keeps effects, packs, skins and ready looks without exposing personal slots" {
        cosmeticsJourney { f ->
            val saved = f.current().wornLook()
            f.slots[0] = saved
            f.wardrobe = CosmeticsSnapshot(false)
            every { f.cosmetics.canOpen(f.player) } returns false
            f.skinAccess = true
            f.open()
            f.ids() shouldBe listOf("effects", "backpacks", "skins", "looks", "collection", "visibility")
            f.body().contains("Открыто эффектов") shouldBe true
            f.body().contains("6 / 9") shouldBe true
            f.body().contains("украшени", ignoreCase = true) shouldBe false
            f.body().contains("Не удалось") shouldBe false
            f.plain(f.screen.buttons.single { it.id.value == "looks" }.tooltip).contains("Сохран") shouldBe false
            f.export("wardrobe-no-cosmetics")
            f.click("collection")
            f.checkProgressPanel("Открыто эффектов", "6 / 9")
            f.body().contains("Выберите эффект") shouldBe true
            f.body().contains("Не удалось") shouldBe false
            f.ids() shouldBe listOf("effect_0", "effect_1", "effect_2", "backpacks")
            f.export("collection-no-cosmetics")
            f.click("effect_0")
            f.body().contains("сертификат") shouldBe true
            f.click("back")
            f.click("back")
            repeat(3) { round ->
                f.click("looks")
                f.screen.id shouldBe "help.cosmetics.looks.themes"
                f.ids() shouldBe (0..5).map { "theme_$it" }
                f.body().contains("украшени", ignoreCase = true) shouldBe false
                if (round == 0) f.export("themes-no-cosmetics")
                f.click("theme_0")
                f.ids() shouldBe listOf("apply_look")
                f.body().contains("Украшения") shouldBe false
                f.complete("apply_look")
                f.appliedLook?.cosmetics shouldBe emptySet()
                f.screen.id shouldBe "help.cosmetics.looks.themes"
                f.body().contains("Образ надет") shouldBe true
                f.click("back")
                f.screen.id shouldBe "help.cosmetics"
            }
            f.slots[0] shouldBe saved
            f.closes shouldBe 0
            f.changeCalls shouldBe 0
        }
    }

    "without CosmeticsCore a complete effect collection and removal confirmations do not advertise saved looks" {
        cosmeticsJourney { f ->
            f.wardrobe = CosmeticsSnapshot(false)
            every { f.cosmetics.canOpen(f.player) } returns false
            val presets = WardrobeCollection.effects.map { (id, name) -> ParticlePresetOption(id, name, false) }
            f.particleSnapshot = f.particleSnapshot.copy(presets = presets)
            f.open()
            f.click("collection")
            f.body().contains("Коллекция собрана") shouldBe true
            f.ids() shouldBe listOf("backpacks")
            f.click("back")
            for (count in 1..2) {
                f.particleSnapshot = f.particleSnapshot.copy(limit = 2, activeCount = count,
                    presets = presets.mapIndexed { i, preset -> preset.copy(active = i < count) })
                f.click("effects")
                f.click("reset")
                f.body().contains("Всплеск") shouldBe true
                f.body().contains("Сохранённые образы") shouldBe false
                f.complete("remove_effect")
                f.particleSnapshot.activeCount shouldBe 0
                f.click("back")
            }
        }
    }

    "a failed read of the enabled wardrobe still allows retry without exposing mutation controls" {
        cosmeticsJourney { f ->
            f.wardrobe = CosmeticsSnapshot(false)
            f.open()
            f.body().contains("Ничего не надето") shouldBe false
            f.ids().none { it.startsWith("category_") || it == "equipped" } shouldBe true
            f.ids().contains("effects") shouldBe true
            f.ids().contains("retry") shouldBe true
            f.export("unavailable-wardrobe")
            f.click("collection")
            f.ids().contains("retry") shouldBe true
        }
    }
})

private fun cosmeticsJourney(escapeBack: Boolean = true, decorated: Boolean = true, block: (CosmeticsJourney) -> Unit) {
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
        val settings = HelpCenterConfig.load(root).snapshot().copy(decorationFont = if (decorated) "arc:dialog_ui" else "")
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
            }, f.cosmetics, f.particles, f.service, f.skins)
            f.openSkins = {
                dialogs.beginFlow(player)
                controller.openSkins(player) { controller.open(player) {} }
            }
            f.open = {
                dialogs.beginFlow(player)
                controller.open(player) {}
            }
            f.click = { id ->
                val button = (f.screen.buttons + listOfNotNull(f.screen.exitButton)).single { it.id.value == id }
                button.closeDialogBeforeAction shouldBe false
                val key = f.registration.key(button.id)
                val response = f.skinInput?.let { value -> mockk<DialogResponseView> { every { getText(any()) } returns value } }
                dialogs.onCustomClick(mockk {
                    every { commonConnection } returns connection
                    every { identifier } returns Key.key(key)
                    every { dialogResponseView } returns response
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
    lateinit var openSkins: () -> Unit
    lateinit var click: (String) -> Unit
    var skinInput: String? = null
    var skinAccess = false
    var skinExtras = true
    var skinResult = SkinResult.APPLIED
    var skinPending: CompletableFuture<SkinResult>? = null
    val skinChanges = mutableListOf<SkinChoice>()
    val skins = object : WardrobeSkins {
        override fun allowed(player: Player) = skinAccess
        override fun canUpload(player: Player) = skinAccess && skinExtras
        override fun canClear(player: Player) = skinAccess && skinExtras
        override fun presets() = wardrobePresets
        override fun apply(player: Player, choice: SkinChoice): CompletableFuture<SkinResult> {
            skinChanges += choice
            return skinPending ?: CompletableFuture.completedFuture(skinResult)
        }
    }

    fun submitSkin(value: String, result: SkinResult) {
        skinInput = value
        skinResult = result
        complete("skin_apply")
        skinInput = null
    }

    fun checkSkinIcon(id: String) {
        screen.buttons.single { it.id.value == id }.label.iterable(ComponentIteratorType.DEPTH_FIRST)
            .count { it.font() == Key.key("arc:dialog_button_icons") } shouldBe 1
    }
    var closes = 0
    var changeCalls = 0
    var lastSelection: CosmeticsSnapshot? = null
    var applyCalls = 0
    var pending: CompletableFuture<ParticlePresetChange>? = null
    val hat = CosmeticEntry("cowboy_hat", "Ковбойская шляпа", CosmeticCategory.HAT, "potion:300003")
    val locked = CosmeticEntry("chef_hat", "Колпак повара", CosmeticCategory.HAT, "potion:400006")
    val backpack = CosmeticEntry("red_parrot", "Красный попугай", CosmeticCategory.BODY, "potion:400003")
    val balloon = CosmeticEntry("star_kite", "Воздушный змей «Звезда»", CosmeticCategory.BALLOON, "potion:400016")
    var wardrobe = CosmeticsSnapshot(true, listOf(CosmeticOption(hat, false, true), CosmeticOption(locked, false, false),
        CosmeticOption(backpack, true, true), CosmeticOption(balloon, true, true)),
        mapOf(CosmeticCategory.HAT to 1, CosmeticCategory.BODY to 3, CosmeticCategory.BALLOON to 2), true)
    var particleSnapshot = ParticlePresetsSnapshot(true, WardrobeCollection.effects.entries.take(6).map { (id, name) ->
        ParticlePresetOption(id, name, false)
    }, 0, true)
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
        canSave = storage && wardrobe.available && pack.available && particleSnapshot.available &&
            particleSnapshot.legacyId == null && particleSnapshot.activeCount <= 1,
        storageReady = storage)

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
        every { change(player, any(), any(), any()) } answers {
            changeCalls++
            val entry = secondArg<CosmeticEntry>()
            val equip = thirdArg<Boolean>()
            lastSelection = arg<CosmeticsSnapshot>(3)
            if (lastSelection != wardrobe) return@answers CosmeticChange.CHANGED
            val replaced = if (equip) wardrobe.replacements(entry) else emptyList()
            wardrobe = wardrobe.copy(entries = wardrobe.entries.map {
                when {
                    it.entry == entry -> it.copy(equipped = equip)
                    it in replaced -> it.copy(equipped = false)
                    else -> it
                }
            }.filterNot { it.entry.retired && !it.equipped })
            CosmeticChange.APPLIED
        }
    }

    private fun selectEffects(ids: Set<String>): CompletableFuture<ParticlePresetChange> {
        particleSnapshot = particleSnapshot.copy(activeCount = ids.size, legacyId = null,
            presets = particleSnapshot.presets.map { it.copy(active = it.id in ids) })
        return CompletableFuture.completedFuture(ParticlePresetChange(true, particleSnapshot))
    }

    val particles = mockk<WardrobeParticlesGateway> {
        every { snapshot(player) } answers { particleSnapshot }
        every { applyPreset(player, any(), any()) } answers {
            applyCalls++
            thirdArg<ParticlePresetsSnapshot>() shouldBe particleSnapshot
            pending ?: selectEffects(setOf(secondArg<String>()))
        }
        every { addPreset(player, any(), any()) } answers {
            thirdArg<ParticlePresetsSnapshot>() shouldBe particleSnapshot
            selectEffects(particleSnapshot.activeIds() + secondArg<String>())
        }
        every { removePreset(player, any(), any()) } answers {
            thirdArg<ParticlePresetsSnapshot>() shouldBe particleSnapshot
            selectEffects(particleSnapshot.activeIds() - secondArg<String>())
        }
        every { setVisible(player, any(), any()) } answers {
            thirdArg<ParticlePresetsSnapshot>() shouldBe particleSnapshot
            particleSnapshot = particleSnapshot.copy(visible = secondArg<Boolean>())
            CompletableFuture.completedFuture(ParticlePresetChange(true, particleSnapshot))
        }
        every { reset(player, any()) } answers {
            secondArg<ParticlePresetsSnapshot>() shouldBe particleSnapshot
            selectEffects(emptySet())
        }
        every { close() } returns Unit
    }

    fun ids() = screen.buttons.map { it.id.value }
    fun complete(id: String) {
        click(id)
        paper.performTicks(3)
    }

    fun plain(component: Component): String = PlainTextComponentSerializer.plainText().serialize(component)
        .replace(Regex("[\\p{Co}\uFFFC]"), "").trim()
    fun body(): String = screen.body.joinToString("\n") { plain(it.text) }

    fun openEffect(id: String) {
        val name = WardrobeCollection.effects.getValue(id)
        click(screen.buttons.single { it.id.value.startsWith("preset_") && plain(it.label).endsWith("$name ›") }.id.value)
        plain(screen.title) shouldBe name
    }

    fun checkEffectRemoval(caption: String = "Снять эффект") {
        ids() shouldBe listOf("remove_effect")
        val label = screen.buttons.single().label
        plain(label) shouldBe caption
        val points = PlainTextComponentSerializer.plainText().serialize(label).codePoints().toArray()
        (0xF9044 in points) shouldBe true
        (0xF9060 in points) shouldBe false
    }

    fun checkProgressPanel(label: String, counter: String = "/") {
        val progress = screen.body.single()
        val lines = PlainTextComponentSerializer.plainText().serialize(progress.text).lines()
        val caption = lines.indexOfFirst { it.contains(label) }
        (caption > 0) shouldBe true
        lines[caption].contains(counter) shouldBe true
        val json = GsonComponentSerializer.gson().serialize(progress.text)
        json.contains("arc:dialog_panel_ornate") shouldBe true
        json.contains("arc:dialog_panel_plum") shouldBe false
        // Each violet segment has a left and a right half, whether filled or empty.
        lines[caption + 1].codePoints().filter { it in 0xF9140..0xF9143 }.count() shouldBe 40L
        screen.exitButton?.width shouldBe 200
    }

    /** Compiled screen source for a renderer; deliberately separate from live-client acceptance. */
    fun export(name: String) {
        screen.body.size shouldBe 1
        (screen.body.single().width + 20 <= 427) shouldBe true
        screen.buttons.chunked(screen.columns).forEach { row ->
            (row.sumOf { it.width } + 2 * (row.size - 1) + 20 <= 427) shouldBe true
        }
        val legacy = LegacyComponentSerializer.builder().character('&').hexColors().build()
        val gson = GsonComponentSerializer.gson()
        fun fields(component: (Component) -> Any) = mapOf(
            "title" to component(screen.title), "columns" to screen.columns,
            "body" to screen.body.map { mapOf("text" to component(it.text), "width" to it.width) },
            "inputs" to screen.inputs.map { mapOf("id" to it.id.value, "label" to component(it.label),
                "initial" to it.initial, "width" to it.width) },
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
