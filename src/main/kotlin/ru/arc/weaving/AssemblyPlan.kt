package ru.arc.weaving

import org.bukkit.Material
import org.bukkit.Material.*

/** A small workpiece uses the same dimensions for the moving components and their hit targets. */
internal class AssemblyStep(
    val hint: String, val pieces: List<LoomDisplayPart>, val dx: Float, val dy: Float, val dz: Float,
) {
    val target = pieces.first().let {
        WorkshopTarget((it.x + dx).toDouble(), (it.y + dy).toDouble(),
            (it.z + dz + it.depth / 2).toDouble(), .395, 0)
    }
}

internal class AssemblyPlan(assemblyId: String?) {
    private val id = assemblyId.orEmpty().substringAfter(':')
    private val royal = id.startsWith("royal_")
    private val wood = when {
        "darkoak" in id || "dark_oak" in id || "barrel" in id || royal -> DARK_OAK_PLANKS
        "birch" in id -> BIRCH_PLANKS
        "spruce" in id || id.startsWith("white_") -> SPRUCE_PLANKS
        "jungle" in id || id.startsWith("cyan_") -> JUNGLE_PLANKS
        "crimson" in id -> CRIMSON_PLANKS
        "warped" in id -> WARPED_PLANKS
        "acacia" in id || id.startsWith("gray_") -> ACACIA_PLANKS
        "brick" in id -> BRICKS
        "cobble" in id -> COBBLESTONE
        id.startsWith("iron_") -> IRON_BLOCK
        id.startsWith("amethys") -> AMETHYST_BLOCK
        else -> OAK_PLANKS
    }
    private val trim = if (royal) GOLD_BLOCK else STRIPPED_DARK_OAK_LOG
    private val parts = mutableListOf<AssemblyStep>()
    val steps: List<AssemblyStep> get() = parts

    init {
        val design = Cabinet.byId(assemblyId)
        when {
            design != null -> storage(design)
            "sofa_" in id || id == "royal_chair_2" -> sofa()
            "chair" in id -> chair()
            id.startsWith("banc_") -> bench()
            "storage_furniture" in id || "bedside" in id || "buffet" in id -> cabinet()
            "table" in id -> table()
            "lamp" in id -> lamp()
            "paint" in id || "frame" in id -> picture()
            "carpet" in id -> carpet()
            "curtain" in id -> curtain()
            "statue" in id -> statue()
            "vase" in id || "glasses" in id || "candle" in id -> tabletop()
            id == "radio" -> radio()
            assemblyId?.startsWith("gardenplus:") == true -> planter()
            else -> chair()
        }
    }

    // Opposite corners in sixteenths of a block, with the origin on top of the drawing.
    private fun MutableList<LoomDisplayPart>.box(
        mat: Material, x1: Int, y1: Int, z1: Int, x2: Int, y2: Int, z2: Int, roll: Float = 0f,
    ) {
        add(LoomDisplayPart("fit/${parts.size}/$size", mat, (x1 + x2) / 32f,
            AssemblyBench.DECK + (y1 + y2) / 32f, -.47f + (z1 + z2) / 32f,
            (x2 - x1) / 16f, (y2 - y1) / 16f, (z2 - z1) / 16f,
            lit = mat == OCHRE_FROGLIGHT, ticks = 2, roll = roll))
    }

    private fun fit(
        hint: String, dx: Float = 0f, dy: Float = .168f, dz: Float = 0f,
        pieces: MutableList<LoomDisplayPart>.() -> Unit,
    ) {
        parts += AssemblyStep(hint, buildList(pieces), dx, dy, dz)
    }

