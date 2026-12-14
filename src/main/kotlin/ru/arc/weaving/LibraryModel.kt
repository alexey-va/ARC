package ru.arc.weaving

import org.bukkit.Material
import org.bukkit.Material.*
import kotlin.math.cos
import kotlin.math.sin

internal object LibraryModel {
    fun parts(): List<LoomDisplayPart> = buildList {
        frame()
        shelves()
        window()
        readingNook()
        ladder()
    }

    private fun MutableList<LoomDisplayPart>.frame() {
        for (side in listOf(-1, 1)) {
            val x = side * 2.283f
            add(LoomDisplayPart("library-4-plinth$side", DARK_OAK_PLANKS, side * 1.471f, .081f, -.012f,
                1.93f, .162f, .994f))
            add(LoomDisplayPart("library-4-jamb$side", STRIPPED_DARK_OAK_WOOD, side * .56f, .565f, -.019f,
                .124f, .894f, .96f))
            add(LoomDisplayPart("library-4-post$side", STRIPPED_SPRUCE_WOOD, x, 1.673f, -.044f,
                .216f, 3.046f, .889f))
            add(LoomDisplayPart("library-4-boot$side", DARK_OAK_PLANKS, x, .234f, -.036f, .28f, .167f, .949f))
            add(LoomDisplayPart("library-4-cuff$side", GOLD_BLOCK, x, .332f, -.042f, .253f, .039f, .921f))
            add(LoomDisplayPart("library-4-waist$side", DARK_OAK_PLANKS, side * 1.475f, 1.034f, -.04f,
                1.95f, .137f, .967f))
            add(LoomDisplayPart("library-4-mullion$side", STRIPPED_DARK_OAK_WOOD, side * .912f, 2.132f, -.04f,
                .154f, 2.123f, .854f))
            add(LoomDisplayPart("library-4-bead$side", GOLD_BLOCK, side * .917f, 2.104f, -.044f,
                .032f, 1.96f, .903f))
            add(LoomDisplayPart("library-4-capital$side", GOLD_BLOCK, x, 3.061f, -.043f, .251f, .049f, .927f))
            add(LoomDisplayPart("library-4-lozenge$side", DARK_OAK_PLANKS, side * 2.393f, 2.122f, -.04f,
                .049f, .443f, .443f, .7853982f))
            add(LoomDisplayPart("library-4-gem$side", GOLD_BLOCK, side * 2.419f, 2.122f, -.04f,
                .028f, .263f, .263f, .7853982f))
            add(LoomDisplayPart("library-4-header$side", DARK_OAK_PLANKS, side * 1.604f, 3.146f, -.046f,
                1.599f, .132f, .936f))
            add(LoomDisplayPart("library-4-rail$side", STRIPPED_SPRUCE_WOOD, side * 1.609f, 3.247f, -.049f,
                1.636f, .072f, .954f))
            add(LoomDisplayPart("library-4-cornice$side", DARK_OAK_PLANKS, side * 1.594f, 3.349f, -.044f,
                1.751f, .136f, .983f))
        }
        add(LoomDisplayPart("library-4-desk", DARK_OAK_PLANKS, 0f, 1.122f, -.008f, 1.769f, .126f, .951f))
        add(LoomDisplayPart("library-4-bridge", DARK_OAK_PLANKS, 0f, 1.832f, -.049f, 1.829f, .16f, .883f))
    }

    private fun MutableList<LoomDisplayPart>.shelves() {
        // The books extend through the frame so both sides are usable in an open room.
        for (side in listOf(-1, 1)) {
            val x = side * 1.58f
            for (i in 0..1) {
                add(LoomDisplayPart("library-5-folio$side-$i", BOOKSHELF, side * (1.009f + i * .784f),
                    .563f, -.045f + .015f * i, .784f, .818f, .682f))
            }
            for (i in 0..1) {
                add(LoomDisplayPart("library-5-atlas$side-$i", BOOKSHELF, x + (i - .5f) * .608f,
                    1.603f, -.054f + .023f * i, .612f, 1.018f + i * .004f, .685f))
            }
            add(LoomDisplayPart("library-5-shelf$side", DARK_OAK_PLANKS, x, 2.126f, -.032f,
                1.243f, .097f, .748f))
            add(LoomDisplayPart("library-5-scroll$side", BOOKSHELF, x, 2.632f, -.046f, 1.214f, .935f, .676f))
        }
    }

    private fun MutableList<LoomDisplayPart>.readingNook() {
        add(LoomDisplayPart("library-7-panel", STRIPPED_SPRUCE_WOOD, 0f, 1.476f, -.37f, 1.696f, .61f, .088f))
        add(LoomDisplayPart("library-7-seal", DARK_OAK_PLANKS, 0f, 1.47f, -.424f,
            .322f, .322f, .052f, roll = .7853982f))
        add(LoomDisplayPart("library-7-brass", GOLD_BLOCK, 0f, 1.47f, -.459f,
            .176f, .176f, .037f, roll = .7853982f))
        for (side in listOf(-1, 1)) {
            val x = side * .654f
            add(LoomDisplayPart("library-7-cup$side", GOLD_BLOCK, x, 1.218f, .152f, .194f, .066f, .203f))
            add(LoomDisplayPart("library-7-wax$side", SMOOTH_QUARTZ, x, 1.389f, .152f, .105f, .277f, .101f))
            add(LoomDisplayPart("library-7-flame$side", SHROOMLIGHT, x, 1.565f, .152f,
                .071f, .08f, .074f, lit = true, roll = .68f))
            add(LoomDisplayPart("library-7-binding$side", MANGROVE_PLANKS, side * .237f, 1.397f, .156f,
                .421f, .489f, .057f, -.763f, roll = side * .113f))
            add(LoomDisplayPart("library-7-vellum$side", SMOOTH_SANDSTONE, side * .235f, 1.441f, .202f,
                .388f, .444f, .084f, -.763f, roll = side * .113f))
            for (i in 0..1) {
                val v = .066f - .101f * i
                add(LoomDisplayPart("library-7-ink$side-$i", if (i == 0) MANGROVE_PLANKS else SPRUCE_PLANKS,
                    side * (.235f - .113f * v), 1.473f + .718f * v, .235f - .687f * v,
                    .236f - .058f * i, .035f, .019f, -.763f, roll = side * .113f))
            }
        }
        add(LoomDisplayPart("library-7-spine", RED_WOOL, 0f, 1.392f, .22f, .071f, .486f, .144f, -.763f))
    }

