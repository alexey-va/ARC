package ru.arc.helpcenter

import java.text.Normalizer
import java.math.BigDecimal
import java.util.Locale
import java.util.UUID
import ru.arc.hooks.HomePlacementPolicy
import ru.arc.network.NetworkPlayerName

enum class HelpCenterPage(vararg val aliases: String) {
    ROOT("root", "главная", "menu", "меню"),
    HELP("help", "помощь", "справка"),
    RULES("rules", "правила"),
    NOW("now", "сейчас"),
    MY("my", "мое", "моё", "про меня"),
    GUIDE("guide", "гайд", "start", "начало"),
    FEATURES("features", "справочник", "возможности"),
    HIGHLIGHTS("highlights", "особенности", "особенности сервера", "фишки"),
    PYLON("завод", "пилон", "pylon", "исследования", "rebar", "исследования pylon"),
    ANCHORS("якоря", "anchors", "путевые якоря", "путевые камни"),
    BACKPACKS("рюкзаки", "backpacks"),
    SKINS("скины", "скин", "skin", "skins"),
    WARDROBE("гардероб", "косметика", "образы", "wardrobe", "cosmetics"),
    DRAWERS("шкафы", "drawers", "шкафы для хранения"),
    DISKS("диски"),
    BUILD_BOOKS("книги"),
    BUILDER("строитель", "builder"),
    FURNITURE("мебель", "furniture", "ткацкий станок", "мебель и ткани"),
    CROPS("огород", "грядки", "земледелие", "фермерство", "урожай", "crops"),
    FISHING("рыбалка", "рыба", "улов", "рыболовство", "fishing"),
    SKILLS("навыки", "способности", "skills"),
    FARMS("фермы"),
    MOUNTS("маунты"),
    DUNGEONS_GUIDE("dungeons-guide", "dungeon-guide", "данжи-гайд", "данжи", "подземелья"),
    COMMANDS("commands", "команды"),
    RTP("rtp", "ртп"),
    TRAVEL("travel", "перемещения", "телепортация", "телепорт"),
    HOMES("homes", "дома", "мои дома"),
    PUBLIC_HOMES("phomes", "public-homes", "публичные дома", "публичныедома"),
    WARPS("warps", "варпы", "варп", "warby"),
    TRADE("trade", "торговля"),
    SHOPS("shops", "магазины"),
    PRIVAT("privat", "приват", "lands", "земли"),
    ACTIVITIES("activities", "активности", "играть"),
    PLAYERS("players", "игроки", "друзья"),
    TECHNOLOGY("technology", "технологии", "предметы"),
    ENCHANTMENTS("enchants", "enchantments", "зачарования", "чары"),
    SETTINGS("settings", "настройки"),
    HOTKEYS("hotkeys", "клавиши", "горячие клавиши"),
    RECOVERY("recovery", "проблема", "что случилось"),
    GOALS("goals", "заняться", "цели"),
    ITEM("item", "предмет", "в руке"),
    CONTEXT("context", "рядом", "контекст"),
    REQUESTS("requests", "запросы", "входящие"),
    ;

    companion object {
        fun from(value: String): HelpCenterPage? {
            val normalized = value.trim().lowercase(Locale.ROOT)
            return entries.firstOrNull { page -> page.aliases.any { it == normalized } }
        }
    }
}

enum class HelpCenterCategory(val configId: String) {
    START("start"),
    TRAVEL("travel"),
    PROTECTION("protection"),
    ACTIVITIES("activities"),
    TRADE("trade"),
    PROGRESS("progress"),
    SOCIAL("social"),
    TECHNOLOGY("technology"),
    SETTINGS("settings");

    companion object {
        val rootHubs: List<HelpCenterCategory> = listOf(ACTIVITIES, TRADE, TECHNOLOGY, SETTINGS)
    }
}