    private fun chair() {
        for (side in listOf(-1, 1)) {
            val x = if (side < 0) -7 else 5
            fit(if (side < 0) "Установи левые ножки" else "Приставь правые ножки", side * .17f, .05f) {
                box(wood, x, 0, 4, x + 2, 8, 6)
                box(wood, x, 0, -6, x + 2, 21, -4)
                box(wood, x, 6, -4, x + 2, 8, 4)
            }
        }
        fit("Прижми сиденье") {
            box(WHITE_WOOL, -7, 8, -4, 7, 10, 7)
            box(wood, -5, 6, 4, 5, 8, 6)
        }
        fit("Прикрепи спинку", dz = .08f) {
            box(WHITE_WOOL, -5, 11, -6, 5, 19, -4)
            box(trim, -7, 21, -6, 7, 23, -4)
            box(wood, -5, 19, -6, 5, 21, -4)
        }
        if (id == "royal_chair_3") {
            for (x in listOf(-8, 6)) fit(if (x < 0) "Закрепи левый подлокотник" else "Закрепи правый подлокотник") {
                box(trim, x, 13, -5, x + 2, 15, 6)
                box(wood, x, 9, 3, x + 2, 13, 5)
            }
        }
    }

    private fun sofa() {
        val corner = id.endsWith("_corner")
        val middle = id.endsWith("_middle")
        val single = id.endsWith("_single") || royal
        val w = if (royal) 14 else if (single) 9 else 11
        fit("Собери нижнюю раму") {
            box(wood, -w, 2, -7, w, 4, 7)
            for (x in listOf(-w + 1, w - 3)) for (z in listOf(-6, 4)) box(trim, x, 0, z, x + 2, 2, z + 2)
        }
        fit("Уложи подушку на каркас") { box(WHITE_WOOL, -w, 4, -4, w, 9, 7) }
        fit("Закрепи мягкую спинку") {
            box(WHITE_WOOL, -w, 4, -7, w, 15, -4)
            box(trim, -w, 15, -7, w, 16, -4)
        }
        if (corner) fit("Состыкуй угловую спинку", .17f, .08f) {
            box(WHITE_WOOL, w - 3, 9, -4, w, 15, 7)
            box(trim, w - 3, 15, -4, w, 16, 7)
        }
        if (middle) fit("Вставь соединительные скобы", dz = .18f) {
            for (x in listOf(-w + 1, w - 3)) box(IRON_BLOCK, x, 2, 7, x + 2, 4, 8)
        }
        for (side in listOf(-1, 1)) {
            if (!single && !id.endsWith(if (side < 0) "_left" else "_right")) continue
            val x = if (side < 0) -w - 2 else w
            fit(if (side < 0) "Закрепи левую боковину" else "Закрепи правую боковину", side * .12f, .05f) {
                box(wood, x, 2, -7, x + 2, 11, 6)
                box(trim, x, 11, -7, x + 2, 13, 7)
            }
        }
    }

    private fun bench() {
        val x = if (id.endsWith("_gauche")) -11 else 9
        fit(if (x < 0) "Собери левую опору" else "Собери правую опору") {
            box(wood, x, 0, 4, x + 2, 7, 6)
            box(wood, x, 0, -6, x + 2, 17, -4)
            box(wood, x, 5, -4, x + 2, 7, 4)
        }
        fit("Уложи рейки сиденья") {
            for (z in listOf(3, -1, -5)) box(wood, -12, 7, z, 12, 9, z + 3)
        }
        fit("Набери спинку из планок") {
            for (y in listOf(10, 14)) box(wood, -12, y, -4, 12, y + 3, -2)
        }
    }

