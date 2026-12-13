package ru.arc.itemcatalog

import org.bukkit.Material
import org.bukkit.configuration.ConfigurationSection
import org.bukkit.configuration.InvalidConfigurationException
import org.bukkit.configuration.file.YamlConfiguration
import ru.arc.weaving.ASSEMBLY_ID
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.Locale
import kotlin.io.path.extension

data class CategoryScanResult(
    val categories: List<RawItemsAdderCategory>,
    val recipeResultItemIds: Set<String>,
    val issues: List<CatalogBuildIssue>,
    val scannedFiles: Int,
    val furnitureRecipes: Map<String, FurnitureRecipe> = emptyMap(),
)

class ItemsAdderCategoryScanner(
    private val maxFiles: Int = 5_000,
    private val maxFileBytes: Long = 2L * 1024L * 1024L,
    private val maxTotalBytes: Long = 64L * 1024L * 1024L,
    private val maxCategories: Int = 5_000,
    private val maxPatternsPerCategory: Int = 5_000,
    private val maxTotalPatterns: Int = 10_000,
    private val maxRecipeResults: Int = 20_000,
    private val maxFurnitureRecipes: Int = 1_000,
) {
    fun scan(contentsRoot: Path, furnitureNamespaces: Set<String> = emptySet()): CategoryScanResult {
        if (!Files.isDirectory(contentsRoot)) {
            return CategoryScanResult(emptyList(), emptySet(), listOf(CatalogBuildIssue("contents_missing", "contents")), 0)
        }

        val files =
            Files.walk(contentsRoot).use { paths ->
                paths
                    .filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }
                    .filter { it.extension.equals("yml", ignoreCase = true) || it.extension.equals("yaml", ignoreCase = true) }
                    .sorted()
                    .limit(maxFiles.toLong() + 1L)
                    .toList()
            }
        val issues = mutableListOf<CatalogBuildIssue>()
        if (files.size > maxFiles) issues += CatalogBuildIssue("file_limit_reached", maxFiles.toString())

        val categories = mutableListOf<RawItemsAdderCategory>()
        val recipeResults = linkedSetOf<String>()
        val furnitureRecipes = linkedMapOf<String, FurnitureRecipe>()
        var scannedFiles = 0
        var scannedBytes = 0L
        var acceptedPatterns = 0
        for (path in files.take(maxFiles)) {
            if (categories.size >= maxCategories) {
                issues += CatalogBuildIssue("category_limit_reached", maxCategories.toString())
                break
            }
            val size = runCatching { Files.size(path) }.getOrElse {
                issues += CatalogBuildIssue("file_unreadable", safeRelative(contentsRoot, path))
                continue
            }
            if (size > maxFileBytes) {
                issues += CatalogBuildIssue("file_too_large", safeRelative(contentsRoot, path))
                continue
            }
            if (scannedBytes + size > maxTotalBytes) {
                issues += CatalogBuildIssue("total_file_size_limit_reached", maxTotalBytes.toString())
                break
            }

            val yaml = YamlConfiguration()
            try {
                yaml.load(path.toFile())
            } catch (_: InvalidConfigurationException) {
                issues += CatalogBuildIssue("invalid_yaml", safeRelative(contentsRoot, path))
                continue
            } catch (_: IOException) {
                issues += CatalogBuildIssue("file_unreadable", safeRelative(contentsRoot, path))
                continue
            }
            scannedFiles++
            scannedBytes += size
            collectRecipeResults(yaml, recipeResults, issues)
            if (furnitureNamespaces.isNotEmpty()) {
                val namespace = yaml.getString("info.namespace")?.trim()?.lowercase(Locale.ROOT)?.takeIf(::validNamespace)
                if (namespace != null && namespace in furnitureNamespaces) {
                    for ((result, recipe) in readFurnitureRecipes(yaml, namespace)) {
                        if (result in furnitureRecipes) continue
                        if (furnitureRecipes.size >= maxFurnitureRecipes) {
                            issues += CatalogBuildIssue("furniture_recipe_limit_reached", maxFurnitureRecipes.toString())
                            break
                        }
                        furnitureRecipes[result] = recipe
                    }
                }
            }

            val section = yaml.getConfigurationSection("categories")
            if (section != null) {
                for (rawId in section.getKeys(false).sorted()) {
                    if (categories.size >= maxCategories) break
                    val id = rawId.trim().lowercase(Locale.ROOT)
                    if (!validCategoryId(id)) {
                        issues += CatalogBuildIssue("invalid_category_id", safeRelative(contentsRoot, path))
                        continue
                    }
                    val root = "categories.$rawId"
                    val rawPatterns = yaml.getList("$root.items").orEmpty().mapNotNull { it?.toString()?.trim() }.filter(String::isNotEmpty)
                    if (rawPatterns.size > maxPatternsPerCategory) {
                        issues += CatalogBuildIssue("category_pattern_limit_reached", id)
                    }
                    val remainingPatterns = (maxTotalPatterns - acceptedPatterns).coerceAtLeast(0)
                    val accepted = rawPatterns.take(minOf(maxPatternsPerCategory, remainingPatterns))
                    if (accepted.size < rawPatterns.size && remainingPatterns < maxPatternsPerCategory) {
                        issues += CatalogBuildIssue("total_pattern_limit_reached", maxTotalPatterns.toString())
                    }
                    acceptedPatterns += accepted.size
                    categories +=
                        RawItemsAdderCategory(
                            id = id,
                            enabled = yaml.getBoolean("$root.enabled", true),
                            name = yaml.getString("$root.name"),
                            iconId = yaml.getString("$root.icon")?.trim(),
                            permission = yaml.getString("$root.permission")?.trim(),
                            itemPatterns = accepted,
                            showAllItems = yaml.getBoolean("$root.show_all_items", false),
                            source = safeRelative(contentsRoot, path),
                        )
                }
            }
        }
        return CategoryScanResult(categories, recipeResults, issues.distinct(), scannedFiles, furnitureRecipes)
    }

    private fun collectRecipeResults(
        yaml: YamlConfiguration,
        recipeResults: MutableSet<String>,
        issues: MutableList<CatalogBuildIssue>,
    ) {
        if (recipeResults.size >= maxRecipeResults) return
        val namespace = yaml.getString("info.namespace")?.trim()?.lowercase(Locale.ROOT)?.takeIf(::validNamespace)
        val recipes = yaml.getConfigurationSection("recipes") ?: return
        recipeTypes@ for (typeId in recipes.getKeys(false).sorted()) {
            val type = recipes.getConfigurationSection(typeId) ?: continue
            for (recipeId in type.getKeys(false).sorted()) {
                if (recipeResults.size >= maxRecipeResults) {
                    issues += CatalogBuildIssue("recipe_result_limit_reached", maxRecipeResults.toString())
                    break@recipeTypes
                }
                val recipe = type.getConfigurationSection(recipeId) ?: continue
                if (!recipe.getBoolean("enabled", true)) continue
                val rawResult = recipe.getString("result.item")?.trim()?.takeIf(String::isNotEmpty) ?: continue
                normalizeRecipeResult(rawResult, namespace)?.let(recipeResults::add)
            }
        }
    }

    private fun normalizeRecipeResult(rawResult: String, namespace: String?): String? {
        val lowered = rawResult.lowercase(Locale.ROOT)
        val namespaced =
            when {
                ':' in lowered -> lowered
                Material.matchMaterial(rawResult) != null -> return null
                namespace != null -> "$namespace:$lowered"
                else -> return null
            }
        return namespaced.takeIf(::validNamespacedId)
    }

    private fun readFurnitureRecipes(yaml: YamlConfiguration, namespace: String): Sequence<Pair<String, FurnitureRecipe>> =
        sequence {
            // Only explicit ARC blueprints belong on the bench. Native recipes stay with ItemsAdder.
            for (recipe in yaml.sections("assembly.blueprints")) {
                val (item, amount) = furnitureResult(recipe, namespace) ?: continue
                val slots = craftingSlots(recipe, namespace) ?: continue
                val rawPermission = recipe.get("permission", "") as? String ?: continue
                val permission = rawPermission.trim().takeIf(String::isNotEmpty)?.let { "ia.user.recipe.$it" }
                if (permission != null && (permission.length > 160 || permission.any { !it.isLetterOrDigit() && it !in "._-*" })) continue
                yield(item to FurnitureRecipe(slots, amount, permission, ASSEMBLY_ID))
            }
            for (weaving in yaml.sections("weaving")) {
                if (weaving.get("enabled", true) != true) continue
                val machine = "$namespace:${weaving.name}"
                if (!validNamespacedId(machine)) continue
                for (trade in weaving.sections("trades_list")) {
                    weavingRecipe(trade, namespace, machine)?.let { yield(it) }
                }
            }
        }

    private fun furnitureResult(section: ConfigurationSection, namespace: String, defaultAmount: Int? = 1): Pair<String, Int>? {
        if (section.get("enabled", true) != true) return null
        val item = (section.get("result.item") as? String)?.trim()?.takeIf { it.length in 1..160 } ?: return null
        val result = normalizeRecipeResult(item, namespace)?.takeIf { it.startsWith("$namespace:") && !it.endsWith(':') } ?: return null
        val amount = furnitureAmount(section.get("result.amount", defaultAmount)) ?: return null
        return result to amount
    }

    private fun craftingSlots(recipe: ConfigurationSection, namespace: String): List<String?>? {
        val rows = recipe.getList("pattern") ?: return null
        if (rows.size !in 1..3) return null
        val ingredients = recipe.getConfigurationSection("ingredients")?.getValues(false) ?: return null
        val slots = MutableList<String?>(9) { null }
        for ((rowIndex, value) in rows.withIndex()) {
            val row = value as? String ?: return null
            if (row.length !in 1..3) return null
            for ((column, symbol) in row.withIndex()) {
                if (symbol == 'X' || symbol == ' ') continue
                slots[rowIndex * 3 + column] = furnitureIngredient(ingredients[symbol.toString()], namespace) ?: return null
            }
        }
        return slots.takeIf { it.any { slot -> slot != null } }
    }

    private fun weavingRecipe(trade: ConfigurationSection, namespace: String, machine: String): Pair<String, FurnitureRecipe>? {
        val (result, amount) = furnitureResult(trade, namespace, defaultAmount = null) ?: return null
        val ingredients = trade.getConfigurationSection("ingredients") ?: return null
        val slotNames = setOf("slot1", "slot2")
        if (ingredients.getKeys(false) != slotNames) return null
        val slots = mutableListOf<String>()
        val costs = mutableListOf<Int>()
        for (slotName in slotNames) {
            val slot = ingredients.getConfigurationSection(slotName) ?: return null
            slots += furnitureIngredient(slot.get("item"), namespace) ?: return null
            costs += furnitureAmount(slot.get("amount")) ?: return null
        }
        return result to FurnitureRecipe(slots, amount, permission = null, machine = machine, costs = costs)
    }

    private fun furnitureIngredient(value: Any?, namespace: String): String? {
        val item = (value as? String)?.trim()?.takeIf { it.length in 1..160 } ?: return null
        if (item.startsWith("minecraft:", ignoreCase = true)) return Material.matchMaterial(item.substringAfter(':'))?.name
        if (':' !in item) Material.matchMaterial(item)?.let { return it.name }
        return normalizeRecipeResult(item, namespace)
    }

    private fun furnitureAmount(value: Any?): Int? = (value as? Int)?.takeIf { it in 1..64 }

    private fun ConfigurationSection.sections(path: String): Sequence<ConfigurationSection> =
        getConfigurationSection(path)?.getValues(false).orEmpty().values.asSequence().filterIsInstance<ConfigurationSection>()

    private fun safeRelative(root: Path, path: Path): String =
        runCatching { root.relativize(path).toString().take(240) }.getOrDefault("unknown")

    private fun validCategoryId(id: String): Boolean =
        id.length in 1..96 && id.all { it.isLetterOrDigit() || it in "_-" }

    private fun validNamespace(value: String): Boolean =
        value.length in 1..64 && value.all { it.isLetterOrDigit() || it in "_.-" }

    private fun validNamespacedId(value: String): Boolean =
        value.length in 3..160 &&
            value.count { it == ':' } == 1 &&
            value.all { it.isLetterOrDigit() || it in "_-./:" }
}
