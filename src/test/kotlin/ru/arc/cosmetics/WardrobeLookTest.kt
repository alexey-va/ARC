package ru.arc.cosmetics

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.bukkit.permissions.PermissionDefault
import org.bukkit.plugin.PluginDescriptionFile
import ru.arc.backpacks.BackpackDesign
import ru.arc.backpacks.BackpackPosition
import ru.arc.backpacks.WardrobeBackpack
import ru.arc.backwings.BackWing

class WardrobeLookTest : StringSpec({
    "all three slots store a canonical recipe that can be read with a different catalog" {
        (0 until WardrobeLook.SLOT_COUNT).map { WardrobeLook.key(it) } shouldBe
            listOf("arc-wardrobe-look-1", "arc-wardrobe-look-2", "arc-wardrobe-look-3")
        shouldThrow<IllegalArgumentException> { WardrobeLook.key(-1) }
        shouldThrow<IllegalArgumentException> { WardrobeLook.key(3) }

        val catalog = CosmeticsSnapshot(true, listOf(option("witch_hat", CosmeticCategory.HAT)))
        val look = WardrobeLook.create(setOf("witch_hat", "star_kite", BackWing.GALAXY.cosmeticId), "arc_angel",
            BackpackDesign.PORTAL, BackpackPosition.TRAIL, catalog)
        val encoded = "1|arc_galaxy_wings,star_kite,witch_hat|arc_angel|portal|trail"
        look.encode() shouldBe encoded
        WardrobeLook.decode(encoded, CosmeticsSnapshot(true)) shouldBe look
        WardrobeLook.decode("1||||", catalog) shouldBe
            WardrobeLook.create(emptySet(), null, null, null, catalog)
    }

    "retiring a cosmetic bag preserves the saved hat, effect and the real backpack" {
        val catalog = CosmeticsSnapshot(true, listOf(option("witch_hat", CosmeticCategory.HAT)))
        for (old in listOf("backpack", "leather_backpack")) {
            val encoded = "1|$old,witch_hat|arc_frost|portal|trail"
            val restored = requireNotNull(WardrobeLook.decode(encoded, catalog))
            restored.encode() shouldBe "1|witch_hat|arc_frost|portal|trail"
            restored.target(catalog) shouldBe setOf("witch_hat")
            WardrobeLook.decode("1|$old,$old,witch_hat|arc_frost|portal|trail", catalog) shouldBe null
        }
    }

    "a malformed or unsupported recipe is rejected instead of losing part of its selection" {
        val catalog = CosmeticsSnapshot(true)
        listOf(
            null, "2||||", "1|||portal|", "1||||front", "1|||old_design|back", "1|||portal|unknown",
            "1|||portal|back|extra", "1||angel||", "1|a b|||", "1|a,a|||", "1|b,a|||", "1|a,b,c,d,e,f,g|||",
            "1|${"a".repeat(90)},${"b".repeat(90)}|||",
        ).forEach { WardrobeLook.decode(it, catalog) shouldBe null }
    }

    "new looks keep the real backpack design and skip legacy decorative bags" {
        val snapshot = WardrobeSnapshot(
            CosmeticsSnapshot(true, listOf(
                option("cowboy_hat", CosmeticCategory.HAT, equipped = true),
                option("backpack", CosmeticCategory.BODY, equipped = true, owned = false),
                option("leather_backpack", CosmeticCategory.BODY, equipped = true, owned = false),
            )), ParticlePresetsSnapshot(true), WardrobeBackpack(true, BackpackDesign.PORTAL, BackpackPosition.TRAIL),
            emptyList(), emptyList(), WardrobePreferences(), backpackObscured = false, canSave = true,
        )
        snapshot.wornLook().encode() shouldBe "1|cowboy_hat||portal|trail"
    }

    "themes omit inaccessible accessories and choose backpack styles only when a backpack is worn" {
        val catalog = CosmeticsSnapshot(true, listOf(
            option(BackWing.GALAXY.cosmeticId, CosmeticCategory.BODY, owned = false),
            option("star_kite", CosmeticCategory.BALLOON),
        ))
        val themes = WardrobeCollection.themes(catalog, worn = true)
        themes.map { it.particle } shouldBe listOf("arc_angler", "arc_wayfarer", "arc_frost", "arc_meadow", "arc_ember", "arc_petals")
        val wayfarer = themes.single { it.particle == "arc_wayfarer" }
        wayfarer.cosmetics shouldBe setOf("star_kite")
        wayfarer.design shouldBe BackpackDesign.PORTAL
        wayfarer.position shouldBe BackpackPosition.TRAIL
        wayfarer.encode() shouldBe null
        WardrobeCollection.themes(catalog, worn = false) shouldBe themes.map { it.copy(design = null, position = null) }
    }

    "a themed hat and wings replace equivalent slots while a saved look restores the exact set" {
        val catalog = CosmeticsSnapshot(true, listOf(
            option("chef_hat", CosmeticCategory.HAT, equipped = true),
            option("witch_hat", CosmeticCategory.HAT),
            option(BackWing.DREADKNIGHT.cosmeticId, CosmeticCategory.BODY, equipped = true),
            option(BackWing.GALAXY.cosmeticId, CosmeticCategory.BODY),
            option("red_parrot", CosmeticCategory.BODY, equipped = true),
            option("star_kite", CosmeticCategory.BALLOON, equipped = true),
        ))
        val selection = setOf("witch_hat", BackWing.GALAXY.cosmeticId)
        val look = WardrobeLook.create(selection, null, null, null, catalog)
        look.target(catalog) shouldBe selection
        look.copy(theme = true).target(catalog) shouldBe selection
    }

    "the starter role grants exactly six visible wearable accessories and no item wings or editor rights" {
        val resource = requireNotNull(WardrobeLookTest::class.java.classLoader.getResourceAsStream("plugin.yml"))
        val descriptor = resource.bufferedReader().use(::PluginDescriptionFile)
        val permission = descriptor.permissions.single { it.name == "arc.wardrobe.starter" }
        permission.default shouldBe PermissionDefault.TRUE
        val ids = setOf("red_parrot", "star_kite", "snow_fox_sleeping", "cowboy_hat", "witch_hat", "squirrel_tail")
        WardrobeCollection.starterAccessories shouldBe ids
        permission.children shouldBe ids.flatMap { id ->
            listOf("cosmeticscore.user.cosmetics.seeingui.$id", "cosmeticscore.user.cosmetics.wear.$id")
        }.associateWith { true }
    }

    "cycling the starter themes never piles up accessories or takes away unrelated equipment" {
        val extras = WardrobeCollection.starterAccessories
        val initial = extras.map { id ->
            option(id, when (id) {
                "star_kite" -> CosmeticCategory.BALLOON
                "red_parrot", "squirrel_tail" -> CosmeticCategory.BODY
                else -> CosmeticCategory.HAT
            })
        } + option("locomotive", CosmeticCategory.BALLOON, equipped = true)
        var current = CosmeticsSnapshot(true, initial)
        val themes = WardrobeCollection.themes(current, worn = false)
        themes.flatMap { it.cosmetics }.toSet() shouldBe extras
        for (theme in themes + themes.first()) {
            theme.cosmetics.size shouldBe 1
            val target = theme.target(current)
            target shouldBe theme.cosmetics + "locomotive"
            current = current.copy(entries = initial.map { it.copy(equipped = it.entry.id in target) })
        }
    }

    "only known bulky cosmetics obstruct the back and personal visibility settings round trip" {
        val bulky = BackWing.entries.map { it.cosmeticId } + listOf("wings_enderdragon", "leather_backpack", "backpack", "bee_nest")
        for (id in bulky) WardrobeVisibility.blockedBy(setOf(id)) shouldBe true
        WardrobeVisibility.blockedBy(setOf("red_parrot", "squirrel_tail", "star_kite")) shouldBe false

        val preferences = mapOf(
            "shown" to WardrobePreferences(hideOwnBackpack = false),
            "own" to WardrobePreferences(hideOwnBackpack = true),
            "others" to WardrobePreferences(hideOwnBackpack = false, hideOtherBackpacks = true),
            "both" to WardrobePreferences(hideOwnBackpack = true, hideOtherBackpacks = true),
        )
        for ((key, value) in preferences) {
            value.encode() shouldBe key
            WardrobePreferences.from(key) shouldBe value
        }
        WardrobePreferences.from(null).hideOwnBackpack shouldBe true
        WardrobePreferences.from("future-setting") shouldBe WardrobePreferences()
    }
})

private fun option(id: String, category: CosmeticCategory, equipped: Boolean = false, owned: Boolean = true) =
    CosmeticOption(CosmeticEntry(id, id, category), equipped, owned)
