package ru.arc.itemcatalog

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.nio.file.Files

class ItemsAdderCategoryScannerTest : StringSpec({
    "an unavailable registry after reload cannot authorize an exchange using the previous price" {
        val root = Files.createTempDirectory("arc-weave-reload")
        val ready = java.util.concurrent.atomic.AtomicBoolean(true)
        val gateway = object : ItemsAdderCatalogGateway {
            override val available get() = ready.get()
            override fun contentsRoot() = root
            override fun registeredItemIds() = setOf("pack:loom", "pack:red")
            override fun itemStack(namespacedId: String): org.bukkit.inventory.ItemStack? = null
        }
        val config = ItemsCatalogModuleConfig.load(root).snapshot().copy(enabled = true, furnitureNamespaces = setOf("pack"))
        val service = ItemsCatalogService(io.mockk.mockk(), config, gateway)
        try {
            Files.writeString(root.resolve("fabric.yml"), """
                info: {namespace: pack}
                weaving:
                  loom:
                    trades_list:
                      red:
                        ingredients:
                          slot1: {item: STRING, amount: 24}
                          slot2: {item: RED_DYE, amount: 2}
                        result: {item: red, amount: 1}
            """.trimIndent())
            service.requestRefresh("start")
            io.kotest.assertions.nondeterministic.eventually(kotlin.time.Duration.parse("5s")) {
                service.currentSnapshot()?.furnitureRecipes?.get("pack:red")?.costs shouldBe listOf(24, 2)
            }
            ready.set(false)
            service.requestRefresh("reload")
            service.currentSnapshot()?.furnitureRecipes?.isEmpty() shouldBe true
            service.currentSnapshot()?.registryItemIds?.size shouldBe 2
        } finally {
            service.shutdown()
            root.toFile().deleteRecursively()
        }
    }

    "reads enabled category metadata without scanning outside contents" {
        val root = Files.createTempDirectory("arc-items-catalog-scan")
        try {
            val configs = Files.createDirectories(root.resolve("pack/configs"))
            Files.writeString(
                configs.resolve("categories.yml"),
                """
                info:
                  namespace: pack
                categories:
                  furniture:
                    enabled: true
                    name: "&bМебель"
                    icon: pack:chair
                    permission: ia.menu.seecategory.furniture
                    items:
                      - pack:chair
                      - "pack:*"
                recipes:
                  crafting_table:
                    chair:
                      enabled: true
                      result:
                        item: pack:chair
                    local_table:
                      enabled: true
                      result:
                        item: table
                    disabled_lamp:
                      enabled: false
                      result:
                        item: pack:lamp
                    vanilla_result:
                      result:
                        item: STONE
                """.trimIndent(),
            )

            val result = ItemsAdderCategoryScanner().scan(root)

            result.scannedFiles shouldBe 1
            result.issues shouldBe emptyList()
            result.recipeResultItemIds shouldContainExactly setOf("pack:chair", "pack:table")
            result.categories.single().let { category ->
                category.id shouldBe "furniture"
                category.itemPatterns shouldContainExactly listOf("pack:chair", "pack:*")
                category.source shouldBe "pack/configs/categories.yml"
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    "skips malformed and oversized yaml while retaining valid categories" {
        val root = Files.createTempDirectory("arc-items-catalog-bounds")
        try {
            Files.writeString(root.resolve("bad.yml"), "categories: [")
            Files.writeString(root.resolve("large.yml"), "#".repeat(256))
            Files.writeString(
                root.resolve("valid.yml"),
                """
                categories:
                  valid:
                    items: [pack:item]
                """.trimIndent(),
            )

            val result = ItemsAdderCategoryScanner(maxFileBytes = 128).scan(root)

            result.categories.map { it.id } shouldContainExactly listOf("valid")
            result.issues.map { it.code }.toSet() shouldBe setOf("invalid_yaml", "file_too_large")
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    "does not follow yaml symlinks outside the contents root" {
        val root = Files.createTempDirectory("arc-items-catalog-symlink")
        val outside = Files.createTempFile("arc-items-catalog-outside", ".yml")
        try {
            Files.writeString(outside, "categories: {escaped: {items: [pack:item]}}")
            Files.createSymbolicLink(root.resolve("escaped.yml"), outside)

            val result = ItemsAdderCategoryScanner().scan(root)

            result.scannedFiles shouldBe 0
            result.categories shouldBe emptyList()
        } finally {
            root.toFile().deleteRecursively()
            Files.deleteIfExists(outside)
        }
    }

    "bounds the total number of category patterns" {
        val root = Files.createTempDirectory("arc-items-catalog-patterns")
        try {
            Files.writeString(
                root.resolve("categories.yml"),
                "categories: {icons: {items: [pack:one, pack:two]}}",
            )

            val result = ItemsAdderCategoryScanner(maxTotalPatterns = 1).scan(root)

            result.categories.single().itemPatterns shouldContainExactly listOf("pack:one")
            result.issues.map { it.code } shouldContainExactly listOf("total_pattern_limit_reached")
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    "bounds indexed recipe results" {
        val root = Files.createTempDirectory("arc-items-catalog-recipes")
        try {
            Files.writeString(
                root.resolve("recipes.yml"),
                """
                info: {namespace: pack}
                recipes:
                  crafting_table:
                    one: {result: {item: pack:one}}
                    two: {result: {item: pack:two}}
                """.trimIndent(),
            )

            val result = ItemsAdderCategoryScanner(maxRecipeResults = 1).scan(root)

            result.recipeResultItemIds shouldContainExactly setOf("pack:one")
            result.issues.map { it.code } shouldContainExactly listOf("recipe_result_limit_reached")
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    "only explicit assembly plans enter the book and native recipes remain separate" {
        val root = Files.createTempDirectory("arc-items-catalog-furniture")
        try {
            Files.writeString(
                root.resolve("furniture.yml"),
                """
                info: {namespace: pack}
                recipes:
                  crafting_table:
                    unrelated:
                      ingredients: {A: STICK}
                      pattern: ['AAA']
                      result: {item: native_table}
                assembly:
                  blueprints:
                    chair:
                      permission: pack.craft
                      ingredients: {W: pack:fabric, P: 'minecraft:oak_planks', S: string}
                      pattern: ['WX', ' P ', 'SXS']
                      result: {item: chair, amount: 2}
                    invalid_pattern:
                      ingredients: {S: STRING}
                      pattern: ['SQX']
                      result: {item: pack:invalid_pattern}
                    disabled:
                      enabled: false
                      ingredients: {S: STRING}
                      pattern: ['SXX']
                      result: {item: pack:disabled}
                    table:
                      ingredients: {P: OAK_PLANKS}
                      pattern: ['PPP']
                      result: {item: pack:table}
                """.trimIndent(),
            )
            Files.writeString(
                root.resolve("other.yml"),
                """
                info: {namespace: other}
                recipes:
                  crafting_table:
                    table:
                      ingredients: {P: OAK_PLANKS}
                      pattern: ['PPP']
                      result: {item: other:table}
                """.trimIndent(),
            )

            val scanner = ItemsAdderCategoryScanner()
            val result = scanner.scan(root, setOf("pack"))
            scanner.scan(root).furnitureRecipes shouldBe emptyMap()
            result.issues shouldBe emptyList()
            result.recipeResultItemIds shouldBe setOf("pack:native_table", "other:table")
            result.furnitureRecipes.keys shouldBe setOf("pack:chair", "pack:table")
            val chair =
                FurnitureRecipe(
                    slots = listOf("pack:fabric", null, null, null, "OAK_PLANKS", null, "STRING", null, "STRING"),
                    amount = 2,
                    permission = "ia.user.recipe.pack.craft",
                    machine = "furnituresplus:assembly_bench",
                )
            result.furnitureRecipes["pack:chair"] shouldBe chair

            val capped = ItemsAdderCategoryScanner(maxFurnitureRecipes = 1).scan(root, setOf("pack"))
            capped.furnitureRecipes shouldBe mapOf("pack:chair" to chair)
            capped.recipeResultItemIds shouldBe result.recipeResultItemIds
            capped.issues.map { it.code } shouldContainExactly listOf("furniture_recipe_limit_reached")
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    "reads two ARC weaving ingredients with quantities independent of crafting slots" {
        val root = Files.createTempDirectory("arc-items-catalog-weaving")
        try {
            Files.writeString(
                root.resolve("weaving.yml"),
                """
                info: {namespace: pack}
                weaving:
                  loom:
                    trades_list:
                      cloth:
                        ingredients:
                          slot2: {item: RED_DYE, amount: 2}
                          slot1: {item: STRING, amount: 16}
                        result: {item: cloth, amount: 3}
                      incomplete:
                        ingredients:
                          slot1: {item: STRING, amount: 16}
                        result: {item: incomplete, amount: 3}
                      missing_cost:
                        ingredients:
                          slot1: {item: STRING}
                          slot2: {item: BLUE_DYE, amount: 1}
                        result: {item: missing_cost, amount: 3}
                      oversized:
                        ingredients:
                          slot1: {item: STRING, amount: 65}
                          slot2: {item: BLUE_DYE, amount: 1}
                        result: {item: oversized, amount: 3}
                items:
                  loom:
                    behaviours:
                      block_trade_machine:
                        trades_list:
                          native:
                            ingredients:
                              slot1: {item: STRING, amount: 3}
                              slot2: {item: GREEN_DYE, amount: 1}
                            result: {item: native, amount: 3}
                """.trimIndent(),
            )

            val result = ItemsAdderCategoryScanner().scan(root, setOf("pack"))

            result.recipeResultItemIds shouldBe emptySet()
            result.furnitureRecipes shouldBe
                mapOf("pack:cloth" to FurnitureRecipe(listOf("STRING", "RED_DYE"), 3, null, "pack:loom", listOf(16, 2)))
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    "keeps only recipes with visible registered results and custom inputs" {
        val registry = setOf("pack:chair", "pack:secret_chair", "pack:fabric", "pack:stool", "pack:loom", "pack:other_fabric")
        val visible =
            ItemsCatalogPlanner.plan(
                emptyList(),
                registry,
                emptyList(),
                hiddenItemPatterns = listOf("pack:secret_*"),
            ).snapshot.registryItemIds
        val chair = FurnitureRecipe(listOf("pack:fabric") + List(8) { null }, 1, null)
        val fabric = FurnitureRecipe(listOf("STRING", "RED_DYE"), 3, null, "pack:loom", listOf(16, 1))
        val recipes =
            mapOf(
                "pack:chair" to chair,
                "pack:secret_chair" to chair,
                "pack:unregistered_chair" to chair,
                "pack:stool" to chair.copy(slots = listOf("pack:secret_chair") + List(8) { null }),
                "pack:fabric" to fabric,
                "pack:other_fabric" to fabric.copy(machine = "pack:unregistered_loom"),
            )

        filterFurnitureRecipes(recipes, visible) shouldBe mapOf("pack:chair" to chair, "pack:fabric" to fabric)
    }
})
