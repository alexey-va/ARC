package ru.arc.hooks

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe

class IrisWorldCommandsTest : FreeSpec({
    val canonical = "world_iris_survival"
    val worlds = listOf("world", "survival", "survival_nether")

    "tp and info expose a single Bukkit name, with the Nether still selectable" {
        val expected = listOf("world", canonical, "survival_nether")
        irisSuggestions(worlds, "", "survival", canonical) shouldBe expected
        irisSuggestions(worlds + canonical, "", "survival", canonical) shouldBe expected
        irisSuggestions(expected, "", "survival", canonical) shouldBe expected
    }

    "completion filters the real name and never adds a destination the plugin withheld" {
        irisSuggestions(worlds, "WORLD_IR", "survival", canonical) shouldBe listOf(canonical)
        irisSuggestions(worlds, "surv", "survival", canonical) shouldBe listOf("survival_nether")
        irisSuggestions(listOf("world"), "world_ir", "survival", canonical) shouldBe emptyList()
    }
})