    /** Assemble a scale copy of the exact placed design, with separate drawer and accessory steps. */
    private fun storage(kind: Cabinet) {
        // A workpiece moves and scales with each fitting. Model the face in miniature
        // until the full-size throne can show its seated skeleton.
        val parts = CabinetModel.parts(kind, false)
        val model = if (kind == Cabinet.THRONE) parts + listOf(
            LoomDisplayPart("emperor-miniature-skull", BONE_BLOCK, 0f, 2.372f, .075f, .586f, .586f, .586f),
            LoomDisplayPart("emperor-miniature-mouth", POLISHED_BLACKSTONE, 0f, 2.19f, .366f, .436f, .068f, .01f),
            LoomDisplayPart("emperor-miniature-left", POLISHED_BLACKSTONE, -.1465f, 2.335f, .366f, .147f, .073f, .01f),
            LoomDisplayPart("emperor-miniature-right", POLISHED_BLACKSTONE, .1465f, 2.335f, .366f, .147f, .073f, .01f),
        ) else parts
        val groups = model.groupBy { piece ->
            when (piece.key.substringBefore('-')) {
                "case", "back", "frame", "skirt" -> 0
                "lower" -> 1
                "drawer" -> 2
                "top", "inlay" -> 3
                "shelf", "record", "runner", "saucer", "cup", "tea" -> 4
                "exhibit", "library", "clock", "organ" -> piece.key.substringAfter('-').substringBefore('-').toInt()
                "emperor" -> 7
                "eagle" -> 6
                "throne" -> when (piece.key.substringAfter('-').trimEnd { it.isDigit() || it == '-' }) {
                    "step", "plinth", "dais" -> 0
                    "arm", "brass", "pad", "stud" -> 4
                    else -> 5
                }
                "terminal" -> if (piece.key.removePrefix("terminal-").trimEnd { it.isDigit() } in
                    setOf("keys", "grid", "space", "return", "cover", "pages")) 4 else 5
                "shrine" -> if (piece.key.startsWith("shrine-saucer") || piece.key.startsWith("shrine-candle") ||
                    piece.key.startsWith("shrine-flame") || piece.key == "shrine-relic" ||
                    piece.key == "shrine-pedestal" || piece.key == "shrine-chalice") 5 else 4
                else -> 5
            }
        }
        val lower = when (kind) {
            Cabinet.ARCHIVE, Cabinet.RELIQUARY, Cabinet.THRONE, Cabinet.CLOCK -> "Вставь печать"
            else -> "Закрепи нижний ящик"
        }
        val lid = if (kind == Cabinet.THRONE) "Уложи сиденье" else "Уложи столешницу"
        val frameHints = if (kind.openFrame) {
            listOf("Выставь опоры", "Закрепи каркас", "Соедини детали",
                if (kind.prototype?.metal == true) "Затяни болты" else "Подгони крепления")
        } else listOf("Собери корпус", lower, "Задвинь верхний ящик", lid)
        val hints = frameHints +
            when (kind) {
                Cabinet.TEA -> listOf("Поставь чашку на салфетку", "Установи чайник")
                Cabinet.HERBALIST -> listOf("Собери полки", "Расставь флаконы")
                Cabinet.GRAMOPHONE -> listOf("Установи проигрыватель", "Присоедини раструб")
                Cabinet.ARCHIVE -> listOf("Установи панель", "Подключи терминал")
                Cabinet.RELIQUARY -> listOf("Собери свод", "Вставь реликвию")
                Cabinet.LIBRARY -> listOf("Поставь стойки", "Вставь полки", "Собери витраж", "Приставь лестницу")
                Cabinet.CLOCK -> listOf("Поставь боковые опоры", "Подвесь маятник и гири", "Установи циферблат", "Закрепи светила и стрелки")
                Cabinet.ORGAN -> listOf("Собери боковые башни", "Установи клавиши и педали", "Вставь боковые трубы", "Закрепи трубы и арку")
                Cabinet.THRONE -> listOf("Закрепи подлокотники", "Установи спинку", "Закрепи аквилу", "Закрепи корону и мантию")
                else -> checkNotNull(kind.exhibit).let { listOf(it.fit, it.finish) }
            }
        val scale = if (kind.exhibit != null) minOf(1.48f / kind.height, 2.1f / kind.exhibit.width)
        else when (kind.height) {
            4 -> .36f
            3 -> .51f
            else -> .69f
        }
        for ((step, pieces) in groups.toSortedMap()) {
            val front = step == 1 || step == 2
            fit(hints[step], dy = if (front) 0f else .15f, dz = if (front) .18f else 0f) {
                for (p in pieces.sortedByDescending { it.z + it.depth / 2 }) {
                    add(p.copy(key = "fit/$step/${p.key}", x = p.x * scale, y = AssemblyBench.DECK + p.y * scale,
                        z = -.47f + p.z * scale, width = p.width * scale, height = p.height * scale,
                        depth = p.depth * scale, ticks = 2))
                }
            }
        }
    }