enum class HelpCenterFeature(val pluginName: String?) {
    RANKS("ArcRanks"),
    TEAMS("ArcJustTeams"),
    JOBS("ArcEcoJobs"),
    SKILLS(null),
    PARKOUR("Parkour"),
    EVENTS("ArcEvents"),
    DUELS("ArcDuels"),
    GIVEAWAYS("ArcGiveaways"),
    DUNGEONS("EliteMobs"),
    FARMS("ArcFarms"),
    CIVS("ArcCivs"),
    MINE_LIFT("ArcFarms"),
    ITEMS("ItemsAdder"),
    ENCHANTMENTS("AdvancedEnchantments"),
    BUILDER("ArcBuilder"),
    MOUNTS(null),
    BACKPACKS(null),
    TRAILS("Trails"),
    LANDS("Lands"),
    VOTES("ArcVotes"),
    BLOKBANK(null),
    BOARD(null),
    CONTRACTS("ArcContracts"),
    WARDROBE_EFFECTS(null),
    HUSK_HOMES("HuskHomes"),
    PLAYER_WARPS("PlayerWarps"),
}

enum class HelpCenterRecommendationId {
    CREATE_HOME,
    CREATE_LAND,
    RANK_GOAL,
    EVENTS,
}

data class HelpCenterRecommendation(val id: HelpCenterRecommendationId)

data class HelpCenterPlayer(
    val id: UUID,
    val name: String,
    val server: String? = null,
)

data class HelpCenterPlayerPage(
    val items: List<HelpCenterPlayer>,
    val total: Int,
    val page: Int,
    val pages: Int,
)

enum class HelpCenterChatMode { LOCAL, GLOBAL }

data class HelpCenterSettingSnapshot(
    val chatMode: HelpCenterChatMode,
    val trailsEnabled: Boolean? = null,
    val particlesEnabled: Boolean? = null,
)

data class HelpCenterCommand(
    val id: String,
    val category: HelpCenterCategory,
    val command: String,
    val label: String,
    val description: String,
    val keywords: String,
    val requiredFeature: HelpCenterFeature? = null,
    val permission: String? = null,
    val opensInventory: Boolean = false,
    val anyPermissions: Set<String> = emptySet(),
    val opensDialog: Boolean = false,
) {
    // The catalog keeps its validated execution route. Tooltips show the public shortcut.
    val displayCommand: String get() = if (id == "enchants") "зачарования" else command
}

sealed interface HelpCenterSearchAction {
    data class Execute(val command: String) : HelpCenterSearchAction

    data class OpenPage(val page: HelpCenterPage) : HelpCenterSearchAction

    data class OpenGuide(val guideId: String) : HelpCenterSearchAction

    data class OpenRole(val group: String) : HelpCenterSearchAction

    data class OpenEnchantmentGuide(val topicId: String) : HelpCenterSearchAction

    data object CreateHome : HelpCenterSearchAction
}

data class HelpCenterSearchEntry(
    val id: String,
    val label: String,
    val description: String,
    val keywords: String,
    val action: HelpCenterSearchAction,
    val command: String? = null,
)

/** An immutable snapshot. Names are display data, never mutation targets. */
data class HelpCenterHome(
    val id: UUID,
    val ownerId: UUID,
    val owner: String,
    val name: String,
    val server: String,
    val world: String,
    val x: Double,
    val y: Double,
    val z: Double,
    val isPublic: Boolean,
    val description: String? = null,
) {
    val coordinates: String get() = listOf(x, y, z).joinToString(", ") { kotlin.math.floor(it).toInt().toString() }
}

data class HelpCenterHomes(
    val homes: List<HelpCenterHome>,
    val usedSlots: Int,
    val maxSlots: Int,
    val usedWarps: Long? = null,
    val maxWarps: Long? = null,
)

data class HelpCenterWarpReview(val author: String, val rating: Int, val comment: String?, val mine: Boolean) {
    companion object {
        const val MAX_COMMENT_LENGTH = 50
    }
}

data class HelpCenterWarpReviews(val reviews: List<HelpCenterWarpReview>, val canReview: Boolean)

data class HelpCenterWarp(
    val id: Long,
    val name: String,
    val owner: String,
    val server: String,
    val world: String,
    val x: Double,
    val y: Double,
    val z: Double,
    val description: String?,
    val serverOwned: Boolean = false,
    val ownerId: UUID? = null,
    /** Recheck category membership for cards opened through the shop directory. */
    val fromShops: Boolean = false,
) {
    // Migrated /mine and /wood entries can have individual owners. Other names can lead to the same maps.
    val visibleInPlayerSection: Boolean
        get() = !serverOwned && !name.equals("mineshaft", ignoreCase = true) && !name.equals("wood", ignoreCase = true) &&
            world.substringAfter(':').lowercase() !in unfinishedWarpWorlds
}

