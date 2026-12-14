package ru.arc.garden

import com.google.gson.Gson
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import net.momirealms.customcrops.api.core.mechanic.crop.CropConfig
import net.momirealms.customcrops.api.core.mechanic.crop.CropStageConfig
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogRuntime
import ru.arc.paper.menu.PaperDialogScreen
import java.nio.file.Files
import java.nio.file.Path

class GardenJournalTest : FunSpec({
    val crops = gardenCrops { id ->
        val points = when (id) {
            "strawberry", "tomato", "pepper" -> 5
            "apple", "grape", "pitaya", "blueberry", "cherry" -> 8
            else -> 3
        }
        val stages = if (points == 8) listOf(0, 2, 5, 8) else listOf(0, 1, 2, points)
        CropConfig.builder().id(id).maxPoints(points).stages(stages.map {
            CropStageConfig.builder().point(it).stageID("customcrops:${id}_$it")
        }).build()
    }
    val known = setOf("blueberry", "pineapple", "tomato", "chinese_cabbage", "retired")
    val click = mockk<PaperDialogClickContext>()

    test("public reference covers every crop and uses only available discoveries and live growth points") {
        crops.size shouldBe 15
        crops.take(3).map { it.id } shouldBe listOf("strawberry", "blueberry", "cherry")
        crops.take(3).map { it.repeatPoints } shouldBe listOf(4, 6, 6)
        gardenPlantLabel("apple") shouldBe "Яблоня"
        gardenPlantLabel("redpacket") shouldBe null
        lateinit var route: GardenPages.() -> PaperDialogScreen
        val book = GardenPages(crops, known, true, 180) { route = it }
        fun PaperDialogScreen.follow(action: String): PaperDialogScreen {
            action(action).onClick.handle(click)
            return book.route()
        }
        val home = book.home(null) {}
        home.contents() shouldContain "4 / 15"
        home.buttons.none { it.id.value == "rename" } shouldBe true
        inspect("home", home)
        val seen = mutableListOf<String>()
        var page = home.follow("catalog")
        for (number in 1..3) {
            val reopen = route
            page.id shouldBe "garden.catalog"
            plain(page.title) shouldContain "$number / 3"
            inspect("catalog-$number", page)
            val (items, navigation) = page.buttons.partition { it.id.value.startsWith("crop_") }
            items.size shouldBe if (number == 3) 3 else 6
            items + navigation shouldBe page.buttons
            navigation.map { it.id.value } shouldBe listOfNotNull(
                "previous".takeIf { number > 1 }, "next".takeIf { number < 3 },
            )
            for (item in items) {
                val id = item.id.value.removePrefix("crop_")
                seen += id
                plain(item.label).startsWith("✔ ") shouldBe (id in known)
                val entry = page.follow(item.id.value)
                entry.id shouldBe "garden.crop.$id"
                val crop = crops.single { it.id == id }
                plain(entry.title) shouldBe crop.label
                entry.contents() shouldContain crop.seed
                entry.contents() shouldContain if (id == "apple") "Свежие яблоки" else "Урожай с грядок"
                if (id == "strawberry") entry.contents() shouldContain "4 шага · около 12 мин"
                if (id == "blueberry") entry.contents() shouldContain "6 шагов · около 18 мин"
                inspect("crop-$id", entry)
                page = book.reopen()
                plain(page.title) shouldContain "$number / 3"
            }
            if (number < 3) page = page.follow("next")
        }
        seen shouldBe crops.map { it.id }
        plain(page.follow("previous").title) shouldContain "2 / 3"
    }

    test("first visit, all discoveries, missing registry and shop, and a held variety have distinct valid actions") {
        lateinit var route: GardenPages.() -> PaperDialogScreen
        val book = GardenPages(crops, emptySet(), false) { route = it }
        val home = book.home(null) {}
        home.contents() shouldContain "0 / 15"
        inspect("start-home", home)
        home.action("start").onClick.handle(click)
        book.route().buttons.none { it.id.value == "shop" } shouldBe true
        val empty = GardenPages(gardenCrops { null }, known, false) { route = it }
        val unavailable = empty.home(null) {}
        inspect("registry-empty-home", unavailable)
        unavailable.contents() shouldContain "временно недоступен"
        unavailable.contents().contains("Купите") shouldBe false
        unavailable.action("catalog").onClick.handle(click)
        val missing = empty.route()
        inspect("registry-empty-catalog", missing)
        missing.buttons.isEmpty() shouldBe true
        missing.contents() shouldContain "недоступен"
        val all = GardenPages(crops, crops.map { it.id }.toSet(), true) { route = it }
        val title = "Черничная поляна-2026"
        var named: String? = null
        val held = all.home(title) { named = it }
        held.contents() shouldContain "15 / 15"
        held.contents() shouldContain title
        held.action("rename").onClick.handle(click)
        named shouldBe title
        inspect("named-home", held)
        held.action("catalog").onClick.handle(click)
        val catalog = all.route()
        catalog.contents() shouldContain "открыли все"
        inspect("catalog-complete", catalog)
        catalog.action("crop_cherry").onClick.handle(click)
        all.route().contents().contains(" мин") shouldBe false
    }

    test("tools, shop handoff, first harvest and variety care stay connected through native actions") {
        lateinit var route: GardenPages.() -> PaperDialogScreen
        val book = GardenPages(crops, known, true, 180) { route = it }
        val home = book.home(null) {}
        for (id in listOf("start", "care", "tools", "trade", "breeding", "propagate")) {
            val from = if (id == "propagate") {
                home.action("breeding").onClick.handle(click)
                book.route()
            } else home
            from.action(id).onClick.handle(click)
            val screen = book.route()
            screen.id shouldBe "garden.$id"
            if (id in setOf("start", "tools", "care")) screen.action("shop").closeDialogBeforeAction shouldBe true
            if (id == "trade") screen.contents() shouldContain "/ah sell"
            if (id == "propagate") screen.contents() shouldContain "Назвать сорт"
            inspect(id, screen)
        }
    }

    test("all nine pair previews update one visit and retain the mother's species and donor's hue") {
        lateinit var route: GardenPages.() -> PaperDialogScreen
        val book = GardenPages(crops, known, true, 180) { route = it }
        book.home(null) {}.action("breeding").onClick.handle(click)
        book.route().action("example").onClick.handle(click)
        val seen = mutableSetOf<String>()
        repeat(3) { row ->
            repeat(3) { column ->
                val mother = GardenSpecies.entries[(2 + row) % 3]
                val donor = GardenSpecies.entries[(1 + column) % 3]
                val screen = book.route()
                screen.id shouldBe "garden.example"
                val expected = "${mother.label} «${donor.epithet} ${mother.noun}»"
                screen.contents() shouldContain expected
                screen.contents() shouldContain donor.hue
                screen.contents() shouldContain mother.pattern
                seen += expected
                inspect("pair-$row-$column", screen)
                screen.action("donor").onClick.handle(click)
            }
            book.route().action("mother").onClick.handle(click)
        }
        seen.size shouldBe 9
    }

    test("rename rejects changed slots, substituted seeds and invalid names, preserves the draft and returns once on success") {
        val player = mockk<Player>()
        val original = mockk<ItemStack>()
        val snapshot = mockk<ItemStack>()
        val other = mockk<ItemStack>()
        var held = original
        var slot = 4
        every { player.server.pluginManager.isPluginEnabled("LuckPerms") } returns false
        every { player.inventory.heldItemSlot } answers { slot }
        every { player.inventory.itemInMainHand } answers { held }
        every { original.clone() } returns snapshot
        every { snapshot.isSimilar(any()) } answers { firstArg<ItemStack>() === original }
        val dialogs = mockk<PaperDialogRuntime>()
        val screens = mutableListOf<PaperDialogScreen>()
        every { dialogs.openInFlow(player, capture(screens), null, any(), false) } returns Unit
        every { dialogs.back(player) } returns true
        var saved = 0
        var permitted = false
        val before = "Лазурная заря"
        val proposed = "Вишнёвое лето"
        nameVariety(player, before, dialogs) { who, previous, name ->
            who shouldBe player
            previous shouldBe before
            name shouldBe proposed
            saved++
            permitted
        }
        val form = screens.single()
        form.inputs.single().maxLength shouldBe 22
        form.inputs.single().initial shouldBe before
        inspect("rename", form)
        fun submit(name: String?) {
            val context = mockk<PaperDialogClickContext>()
            every { context.text(PaperDialogInputId.of("variety")) } returns name
            screens.last().action("save").onClick.handle(context)
        }
        for (name in listOf(null, "Ж", "12сорт", "<red>", "a".repeat(23), "Сорт-")) {
            submit(name)
            screens.last().contents() shouldContain "символы"
            screens.last().id shouldBe form.id
        }
        screens.last().inputs.single().initial shouldBe "Сорт-"
        inspect("rename-invalid", screens.last())
        slot++
        submit(proposed)
        screens.last().inputs.single().initial shouldBe proposed
        slot--
        held = other
        submit(proposed)
        screens.last().contents() shouldContain "исходный предмет"
        saved shouldBe 0
        held = original
        submit(proposed)
        saved shouldBe 1
        screens.last().contents() shouldContain "Не удалось"
        verify(exactly = 0) { dialogs.back(player) }
        permitted = true
        submit(proposed)
        saved shouldBe 2
        verify(exactly = 1) { dialogs.back(player) }
        verify(exactly = 0) { dialogs.close(player) }
    }
})