    private fun cabinet() {
        val buffet = "buffet" in id
        val w = if (buffet) 14 else 8
        val h = if ("storage" in id) 21 else 11
        fit("Уложи днище") { box(wood, -w, 0, -5, w, 2, 5) }
        fit("Соедини стенки") {
            for (x in listOf(-w, w - 2)) box(wood, x, 2, -5, x + 2, h, 5)
            box(wood, 2 - w, 2, -5, w - 2, h, -4)
        }
        fit("Вставь полку", dy = 0f, dz = .195f) {
            box(trim, 2 - w, h / 2, -4, w - 2, h / 2 + 1, 5)
        }
        if ("bedside" in id) {
            for (y in listOf(2, 6)) fit(if (y == 2) "Задвинь нижний ящик" else "Вставь верхний ящик", dy = .03f, dz = .20f) {
                box(wood, -6, y, 5, 6, y + 4, 6)
                box(GOLD_BLOCK, -2, y + 1, 6, 2, y + 2, 7)
            }
        } else {
            for (side in listOf(-1, 1)) {
                val x = if (side == -1) 2 - w else if (buffet) 4 else 0
                val end = if (side == -1) (if (buffet) -4 else 0) else w - 2
                val hinge = if (side == -1) x else end - 1
                val handle = if (side == -1) end - 2 else x + 1
                fit(if (side == -1) "Навесь левую дверцу" else "Подгони правую дверцу", dy = 0f, dz = .163f) {
                    box(wood, x, 2, 5, end, h, 6)
                    box(IRON_BLOCK, hinge, 3, 6, hinge + 1, 5, 7)
                    box(GOLD_BLOCK, handle, h / 2, 6, handle + 1, h / 2 + 3, 7)
                }
            }
        }
        fit("Прикрепи верхнюю крышку") {
            box(wood, -w - 1, h, -6, w + 1, h + 2, 7)
            if (buffet) for (x in listOf(-9, 0, 9)) box(WHITE_WOOL, x - 3, h + 2, -3, x + 3, h + 3, 4)
        }
    }

    private fun table() {
        val low = "lowtable" in id
        val w = if (low || id == "royal_table_1") 10 else 14
        val h = if (low) 6 else 11
        for (x in listOf(-w + 1, w - 4)) {
            fit(if (x < 0) "Собери левую опору" else "Собери правую опору") {
                for (z in listOf(3, -6)) {
                    box(wood, x, 0, z, x + 3, h, z + 3)
                    if (id == "royal_table_3") box(GOLD_BLOCK, x - 1, 0, z - 1, x + 4, 2, z + 4)
                }
            }
        }
        fit("Соедини опоры перекладиной", dy = .03f, dz = .135f) {
            box(trim, 4 - w, h - 3, 3, w - 4, h, 5)
        }
        fit("Прикрути столешницу") { box(wood, -w, h, -7, w, h + 2, 7) }
        if (id.endsWith("_war")) {
            fit("Разложи карту совета") {
                box(SMOOTH_SANDSTONE, -10, h + 2, -5, 10, h + 3, 5)
                box(RED_WOOL, -6, h + 3, 0, -4, h + 6, 2)
                box(BLUE_WOOL, 4, h + 3, -3, 6, h + 6, -1)
            }
        } else fit("Расправь дорожку") { box(WHITE_WOOL, -4, h + 2, -7, 4, h + 3, 7) }
    }