private val unfinishedWarpWorlds = setOf(
    "rc_atelier_compact_mine", "rc_atelier_deepworks",
    "rc_atelier_cedar_sawmill", "rc_atelier_lumberyard",
)

data class HelpCenterProfile(
    val playerName: String,
    val server: String,
    val world: String,
    val x: Int,
    val y: Int,
    val z: Int,
    val balance: String?,
    val rank: String?,
    val homes: HelpCenterHomes?,
    val lands: Int?,
    val chatMode: HelpCenterChatMode = HelpCenterChatMode.LOCAL,
    val onlinePlayers: Int? = null,
    val tokens: String? = null,
    val claimedChunks: Int? = null,
    val worldKind: HelpCenterWorldKind = HelpCenterWorldKind.OTHER,
)

object HelpCenterPlanner {
    fun recommendations(
        profile: HelpCenterProfile,
        features: Set<HelpCenterFeature>,
        limit: Int,
    ): List<HelpCenterRecommendation> {
        require(limit in 1..8) { "Help center recommendation limit must be in 1..8" }
        return buildList {
            if (profile.homes?.usedSlots == 0 && HomePlacementPolicy.canPlace(profile.server)) {
                add(HelpCenterRecommendation(HelpCenterRecommendationId.CREATE_HOME))
            }
            if (profile.lands == 0 && HelpCenterFeature.LANDS in features) {
                add(HelpCenterRecommendation(HelpCenterRecommendationId.CREATE_LAND))
            }
            if (profile.rank != null && HelpCenterFeature.RANKS in features) {
                add(HelpCenterRecommendation(HelpCenterRecommendationId.RANK_GOAL))
            }
            if (HelpCenterFeature.EVENTS in features) add(HelpCenterRecommendation(HelpCenterRecommendationId.EVENTS))
        }.take(limit)
    }

    fun players(
        viewerId: UUID,
        onlinePlayers: Collection<HelpCenterPlayer>,
        query: String,
        limit: Int,
    ): List<HelpCenterPlayer> {
        require(limit in 1..32) { "Help center player limit must be in 1..32" }
        return playerPage(viewerId, onlinePlayers, query, 0, pageSize = limit).items
    }