private fun PaperDialogScreen.action(name: String) = buttons.single { it.id.value == name }
private fun plain(component: Component) = PlainTextComponentSerializer.plainText().serialize(component).replace(Regex("\\p{Co}"), "")
private fun PaperDialogScreen.contents() = body.joinToString("\n") { plain(it.text) }

private fun inspect(name: String, screen: PaperDialogScreen) {
    screen.exitButton shouldBe null
    screen.canCloseWithEscape shouldBe true
    screen.buttons.forEach {
        val width = requireNotNull(DialogTextLayout.naturalWidth(it.label)) { plain(it.label) }
        (width in 1..it.width - 4) shouldBe true
        plain(it.tooltip).isNotBlank() shouldBe true
        it.closeDialogBeforeAction shouldBe (it.id.value == "shop")
    }
    val serializer = GsonComponentSerializer.gson()
    fun json(value: Component) = serializer.serializeToTree(value)
    screen.body.any { serializer.serialize(it.text).contains("arc:dialog_panel_evergreen") } shouldBe true
    val dir = System.getenv("GARDEN_DIALOG_PREVIEW")?.let(Path::of) ?: return
    Files.createDirectories(dir)
    val export = mapOf(
        "title" to json(screen.title), "columns" to screen.columns,
        "body" to screen.body.map { mapOf("contents" to json(it.text), "width" to it.width) },
        "inputs" to screen.inputs.map { mapOf("label" to json(it.label), "initial" to it.initial, "width" to it.width) },
        "buttons" to screen.buttons.map { mapOf("label" to json(it.label), "tooltip" to json(it.tooltip), "width" to it.width) },
    )
    Files.writeString(dir.resolve("$name.json"), Gson().toJson(export))
}