    private fun lamp() {
        val hanging = "hanging" in id
        val h = if (hanging) 0 else if ("biglamp" in id) 14 else 7
        if (!hanging) {
            fit("Выставь подставку") { box(wood, -5, 0, -5, 5, 2, 5) }
            fit("Вставь стойку лампы") { box(wood, -1, 2, -1, 1, h, 1) }
        }
        fit("Собери обод абажура") { box(trim, -6, h, -6, 6, h + 1, 6) }
        fit("Установи светильник") { box(OCHRE_FROGLIGHT, -4, h + 1, -4, 4, h + 7, 4) }
        fit("Обтяни абажур тканью") {
            box(WHITE_WOOL, -6, h + 2, 4, 6, h + 8, 6)
            box(WHITE_WOOL, -6, h + 2, -6, 6, h + 8, -4)
            for (x in listOf(-6, 4)) box(WHITE_WOOL, x, h + 2, -4, x + 2, h + 8, 4)
            box(wood, -5, h + 8, -5, 5, h + 9, 5)
        }
        if (hanging) fit("Зацепи подвесную цепь") {
            for (y in 9..17 step 2) {
                if (y % 4 == 1) box(IRON_BLOCK, -1, y, -2, 1, y + 2, 2)
                else box(POLISHED_DEEPSLATE, -2, y, -1, 2, y + 2, 1)
            }
            box(wood, -4, 19, -4, 4, 21, 4)
        }
    }

    private fun picture() {
        val w = if (id == "royal_frame_1") 5 else 10
        val rim = if (royal) GOLD_BLOCK else wood
        fit("Соедини нижнюю планку и стойки") {
            box(rim, -w, 0, -2, w, 2, 1)
            for (x in listOf(-w, w - 2)) box(rim, x, 2, -2, x + 2, 20, 1)
        }
        fit("Вложи полотно в раму", dy = .04f, dz = .18f) {
            box(if (id == "royal_frame_3") BLACK_WOOL else WHITE_WOOL, 2 - w, 2, -1, w - 2, 20, 0)
        }
        fit(if (royal) "Прикрепи золотой узор" else "Закрепи рисунок", dy = 0f, dz = .14f) {
            box(if (royal) GOLD_BLOCK else YELLOW_WOOL, -2, 11, 0, 2, 15, 1, .7854f)
            if (w > 5) box(if (royal) trim else DARK_PRISMARINE, 2 - w, 3, 0, w - 2, 7, 1)
        }
        fit("Поставь верхнюю планку") { box(rim, -w, 20, -2, w, 22, 1) }
    }

    private fun radio() {
        fit("Собери деревянный корпус") { box(wood, -10, 0, -5, 10, 13, 4) }
        fit("Вставь динамик слева", dy = 0f, dz = .19f) {
            box(POLISHED_BLACKSTONE, -9, 2, 4, 0, 11, 5)
            for (y in 3..9 step 2) box(STRIPPED_OAK_LOG, -8, y, 5, -1, y + 1, 6)
        }
        fit("Установи шкалу настройки") {
            box(SMOOTH_SANDSTONE, 2, 7, 4, 9, 10, 5)
            box(RED_WOOL, 6, 7, 5, 7, 10, 6)
        }
        fit("Прикрути ручки", dy = 0f, dz = .135f) {
            for (x in listOf(2, 7)) box(GOLD_BLOCK, x, 2, 4, x + 2, 5, 6)
        }
    }

    private fun carpet() {
        val round = id.endsWith("_2")
        val w = if (round) 10 else 14
        fit("Разверни середину ковра") { box(WHITE_WOOL, -w, 0, -5, w, 1, 5) }
        for (z in listOf(-8, 5)) fit(if (z < 0) "Подшей дальнюю кайму" else "Закрепи ближнюю кайму") {
            val edge = if (round) 7 else w
            box(RED_WOOL, -edge, 0, z, edge, 1, z + 3)
            box(YELLOW_WOOL, -edge, 1, z + 1, edge, 2, z + 2)
        }
        fit("Вышей золотой орнамент") {
            box(YELLOW_WOOL, -3, 1, -3, 3, 2, 3)
            for (x in listOf(-w + 1, w - 3)) box(YELLOW_WOOL, x, 1, -2, x + 2, 2, 2)
        }
    }