    fun playerPage(
        viewerId: UUID,
        onlinePlayers: Collection<HelpCenterPlayer>,
        query: String,
        requestedPage: Int,
        server: String? = null,
        pageSize: Int = 12,
        preferred: Set<UUID> = emptySet(),
    ): HelpCenterPlayerPage {
        require(pageSize in 1..32) { "Help center player page size must be in 1..32" }
        val needle = query.trim()
        val matches = onlinePlayers.asSequence()
            .filter { it.id != viewerId }
            .filter { server == null || it.server == server }
            .filter { needle.isBlank() || it.name.contains(needle, ignoreCase = true) }
            .distinctBy { it.id }
            .sortedWith(compareByDescending<HelpCenterPlayer> { it.id in preferred }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            .toList()
        val pages = maxOf(1, (matches.size + pageSize - 1) / pageSize)
        val page = requestedPage.coerceIn(0, pages - 1)
        return HelpCenterPlayerPage(matches.drop(page * pageSize).take(pageSize), matches.size, page, pages)
    }

    fun search(entries: List<HelpCenterSearchEntry>, query: String, limit: Int): List<HelpCenterSearchEntry> {
        require(limit in 1..32) { "Help center search limit must be in 1..32" }
        val needle = normalize(query).removePrefix("/")
        if (needle.isBlank()) return entries.take(limit)
        val allQueryTokens = HelpCenterLexicon.terms(needle)
        val content = allQueryTokens.filterNot { it.surface in STOP_WORDS }
        val queryTokens = content.filterNot { it.surface == "не" }.distinctBy { it.root }.ifEmpty { return emptyList() }
        val candidates = entries.filterNot { conflictsWithNegation(content, HelpCenterLexicon.terms(it.label)) }
        val compactNeedle = queryTokens.joinToString("") { it.surface }
        val direct = candidates.map { it to directScore(it, needle, compactNeedle) }
            .filter { it.second != Int.MAX_VALUE }
            .sortedWith(compareBy<Pair<HelpCenterSearchEntry, Int>> { it.second }.thenBy { it.first.id })
            .map { it.first }
        val matches = candidates.map { entry -> entry to tokenScores(entry, queryTokens) }
        // Unknown conversational words do not bury useful configured matches. Rare catalog words
        // carry more weight than generic words shared by many menu entries.
        val weights = queryTokens.indices.map { index ->
            val frequency = matches.count { (_, costs) -> costs[index] != Int.MAX_VALUE }
            when {
                frequency == 0 -> 0
                frequency * 3 <= candidates.size -> 3
                frequency * 2 <= candidates.size -> 2
                else -> 1
            }
        }
        val totalWeight = weights.sum()
        if (totalWeight == 0) return direct.take(limit)
        val scored = matches.mapNotNull { (entry, costs) ->
            val matchedWeight = costs.indices.sumOf { if (costs[it] == Int.MAX_VALUE) 0 else weights[it] }
            if (matchedWeight * 2 < totalWeight) return@mapNotNull null
            val cost = costs.filter { it != Int.MAX_VALUE }.sum()
            entry to TOKEN_SCORE + (totalWeight - matchedWeight) * MISSING_TOKEN_PENALTY + cost
        }.sortedWith(compareBy<Pair<HelpCenterSearchEntry, Int>> { it.second }.thenBy { it.first.id })
        val best = scored.firstOrNull()?.second ?: return direct.take(limit)
        val fuzzy = scored
            .asSequence()
            .filter { (_, score) -> score <= best + FUZZY_WINDOW }
            .map { it.first }
            .toList()
        return (direct + fuzzy).distinctBy { it.id }.take(limit)
    }

    internal fun exactMatches(entries: List<HelpCenterSearchEntry>, query: String, limit: Int): List<HelpCenterSearchEntry> {
        val needle = normalize(query).removePrefix("/")
        if (needle.isBlank()) return emptyList()
        return entries.mapNotNull { entry ->
            exactScore(entry.id, entry.command?.let(::normalize)?.removePrefix("/"), normalize(entry.label), needle)
                ?.let { entry to it }
        }.sortedWith(compareBy<Pair<HelpCenterSearchEntry, Int>> { it.second }.thenBy { it.first.id })
            .take(limit)
            .map { it.first }
    }

    // Both names of a renamed menu button should open its page even with a custom label or AI search.
    private val featureNames = mapOf(
        "guide-board" to setOf("объявления", "доска объявлений", "мои объявления", "board", "arc board", "arc board new", "arc board mine"),
        "guide-board-deals" to setOf("договор", "договоры", "личные договоры", "частные договоры", "arc board deals", "arc board offer"),
        "guide-drawers" to setOf("шкафы", "шкафы для хранения"),
        "guide-furniture" to setOf("мебель", "мебель и ткани"),
        "pylon" to setOf("завод", "исследования pylon"),
    )

    private fun exactScore(id: String, command: String?, label: String, needle: String): Int? = when (needle) {
        command -> 0
        label -> 1
        in featureNames[id].orEmpty() -> 1
        else -> null
    }

    private fun directScore(entry: HelpCenterSearchEntry, needle: String, compactNeedle: String): Int {
        val command = entry.command?.let(::normalize)?.removePrefix("/")
        val label = normalize(entry.label)
        exactScore(entry.id, command, label, needle)?.let { return it }
        if (command?.startsWith(needle) == true) return 2
        if (label.contains(needle)) return 3
        val description = normalize(entry.description)
        val keywords = normalize(entry.keywords)
        if (description.contains(needle) || keywords.contains(needle)) return 4
        // Plugin names and configured phrases remain searchable with or without spaces.
        if (compactNeedle.length >= 4 && listOf(command.orEmpty(), label, description, keywords).any { field ->
                HelpCenterLexicon.terms(field).joinToString("") { it.surface }.contains(compactNeedle)
            }) return 5
        return Int.MAX_VALUE
    }

    private fun tokenScores(entry: HelpCenterSearchEntry, queryTokens: List<HelpCenterLexicon.Term>): List<Int> {
        val fields = listOf(entry.command.orEmpty(), entry.label, entry.description, entry.keywords).map(HelpCenterLexicon::terms)
        return queryTokens.map { queryToken ->
            fields.withIndex().minOf { (fieldIndex, fieldTokens) ->
                val tokenMatch = fieldTokens.minOfOrNull { candidate -> tokenCost(queryToken, candidate) }
                    ?: Int.MAX_VALUE
                if (tokenMatch == Int.MAX_VALUE) Int.MAX_VALUE else tokenMatch + fieldIndex * FIELD_WEIGHT
            }
        }
    }

    /** A lexical polarity guard, not an intent parser: "не удалять" must not rank "Удалить". */
    private fun conflictsWithNegation(query: List<HelpCenterLexicon.Term>, label: List<HelpCenterLexicon.Term>): Boolean {
        fun negativeWords(words: List<HelpCenterLexicon.Term>) = words.zipWithNext()
            .filter { (left, _) -> left.surface == "не" }.map { it.second }
        val queryNegative = negativeWords(query)
        val labelNegative = negativeWords(label)
        val queryPositive = query.filter { it.surface != "не" && it !in queryNegative }
        val labelPositive = label.filter { it.surface != "не" && it !in labelNegative }
        fun overlaps(first: List<HelpCenterLexicon.Term>, second: List<HelpCenterLexicon.Term>) =
            first.any { a -> second.any { b -> tokenCost(a, b) <= 3 } }
        return overlaps(queryNegative, labelPositive) || overlaps(queryPositive, labelNegative)
    }

    private fun tokenCost(query: HelpCenterLexicon.Term, candidate: HelpCenterLexicon.Term): Int {
        if (query.surface == candidate.surface) return 0
        if (query.surface == HelpCenterLexicon.phoneticCyrillic(candidate.surface)) return 1
        if (query.root.length >= 3 && query.root == candidate.root) return 1
        if (
            minOf(query.surface.length, candidate.surface.length) >= 3 &&
            (query.surface.startsWith(candidate.surface) || candidate.surface.startsWith(query.surface))
        ) return 2
        if (commonPrefix(query.root, candidate.root) >= maxOf(4, minOf(query.root.length, candidate.root.length) - 1)) return 3
        val trigramSimilarity = maxOf(
            HelpCenterLexicon.trigramSimilarity(query.surface, candidate.surface),
            HelpCenterLexicon.trigramSimilarity(query.root, candidate.root),
            HelpCenterLexicon.trigramSimilarity(query.surface, HelpCenterLexicon.phoneticCyrillic(candidate.surface)),
        )
        if (minOf(query.surface.length, candidate.surface.length) >= 5 && trigramSimilarity >= TRIGRAM_THRESHOLD) return 4
        val allowedDistance = when {
            query.surface.length >= 8 -> 2
            query.surface.length >= 4 -> 1
            else -> 0
        }
        if (
            allowedDistance > 0 &&
            editDistance(query.surface, candidate.surface, allowedDistance) <= allowedDistance
        ) return 5
        return Int.MAX_VALUE
    }

    private fun commonPrefix(first: String, second: String): Int =
        first.zip(second).takeWhile { (left, right) -> left == right }.size

    private fun editDistance(first: String, second: String, limit: Int): Int {
        if (kotlin.math.abs(first.length - second.length) > limit) return limit + 1
        var previous = IntArray(second.length + 1) { it }
        for (leftIndex in first.indices) {
            val current = IntArray(second.length + 1)
            current[0] = leftIndex + 1
            for (rightIndex in second.indices) {
                current[rightIndex + 1] = minOf(
                    current[rightIndex] + 1,
                    previous[rightIndex + 1] + 1,
                    previous[rightIndex] + if (first[leftIndex] == second[rightIndex]) 0 else 1,
                )
            }
            previous = current
        }
        return previous[second.length]
    }

    private fun normalize(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT)
        .replace('ё', 'е')
        .replace(WHITESPACE, " ")
        .trim()

    private val WHITESPACE = Regex("[\\p{Z}\\s]+")
    private val STOP_WORDS = setOf(
        "как", "где", "что", "мне", "я", "хочу", "нужно", "надо", "можно", "пожалуйста",
        "команда", "команды", "для", "это", "свой", "свою", "свои", "свое", "мой", "моя",
        "мои", "моей", "мою", "мое", "у", "в", "на", "из", "к", "по",
        "чтобы", "меня", "с", "со", "за", "о", "об", "до", "от", "и", "или", "а",
        "бы", "быть", "было", "были", "туда", "оттуда", "там", "тут", "здесь", "этот", "эта", "эти",
        "подскажи", "помоги", "пожалуй", "нужен", "нужна", "нужны",
    )
    private const val FIELD_WEIGHT = 3
    private const val TOKEN_SCORE = 20
    private const val MISSING_TOKEN_PENALTY = 10
    private const val FUZZY_WINDOW = 2
    private const val TRIGRAM_THRESHOLD = 0.50
}

/**
 * Local lexical fallback for help search: Unicode cleanup, Russian suffixes,
 * configured keywords and spelling similarity. Meaning-based ranking belongs
 * to [HelpCenterSearchService]; lexical similarity is not semantic inference.
 */
internal object HelpCenterLexicon {
    data class Term(val surface: String, val root: String)

