package ru.arc.hooks.elitemobs

import com.google.gson.GsonBuilder
import java.nio.file.Files
import java.nio.file.Path
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import ru.arc.paper.menu.PaperDialogScreen

/** Resolve the same translation argument the client selects with or without the current pack. */
internal class DungeonAtlasTestText(private val art: Boolean = false) {
    private val plain = PlainTextComponentSerializer.plainText()

    fun visible(node: Component): Component {
        if (node is TranslatableComponent && node.key() == "arc.ui.dungeons.atlas") {
            check(node.fallback() == "%s" && node.arguments().size == 2)
            return visible(node.arguments()[if (art) 1 else 0].value() as Component)
        }
        return node.children(node.children().map(::visible))
    }

    fun serialize(component: Component) = plain.serialize(visible(component))
}

/** Native-client replay and the legacy report share the same production components. */
internal fun exportDungeonScreens(area: String, selected: List<PaperDialogScreen>) {
    val unresolved = Regex("<[a-z][A-Za-z0-9_-]*>")
    val legacy = LegacyComponentSerializer.builder().character('&').hexColors().useUnusualXRepeatedCharacterHexFormat().build()
    val content = linkedMapOf<String, Map<String, String>>()
    val glyphs = sortedMapOf<String, MutableSet<Int>>()
    val art = DungeonAtlasTestText(art = true)
    fun encoded(component: Component): String {
        fun visit(node: Component, inherited: String) {
            val font = node.font()?.asString() ?: inherited
            (node as? TextComponent)?.content()?.codePoints()?.forEach { point ->
                if (Character.getType(point) == Character.PRIVATE_USE.toInt()) glyphs.getOrPut(font) { sortedSetOf() } += point
            }
            node.children().forEach { visit(it, font) }
        }
        val visible = art.visible(component)
        visit(visible, "minecraft:default")
        return legacy.serialize(visible)
    }
    val presented = selected.map { DungeonAtlas.present(it, back = it.id !in setOf("dungeon.main", "dungeon.panel")) }
    val meta = presented.mapIndexed { index, screen ->
        val group = "screen_$index"
        content[group] = buildMap {
            put("title", encoded(screen.title))
            screen.body.forEachIndexed { i, body -> put("body_$i", encoded(body.text)) }
            screen.inputs.forEachIndexed { i, input -> put("input_$i", encoded(input.label)); put("initial_$i", input.initial) }
            screen.buttons.forEachIndexed { i, button -> put("button_$i", encoded(button.label)); put("tip_$i", encoded(button.tooltip)) }
            screen.exitButton?.let { put("exit", encoded(it.label)) }
        }
        mapOf("source" to group, "id" to "${screen.id}-$index", "columns" to screen.columns,
            "body" to screen.body.mapIndexed { i, body -> mapOf("key" to "body_$i", "width" to body.width) },
            "buttons" to screen.buttons.mapIndexed { i, button -> mapOf("id" to button.id.value, "key" to "button_$i", "tip" to "tip_$i", "width" to button.width) },
            "inputs" to screen.inputs.mapIndexed { i, input -> mapOf("key" to "input_$i", "initial" to "initial_$i", "width" to input.width, "maxLength" to input.maxLength) },
            "exit" to screen.exitButton?.let { mapOf("width" to it.width) })
    }
    val path = Path.of("build/reports/dungeon-$area/content.json")
    Files.createDirectories(path.parent)
    Files.writeString(path.resolveSibling("components.json"), GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create().toJson(
        presented.mapIndexed { index, screen ->
            fun component(value: Component): com.google.gson.JsonElement {
                for (art in listOf(false, true)) {
                    val visible = DungeonAtlasTestText(art).serialize(value)
                    check(!unresolved.containsMatchIn(visible)) { "Unresolved placeholder on ${screen.id} in $visible" }
                }
                return GsonComponentSerializer.gson().serializeToTree(value)
            }
            "${screen.id}-$index" to mapOf(
            "id" to screen.id, "body" to screen.body.map {
                mapOf("text" to component(it.text), "width" to it.width)
            }, "actions" to screen.buttons.map { it.id.value },
            "columns" to screen.columns, "title" to component(screen.title),
            "buttons" to screen.buttons.map { mapOf("label" to component(it.label), "width" to it.width, "tooltip" to component(it.tooltip)) },
            "exit" to screen.exitButton?.let { mapOf("id" to it.id.value, "text" to component(it.label), "width" to it.width) },
            "numbers" to screen.numberInputs.map { mapOf("id" to it.id.value, "label" to component(it.label), "width" to it.width,
                "start" to it.start, "end" to it.end, "initial" to it.initial, "step" to it.step) },
            "inputs" to screen.inputs.map { mapOf("label" to component(it.label), "id" to it.id.value, "initial" to it.initial, "width" to it.width) },
        ) }.toMap(),
    ))
    Files.writeString(path, GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create().toJson(mapOf("content" to content, "screens" to meta,
        "glyphs" to glyphs.flatMap { (font, points) -> points.map { mapOf("character" to Character.toString(it), "provider" to font) } })))
}