    private fun curtain() {
        val open = id.endsWith("_2")
        for (side in listOf(-1, 1)) {
            val start = if (side < 0) -11 else if (open) 5 else 0
            val end = if (side > 0) 11 else if (open) -5 else 0
            fit(if (side < 0) "Заложи складки слева" else "Расправь правую портьеру", side * .14f, .07f) {
                box(WHITE_WOOL, start, 0, -3, end, 21, 0)
                box(RED_WOOL, start + 1, 0, 0, start + 3, 21, 1)
                box(RED_WOOL, end - 2, 0, 0, end, 21, 1)
                if (open) box(GOLD_BLOCK, start, 9, 1, end, 11, 2)
            }
        }
        fit("Продень карниз") { box(wood, -13, 21, -3, 13, 23, 1) }
        fit("Надень наконечники") {
            for (x in listOf(-15, 13)) box(GOLD_BLOCK, x, 20, -4, x + 2, 24, 2)
        }
    }

    private fun statue() {
        fit("Поставь каменное основание") { box(POLISHED_DIORITE, -7, 0, -5, 7, 3, 5) }
        fit("Уложи опору на постамент") {
            box(QUARTZ_PILLAR, -4, 3, -3, 4, 10, 3)
            box(GOLD_BLOCK, -5, 10, -4, 5, 11, 4)
        }
        if (id.endsWith("_3")) {
            fit("Выровняй верхнюю плиту") { box(QUARTZ_BLOCK, -7, 11, -5, 7, 14, 5) }
            return
        }
        fit("Соедини части статуи") {
            box(QUARTZ_BLOCK, -4, 11, -3, 4, 18, 3)
            box(POLISHED_DIORITE, -3, 18, -2, 3, 23, 3)
        }
        if (id.endsWith("_2")) for (side in listOf(-1, 1)) {
            val x = side * 8
            fit(if (side < 0) "Вставь левое крыло" else "Закрепи правое крыло", side * .139f, .03f) {
                box(QUARTZ_BLOCK, x - 3, 12, -4, x + 3, 23, -1, -side * .47f)
            }
        }
    }