    fun terms(value: String): List<Term> = normalize(value)
        .replace(NON_WORD, " ")
        .split(WHITESPACE)
        .filter(String::isNotBlank)
        .map { Term(it, root(it)) }

    fun root(value: String): String {
        val word = normalize(value).replace(NON_WORD, "")
        if (word.length <= 3 || word.any { it !in 'а'..'я' }) return word
        val suffix = SUFFIXES.firstOrNull { candidate ->
            word.endsWith(candidate) && word.length - candidate.length >= MIN_ROOT_LENGTH
        }
        return (suffix?.let { word.dropLast(it.length) } ?: word)
            .removeSuffix("ь")
            .removeSuffix("й")
            .let { if (it.endsWith("нн")) it.dropLast(1) else it }
    }

    fun trigramSimilarity(first: String, second: String): Double {
        val left = trigrams(normalize(first))
        val right = trigrams(normalize(second))
        if (left.isEmpty() || right.isEmpty()) return if (left == right) 1.0 else 0.0
        return (2.0 * left.intersect(right).size) / (left.size + right.size)
    }

    fun phoneticCyrillic(value: String): String {
        val normalized = normalize(value)
        if (normalized.any { it !in 'a'..'z' }) return normalized
        return buildString(normalized.length) {
            normalized.forEach { char -> append(LATIN_PHONETICS[char] ?: char.toString()) }
        }
    }

