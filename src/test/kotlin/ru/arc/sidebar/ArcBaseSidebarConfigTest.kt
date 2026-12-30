package ru.arc.sidebar

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import org.bukkit.configuration.file.YamlConfiguration
import ru.arc.xserver.playerlist.DISPLAY_ONLINE_PLACEHOLDER
import ru.arc.xserver.playerlist.parseDisplayOnline
import ru.arc.xserver.playerlist.replaceDisplayOnline
import dev.aurelium.auraskills.api.skill.Skill
import io.mockk.every
import io.mockk.mockk
import java.io.InputStreamReader
import java.util.Locale

class ArcBaseSidebarConfigTest : StringSpec({
    "skills use Russian names and a separate title above both data rows" {
        val skill = mockk<Skill>()
        every { skill.getDisplayName(any()) } answers {
            if (firstArg<Locale>().language == "ru") "Рыбак" else "Fishing"
        }
        sidebarSkillName(skill) shouldBe "Рыбак"

        val stream = requireNotNull(javaClass.classLoader.getResourceAsStream("modules/scoreboard.yml"))
        val config = stream.use { YamlConfiguration.loadConfiguration(InputStreamReader(it)) }
        config.getStringList("sections.skills") shouldContainExactly listOf(
            "&6Навыки",
            "?&6| &f%arc_sidebar_skill_1%",
            "?&6| &f%arc_sidebar_skill_2%",
        )
    }

    "scoreboard hides clients below the configured minimum protocol" {
        isSidebarClientSupported(763, 774) shouldBe false
        isSidebarClientSupported(774, 774) shouldBe true
        isSidebarClientSupported(776, 774) shouldBe true
    }

    "bundled scoreboard uses the server native protocol as its minimum" {
        val stream = requireNotNull(javaClass.classLoader.getResourceAsStream("modules/scoreboard.yml"))
        val config = stream.use { YamlConfiguration.loadConfiguration(InputStreamReader(it)) }

        config.getInt("minimum-client-protocol") shouldBe 774
    }

    "scoreboard keeps clients with an unknown protocol on the existing path" {
        isSidebarClientSupported(null, 774) shouldBe true
        isSidebarClientSupported(-1, 774) shouldBe true
    }

    "one sidebar keeps eleven independently configurable sections and valid row counts" {
        val stream = requireNotNull(javaClass.classLoader.getResourceAsStream("modules/scoreboard.yml"))
        val config = stream.use { YamlConfiguration.loadConfiguration(InputStreamReader(it)) }
        config.contains("styles") shouldBe false
        requireNotNull(config.getConfigurationSection("sections")).getKeys(false).toList() shouldContainExactly
            SidebarSection.entries.map { it.id }
        val rows = composeSidebarSections({ it.defaultEnabled }, { config.getStringList("sections.${it.id}") }, "", String::isBlank)
        (rows.size in 1..15) shouldBe true
        rows.take(2) shouldBe listOf("&#F6C453&lРанг &#91BCE0/rank", "&#E6A247| &#FFD070&l%arcranks_rank_name%")
        rows.last() shouldBe "&7Онлайн: &a$DISPLAY_ONLINE_PLACEHOLDER &7• &fПинг: &e%player_ping% мс"
        (1..3).forEach { rows shouldContain "?&6| %arcranks_quest_board_$it%" }
        rows shouldContain "@survival &6| &f%lands_land_name_plain_here%"
        rows.none { "&8" in it } shouldBe true
    }

    "sidebar and TAB use the same proxy total including zero and changes to the roster" {
        val tab = requireNotNull(javaClass.classLoader.getResourceAsStream("modules/tablist.yml"))
            .use { YamlConfiguration.loadConfiguration(InputStreamReader(it)) }
        tab.getStringList("sections.online").single().contains(DISPLAY_ONLINE_PLACEHOLDER) shouldBe true
        val line = "$DISPLAY_ONLINE_PLACEHOLDER %online% %player_ping% %online_survival%"
        var reads = 0
        listOf("0", " 9 ", "3").forEach { raw ->
            val expected = raw.trim()
            replaceDisplayOnline(line) { reads++; parseDisplayOnline(raw) } shouldBe
                "$expected $expected %player_ping% %online_survival%"
        }
        reads shouldBe 3
        replaceDisplayOnline("%serveronline%") { error("unexpected lookup") } shouldBe "%serveronline%"
    }

    "an unavailable proxy total never displays an unresolved token or a partial count" {
        listOf(null, "", "…", DISPLAY_ONLINE_PLACEHOLDER, "-1", "3.2", "999999999999").forEach { raw ->
            parseDisplayOnline(raw) shouldBe null
            replaceDisplayOnline("Онлайн: %online%") { parseDisplayOnline(raw) } shouldBe "Онлайн: …"
        }
    }

    "rank and playtime stay together above a separate wallet, even with hidden sections" {
        val config = requireNotNull(javaClass.classLoader.getResourceAsStream("modules/scoreboard.yml"))
            .use { YamlConfiguration.loadConfiguration(InputStreamReader(it)) }
        val rank = config.getStringList("sections.rank")
        val progress = config.getStringList("sections.rank-progress")
        val balance = config.getStringList("sections.balance").single()
        progress.first() shouldBe "?&#54C8B2| &#85EFCE&l%arcranks_next_rank% &#B8C6D9- следующий"
        progress.last() shouldBe "?&#54C8B2| &#C7D6E4Наиграно %arcranks_next_rank_progress_sidebar%"
        fun rows(vararg enabled: SidebarSection) = composeSidebarSections(
            { it in enabled }, { config.getStringList("sections.${it.id}") }, "", String::isBlank,
        )
        val rankSection = SidebarSection.RANK
        val timeSection = SidebarSection.RANK_PROGRESS
        val wallet = SidebarSection.BALANCE
        rows(rankSection, timeSection, wallet) shouldBe rank + progress + listOf("", balance)
        rows(rankSection, wallet) shouldBe rank + listOf("", balance)
        rows(rankSection, timeSection) shouldBe rank + progress
        rows(wallet) shouldBe listOf(balance)
    }

    "a full rank and wallet leave room for the online footer at the fifteen row limit" {
        val board = mapOf(
            SidebarSection.RANK to listOf("rank"),
            SidebarSection.RANK_PROGRESS to listOf("next", "played"),
            SidebarSection.BALANCE to listOf("wallet"),
            SidebarSection.LOCATION to listOf("place", "spawn"),
            SidebarSection.QUESTS to listOf("quests", "one", "two", "three"),
            SidebarSection.REWARDS to listOf("rewards"),
            SidebarSection.FOOTER to listOf("online"),
        )
        composeSidebarSections({ true }, { board[it].orEmpty() }, "", String::isBlank) shouldBe
            listOf("rank", "next", "played", "", "wallet", "", "place", "spawn", "",
                "quests", "one", "two", "three", "rewards", "online")
    }

    "the rank heading fits without losing playtime, rewards or the footer on a full Spawn board" {
        val board = mapOf(
            SidebarSection.RANK to listOf("title", "rank"),
            SidebarSection.RANK_PROGRESS to listOf("next", "played"),
            SidebarSection.BALANCE to listOf("wallet"),
            SidebarSection.LOCATION to listOf("place", "spawn"),
            SidebarSection.QUESTS to listOf("quests", "one", "two", "three"),
            SidebarSection.REWARDS to listOf("rewards"),
            SidebarSection.FOOTER to listOf("online"),
        )
        composeSidebarSections({ it in board }, { board.getValue(it) }, "", String::isBlank) shouldBe
            listOf("title", "rank", "next", "played", "", "wallet", "", "place", "spawn",
                "quests", "one", "two", "three", "rewards", "online")
    }

    "a hidden footer still leaves room for playtime next to a full quest and activity board" {
        val board = mapOf(
            SidebarSection.RANK_PROGRESS to listOf("next", "played"),
            SidebarSection.BALANCE to listOf("wallet"),
            SidebarSection.LOCATION to listOf("place", "survival", "land"),
            SidebarSection.QUESTS to listOf("quests", "one", "two", "three"),
            SidebarSection.ACTIVITY to listOf("activity", "progress"),
        )
        composeSidebarSections({ it in board }, { board.getValue(it) }, "", String::isBlank) shouldBe
            listOf("next", "played", "", "wallet", "", "place", "survival", "land", "",
                "quests", "one", "two", "three", "activity", "progress")
    }

    "section composition handles every selection without orphaned rewards or blank groups" {
        val sections = SidebarSection.entries
        for (mask in 0 until (1 shl sections.size)) {
            val visible = sections.filterIndexed { index, _ -> mask and (1 shl index) != 0 }.toSet()
            val rows = composeSidebarSections({ it in visible }, { listOf(it.id) }, "", String::isBlank)
            val expected = sections.filter { it in visible && (it != SidebarSection.REWARDS || SidebarSection.QUESTS in visible) }
            val content = rows.filter(String::isNotBlank)
            (rows.size <= 15) shouldBe true
            content shouldContainExactly expected.filter { it.id in content }.map { it.id }
            content.forEach { (it in expected.map(SidebarSection::id)) shouldBe true }
            if (SidebarSection.QUESTS.id !in content) content shouldNotContain SidebarSection.REWARDS.id
            rows.firstOrNull()?.isBlank() shouldBe if (rows.isEmpty()) null else false
            rows.lastOrNull()?.isBlank() shouldBe if (rows.isEmpty()) null else false
            rows.zipWithNext().none { (a, b) -> a.isBlank() && b.isBlank() } shouldBe true
        }
        composeSidebarSections({ true }, { emptyList<String>() }, "", String::isBlank) shouldBe emptyList()
    }

    "legacy choices preserve visibility and section metadata keeps old defaults and new sections off" {
        (1..20).forEach { index ->
            sidebarEnabled { it == if (index == 1) "tab.scoreboard" else "tab.scoreboard$index" } shouldBe true
        }
        sidebarEnabled { false } shouldBe false
        SidebarSection.entries.forEach {
            it.enabled(null) shouldBe it.defaultEnabled
            it.enabled("true") shouldBe true
            it.enabled("false") shouldBe false
            it.enabled("FALSE") shouldBe false
        }
        SidebarSection.REWARDS.metaKey shouldBe SidebarQuestRewards.META_KEY
    }

    "optional quest rows disappear when ArcRanks publishes no text" {
        resolveOptionalSidebarLine("?&6| %arcranks_quest_board_1%") { placeholder ->
            if (placeholder == "%arcranks_quest_board_1%") "" else placeholder
        } shouldBe null

        resolveOptionalSidebarLine("?&6| %arcranks_quest_board_1%") { placeholder ->
            if (placeholder == "%arcranks_quest_board_1%") "&fСобрать пшеницу &a12/64" else placeholder
        } shouldBe "&6| %arcranks_quest_board_1%"
    }

    "overflow drops complete auxiliary sections and keeps active goals" {
        val content = mapOf(
            SidebarSection.RANK to listOf("rank"),
            SidebarSection.QUESTS to listOf("quests", "goal1", "goal2", "goal3"),
            SidebarSection.REWARDS to listOf("rewards"),
            SidebarSection.ACTIVITY to listOf("activity", "progress"),
            SidebarSection.PROFESSION to listOf("job", "level"),
            SidebarSection.SKILLS to listOf("skill", "xp"),
            SidebarSection.FOOTER to listOf("footer"),
        )
        composeSidebarSections({ true }, { content[it].orEmpty() }, "", String::isBlank) shouldContainExactly
            listOf("rank", "", "quests", "goal1", "goal2", "goal3", "", "activity", "progress", "", "job", "level", "", "skill", "xp")
        composeSidebarSections({ true }, { if (it == SidebarSection.ACTIVITY) (1..15).map(Int::toString) else listOf(it.id) }, "", String::isBlank) shouldContainExactly (1..15).map(Int::toString)
        composeSidebarSections({ true }, { if (it == SidebarSection.ACTIVITY) (1..16).map(Int::toString) else emptyList() }, "", String::isBlank) shouldBe emptyList()
    }

    "selected skills stay bounded and directions and percentages have stable boundaries" {
        selectedSidebarSkills("a,b,a,c") shouldContainExactly listOf("a", "b")
        toggleSidebarSkill(listOf("a", "b"), "c") shouldContainExactly listOf("b", "c")
        toggleSidebarSkill(listOf("a", "b"), "a") shouldContainExactly listOf("b")
        sidebarProgressPercent(50.0, 100) shouldBe 50
        sidebarProgressPercent(150.0, 100) shouldBe 100
        sidebarProgressPercent(-5.0, 100) shouldBe 0
        sidebarProgressPercent(0.0, 0) shouldBe 100
        listOf(0f, 90f, 180f, -90f, 360f).map(::sidebarDirection) shouldContainExactly listOf("Ю", "З", "С", "В", "Ю")
    }

    "world aliases cover both spawns and dungeon world families" {
        val stream = requireNotNull(javaClass.classLoader.getResourceAsStream("modules/misc.yml"))
        val config = stream.use { YamlConfiguration.loadConfiguration(InputStreamReader(it)) }

        config.getString("world-names.spawn") shouldBe "&2Спавн"
        config.getString("world-names.sp11") shouldBe "&2Спавн"
        config.getString("world-names.rc_origin_spawn") shouldBe "&2Спавн"
        config.getString("world-names.em_*") shouldBe "&6Мир данжа"
        config.getString("world-names.spn_*") shouldBe "&6Мир данжа"
        config.getString("world-names.otd_dungeon") shouldBe "&6Мир данжа"
    }

    "server-scoped rows stay off spawn" {
        resolveServerSidebarLine("@survival &6| &f%lands_land_name_plain_here%", "spawn") shouldBe null
        resolveServerSidebarLine("@survival &6| &f%lands_land_name_plain_here%", "survival") shouldBe
            "&6| &f%lands_land_name_plain_here%"
        resolveServerSidebarLine("&6| &f%arc_worldname%", "spawn") shouldBe "&6| &f%arc_worldname%"
    }
})