    private fun MutableList<LoomDisplayPart>.ladder() {
        val x = 1.55f
        val tilt = -.077f
        fun z(y: Float) = .583f - y * .077153f
        for (side in listOf(-1, 1)) {
            val rail = x + side * .353f
            add(LoomDisplayPart("library-7-stile$side", STRIPPED_OAK_WOOD, rail, 1.53f, z(1.53f),
                .095f, 2.94f, .099f, tilt))
            add(LoomDisplayPart("library-7-trim$side", GOLD_BLOCK, rail, .0835f, z(.0835f),
                .117f, .158f, .123f, tilt))
            add(LoomDisplayPart("library-7-hook$side", GOLD_BLOCK, rail, 2.912f, z(2.912f),
                .122f, .119f, .172f, tilt))
        }
        for (i in 0..6) {
            val y = .269f + i * .403f
            add(LoomDisplayPart("library-7-rung-$i", STRIPPED_BIRCH_WOOD, x, y, z(y), .629f, .066f, .096f, tilt))
        }
    }

    private fun MutableList<LoomDisplayPart>.window() {
        // Four planks at 45° make each octagonal moulding. Its face steps forward on
        // both sides so the rose can be admired from either side of the bookcase.
        val y = 2.762f
        fun pane(key: String, mat: Material, x: Float, dy: Float, width: Float, height: Float,
                 depth: Float, roll: Float = 0f, lit: Boolean = false) {
            add(LoomDisplayPart("library-6-$key", mat, x, y + dy, -.042f, width, height, depth, lit = lit, roll = roll))
        }
        fun octagon(key: String, mat: Material, size: Float, depth: Float, lit: Boolean = false) {
            for (i in 0..3) pane("$key-$i", mat, 0f, 0f, size * .414214f, size,
                depth + i * .008f, i * .7853982f, lit)
        }
        octagon("oak", DARK_OAK_PLANKS, 1.91f, .622f)
        octagon("brass", GOLD_BLOCK, 1.728f, .666f)
        octagon("blue", LAPIS_BLOCK, 1.633f, .711f, true)
        for (i in 0..3) pane("lead-$i", POLISHED_BLACKSTONE, 0f, 0f, .046f, 1.748f,
            .753f + i * .006f, (i + .5f) * .7853982f)
        for (i in 0..7) {
            val a = i * .7853982f
            val x = .549f * cos(a)
            val h = .549f * sin(a)
            val axis = i % 2 == 0
            pane("foil-$i", if (axis) DIAMOND_BLOCK else OXIDIZED_COPPER,
                x, h, .301f, .301f, .782f, a + .7853982f, true)
            pane("glass-$i", if (axis) LIGHT_BLUE_STAINED_GLASS else CYAN_STAINED_GLASS,
                x, h, .31f, .31f, .805f, a + .7853982f, true)
        }
        for (i in 0..1) {
            pane("star-$i", GOLD_BLOCK, 0f, 0f, .574f, .574f, .823f + i * .014f, i * .7853982f)
            pane("sun-$i", ORANGE_CONCRETE, 0f, 0f, .429f, .429f, .853f + i * .012f, i * .7853982f, true)
        }
        for (side in listOf(-1, 1)) {
            add(LoomDisplayPart("library-6-rake$side", STRIPPED_DARK_OAK_WOOD, side * .923f, 3.548f, -.037f,
                1.151f, .154f, .83f, roll = -side * .312f))
            add(LoomDisplayPart("library-6-line$side", GOLD_BLOCK, side * .923f, 3.556f, -.037f,
                1.072f, .031f, .862f, roll = -side * .312f))
            add(LoomDisplayPart("library-6-socket$side", STRIPPED_DARK_OAK_WOOD, side * 2.253f, 3.488f, -.036f,
                .261f, .163f, .523f))
            add(LoomDisplayPart("library-6-finial$side", GOLD_BLOCK, side * 2.253f, 3.635f, -.036f,
                .164f, .164f, .293f, roll = .7853982f))
        }
        add(LoomDisplayPart("library-6-cap", DARK_OAK_PLANKS, 0f, 3.745f, -.036f, .93f, .154f, .918f))
        add(LoomDisplayPart("library-6-keystone", GOLD_BLOCK, 0f, 3.852f, -.036f,
            .152f, .152f, .303f, roll = .7853982f))
        pane("heart", PEARLESCENT_FROGLIGHT, 0f, 0f, .272f, .272f, .889f, .7853982f, true)
    }
}