    private fun trigrams(value: String): Set<String> =
        if (value.length < 3) emptySet() else value.windowed(3).toSet()

    private fun normalize(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT)
        .replace('ё', 'е')
        .trim()

    private val NON_WORD = Regex("[^\\p{L}\\p{N}:_/-]+")
    private val WHITESPACE = Regex("\\s+")
    private const val MIN_ROOT_LENGTH = 3
    private val LATIN_PHONETICS = mapOf(
        'a' to "а", 'b' to "б", 'c' to "к", 'd' to "д", 'e' to "е", 'f' to "ф",
        'g' to "г", 'h' to "х", 'i' to "и", 'j' to "дж", 'k' to "к", 'l' to "л",
        'm' to "м", 'n' to "н", 'o' to "о", 'p' to "п", 'q' to "к", 'r' to "р",
        's' to "с", 't' to "т", 'u' to "у", 'v' to "в", 'w' to "в", 'x' to "кс",
        'y' to "й", 'z' to "з",
    )

    // Longest first. The list covers productive Russian noun, adjective and
    // verb endings used in natural help queries; configured keywords handle
    // irregular semantic families such as "земля" and "приват".
    private val SUFFIXES = listOf(
        "иями", "ями", "ами", "ивши", "ывши", "ившись", "ывшись", "ейше",
        "ого", "ему", "ыми", "ими", "его", "ому", "ее", "ие", "ые", "ое",
        "ей", "ий", "ый", "ой", "ем", "им", "ым", "ом", "их", "ых", "ую",
        "юю", "ая", "яя", "ою", "ею", "ила", "ыла", "ена", "ейте", "уйте",
        "ите", "или", "ыли", "ило", "ыло", "ено", "овать", "евать", "ировать",
        "иться", "аться", "яться", "иться", "ить", "ыть", "ать", "ять", "ешь",
        "ете", "ишь", "ите", "уют", "ует", "ены", "ено", "ить", "ишь", "ую",
        "ю", "ла", "на", "ли", "й", "л", "ем", "н", "ло", "но", "ет", "ны",
        "ть", "тья", "ья", "ия", "ьях", "иях", "ью", "ию", "ью", "ев", "ов",
        "ам", "ям", "ах", "ях", "ы", "и", "ь", "й", "у", "ю", "а", "я",
    ).distinct().sortedByDescending(String::length)
}

object HelpCenterCommands {
    internal const val FISHING_ATLAS = "arcfishing:arcfishing"
    const val HOME_NAME_LIMIT = 16
    const val HOME_DESCRIPTION_LIMIT = 256
    private val homeName = Regex("[A-Za-zА-Яа-яЁё0-9_-]{1,$HOME_NAME_LIMIT}")
    private val executable = Regex("[a-z0-9:_-]+(?: [a-z0-9:_-]+)*")

