package ru.arc.helpcenter

import com.google.gson.Gson

internal val PylonItem.isFluid get() = id.startsWith("fluid:")

internal data class PylonIngredient(val id: String, val name: String, val amount: String) {
    val quantity get() = if (amount.all(Char::isDigit)) "× $amount" else amount
    val label get() = if (amount.all(Char::isDigit)) "$name × $amount" else "$name · $amount"
}

/** Each non-blank cell is a one-based index. Amounts in the legend are totals for one craft. */
internal data class PylonRecipe(
    val id: String,
    val type: String,
    val station: String,
    val result: String,
    val resultName: String,
    val count: Int,
    val ingredients: List<PylonIngredient>,
    val shape: List<String>,
    val notes: List<String>,
    val stationId: String?,
    val chance: String?,
) {
    val amount get() = if (result.startsWith("fluid:")) "$count мВ" else "$count шт."
    val output get() = when {
        result.startsWith("fluid:") -> "$resultName · $amount"
        count == 1 -> resultName
        else -> "$resultName × $count"
    }
}

/**
 * Read-only projection of Pylon 0.45.2, including world formation and station recipes.
 * Built once alongside the help controller, before a player can click. Spawn has no Rebar.
 * Research, pricing and eligibility always come from the player's live research source.
 */
internal class PylonRecipeBook private constructor(rows: List<PylonRecipe>) {
    private val byOutput = rows.groupBy { it.result }
    private val byInput = rows.flatMap { recipe ->
        (recipe.ingredients.map { it.id } + listOfNotNull(recipe.stationId)).map { it to recipe }
    }.groupBy({ it.first }, { it.second }).mapValues { (_, variants) -> variants.distinctBy { it.result } }

    private val basics = readArticles("basic-items")
    private val fluids = readArticles("fluids")

    private fun readArticles(file: String) = requireNotNull(javaClass.getResourceAsStream("/pylon/$file.tsv"))
        .bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.map {
                val (id, english, about) = it.split('\t')
                PylonItem(id, byOutput.getValue(id).first().resultName, english, about)
            }.sortedBy { it.name }.toList()
        }

    fun basicItems(query: String): List<PylonItem> {
        val needle = normalizePylon(query)
        return basics.filter { it.matchesPylon(needle) }
    }

    fun fluidItems(query: String): List<PylonItem> {
        val needle = normalizePylon(query)
        return fluids.filter { it.matchesPylon(needle) }
    }

    fun matchingArticles(filter: PylonFilter, query: String) =
        if (filter == PylonFilter.ALL && query.isNotBlank()) basicItems(query) + fluidItems(query) else emptyList()

    fun recipes(id: String) = byOutput[id].orEmpty()
    fun uses(id: String) = byInput[id].orEmpty()

    companion object {
        val bundled: PylonRecipeBook by lazy {
            val stream = requireNotNull(PylonRecipeBook::class.java.getResourceAsStream("/pylon/recipes.json"))
            stream.bufferedReader(Charsets.UTF_8).use {
                PylonRecipeBook(Gson().fromJson(it, Array<PylonRecipe>::class.java).asList())
            }
        }
    }
}