    private fun tabletop() {
        when {
            "candle" in id -> {
                val h = if (id.endsWith("_2")) 13 else 6
                fit("Поставь основание подсвечника") { box(trim, -5, 0, -4, 5, 2, 4) }
                fit("Закрепи стойку") { box(trim, -1, 2, -1, 1, h, 1) }
                fit("Надень чашу подсвечника") { box(trim, -4, h, -3, 4, h + 2, 3) }
                fit("Вставь свечу") {
                    box(BONE_BLOCK, -2, h + 2, -2, 2, h + 8, 2)
                    box(OCHRE_FROGLIGHT, -1, h + 8, -1, 1, h + 11, 1)
                }
            }
            id == "royal_vase_2" -> {
                fit("Закрой бутылку пробкой") {
                    box(DARK_PRISMARINE, -3, 0, -3, 3, 11, 3)
                    box(DARK_PRISMARINE, -1, 11, -1, 1, 17, 1)
                    box(trim, -2, 17, -2, 2, 19, 2)
                }
                goblet(-8, "Поставь бокал слева")
                goblet(8, "Поставь бокал справа")
            }
            "glasses" in id -> {
                fit("Уложи золотой поднос") { box(trim, -12, 0, -6, 12, 1, 6) }
                fit("Поставь блюдо") { box(QUARTZ_BLOCK, -9, 1, -4, 1, 2, 4) }
                if (id.endsWith("_1")) goblet(6, "Добавь бокал", 1)
                else fit("Разложи угощение") {
                    box(RED_WOOL, -8, 2, -2, -4, 6, 2)
                    box(ORANGE_WOOL, -4, 2, -1, 0, 5, 2)
                    box(BONE_BLOCK, 4, 1, -3, 9, 4, 3)
                }
            }
            else -> {
                val cup = id.endsWith("_1")
                val h = if (cup) 4 else 9
                fit("Приладь основание") {
                    box(trim, -5, 0, -4, 5, 2, 4)
                    box(trim, -2, 2, -2, 2, h, 2)
                }
                fit("Насади чашу") { box(if (cup) trim else QUARTZ_BLOCK, -5, h, -4, 5, h + 7, 4) }
                fit("Закрепи позолоченный обод") { box(trim, -6, h + 7, -5, 6, h + 9, 5) }
                if (cup) fit("Прикрепи ручки") {
                    for (x in listOf(-8, 5)) box(trim, x, h + 2, -1, x + 3, h + 6, 1)
                }
                if (id.endsWith("_4")) fit("Расправь ветви в вазе") {
                    for (side in listOf(-1, 1)) {
                        val x = side * 4
                        box(STRIPPED_OAK_LOG, x - 1, 17, -1, x + 1, 23, 1, -side * .68f)
                        box(MOSS_BLOCK, x - 2, 22, -2, x + 2, 25, 2)
                    }
                }
            }
        }
    }

    private fun goblet(x: Int, hint: String, y: Int = 0) = fit(hint) {
        box(QUARTZ_BLOCK, x - 3, y + 4, -2, x + 3, y + 9, 2)
        box(trim, x - 1, y + 1, -1, x + 1, y + 4, 1)
        box(trim, x - 3, y, -2, x + 3, y + 1, 2)
    }

    private fun planter() {
        val window = "windowpot" in id
        val hanging = "suspendu" in id
        val bamboo = "bamboo" in id
        val w = if (window) 14 else if ("_big_" in id) 9 else 6
        val h = if (window) 5 else if ("_big_" in id) 10 else 7
        fit("Собери кашпо") { box(wood, -w, 0, -5, w, h - 1, 5) }
        fit("Закрепи обод и насыпь землю") {
            box(wood, -w - 1, h - 1, -6, w + 1, h + 1, 6)
            box(DIRT, 1 - w, h + 1, -4, w - 1, h + 2, 4)
        }
        val blossom = when {
            "rose" in id || "rosier" in id -> RED_WOOL
            "lilac" in id || "lilas" in id -> MAGENTA_WOOL
            "peony" in id || window -> PINK_WOOL
            else -> null
        }
        val spacing = if (window) 8 else 4
        val size = if (bamboo) 1 else 2
        for (i in -1..1) {
            val x = i * spacing
            val top = if (hanging) 13 else if (bamboo) 22 - i * i * 4 else h + 9 - i * i * 2
            val hint = if (i < 0) "Посади росток слева" else if (i > 0) "Добавь росток справа" else "Заполни середину"
            fit(hint) {
                box(if (bamboo) BAMBOO_PLANKS else GREEN_TERRACOTTA, x - 1, h + 2, -1, x + 1, top, 1)
                box(if (i == 0) LIME_WOOL else MOSS_BLOCK, x - size, top, -2, x + size, top + 2, 2)
                if (blossom != null) box(blossom, x - 2, top + 2, -2, x + 2, top + 5, 2)
            }
        }
        if (hanging) fit("Свяжи шнуры подвеса") {
            for (side in listOf(-1, 1)) {
                val x = side * 4
                val z = if (side < 0) 3 else 4
                box(STRIPPED_BIRCH_LOG, x - 1, 7, z, x + 1, 23, z + 1, side * .403f)
            }
            box(IRON_BLOCK, -2, 22, 2, 2, 24, 6)
        }
    }
}