    fun createHome(name: String): String = "huskhomes:sethome ${safeHome(name)}"

    // Native HuskHomes resolves UUIDs, including for renamed homes. Never feed /delhome a name like "all".
    fun home(id: UUID): String = "huskhomes:home $id"

    fun deleteHome(id: UUID): String = "huskhomes:delhome $id"

    fun relocateHome(id: UUID): String = "huskhomes:edithome $id relocate"

    fun setHomePublic(id: UUID, isPublic: Boolean): String =
        "huskhomes:edithome $id privacy ${if (isPublic) "public" else "private"}"

    fun renameHome(id: UUID, name: String): String = "huskhomes:edithome $id rename ${safeHome(name)}"

    fun describeHome(id: UUID, description: String): String {
        require(description.isNotBlank() && description.length <= HOME_DESCRIPTION_LIMIT && description.none(Character::isISOControl))
        return "huskhomes:edithome $id description ${description.trim()}".trimEnd()
    }

    fun publicHome(home: HelpCenterHome): String {
        require(home.isPublic)
        val owner = safePlayer(home.owner)
        // The Floodgate prefix is also the network's owner/home delimiter. /phome cannot parse a leading dot.
        return if (owner.startsWith('.')) home(home.id) else "huskhomes:phome $owner.${home.id}"
    }

    fun teleportRequest(playerName: String): String = "tpa ${safePlayer(playerName)}"

    fun teleportHere(playerName: String): String = "tpahere ${safePlayer(playerName)}"

    fun duel(playerName: String): String = "duel ${safePlayer(playerName)}"

    fun message(playerName: String, rawMessage: String): String {
        require(rawMessage.none(Character::isISOControl)) { "Private message contains control characters" }
        val message = rawMessage.trim().replace(WHITESPACE, " ")
        require(message.isNotEmpty() && message.length <= 128) { "Private message must contain 1..128 characters" }
        return "msg ${safePlayer(playerName)} $message"
    }

    fun pay(playerName: String, rawAmount: String): String {
        val normalized = rawAmount.trim().replace(',', '.')
        require(AMOUNT.matches(normalized)) { "Payment amount must be a positive decimal with at most two digits" }
        val amount = BigDecimal(normalized).stripTrailingZeros()
        require(amount > BigDecimal.ZERO && amount <= MAX_PAYMENT) { "Payment amount is outside the allowed range" }
        return "pay ${safePlayer(playerName)} ${amount.toPlainString()}"
    }

    fun execute(command: String): String {
        require(executable.matches(command)) { "Unsafe help center command" }
        return command
    }

    private fun safeHome(name: String): String {
        require(homeName.matches(name)) { "Unsafe home name" }
        return name
    }

    private fun safePlayer(name: String): String = NetworkPlayerName.of(name).value

    private val WHITESPACE = Regex("\\s+")
    private val AMOUNT = Regex("[0-9]{1,12}(?:\\.[0-9]{1,2})?")
    private val MAX_PAYMENT = BigDecimal("999999999999.99")
}

/** Current incoming requests, never plugin availability or outgoing invitations. */
data class HelpCenterPendingRequests(val teleport: Boolean = false, val duel: Boolean = false)
