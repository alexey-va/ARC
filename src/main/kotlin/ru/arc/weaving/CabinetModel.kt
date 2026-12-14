package ru.arc.weaving

import org.bukkit.Material
import org.bukkit.Material.*
import kotlin.math.cos
import kotlin.math.sin

/** The block underneath is an ordinary barrel. Only the drawer travels along local +Z. */
internal object CabinetModel {
    private const val SLIDE = .235f
    private const val TICKS = 6

    fun parts(kind: Cabinet, open: Boolean, occupied: Boolean = false, includeExhibit: Boolean = true): List<LoomDisplayPart> = buildList {
        val front = when (kind) {
            Cabinet.TEA, Cabinet.LIBRARY -> STRIPPED_SPRUCE_WOOD
            Cabinet.HERBALIST, Cabinet.POST_OWL, Cabinet.DUMBWAITER, Cabinet.MARQUETRY -> STRIPPED_OAK_WOOD
            Cabinet.OCEANARIUM, Cabinet.CONSERVATORY, Cabinet.SIDEBOARD, Cabinet.SHULKER_RACK,
            Cabinet.FITTING_MIRROR, Cabinet.SKYWHALE -> STRIPPED_WARPED_HYPHAE
            Cabinet.BANQUET, Cabinet.PUPPET_STAGE, Cabinet.PHOTO_BOOTH, Cabinet.BILLIARDS,
            Cabinet.UPHOLSTERY, Cabinet.TAPESTRY -> STRIPPED_MANGROVE_WOOD
            Cabinet.DUET -> BLACK_CONCRETE
            Cabinet.PLANETARIUM, Cabinet.STAR_COUNCIL -> PURPLE_TERRACOTTA
            Cabinet.GRAMOPHONE, Cabinet.ORGAN -> STRIPPED_MANGROVE_WOOD
            Cabinet.RELIQUARY -> CHISELED_TUFF_BRICKS
            Cabinet.ARCHIVE, Cabinet.CLOCK -> POLISHED_TUFF
            Cabinet.THRONE -> POLISHED_DEEPSLATE
            else -> if (kind.prototype?.metal == true) POLISHED_DEEPSLATE else STRIPPED_SPRUCE_WOOD
        }
        val metal = kind.prototype?.metal == true || kind == Cabinet.RELIQUARY || kind == Cabinet.ARCHIVE || kind == Cabinet.THRONE || kind == Cabinet.CLOCK
        val frame = if (metal) NETHERITE_BLOCK else DARK_OAK_PLANKS
        val plate = if (metal) POLISHED_BLACKSTONE else STRIPPED_DARK_OAK_WOOD
        val top = if (kind == Cabinet.THRONE) RED_WOOL else frame
        // One oversized skin covers both sides. The caps stop at the exact cell edges
        // so neighbouring cabinets do not share exposed top, front or back faces.
        add(LoomDisplayPart("case", frame, 0f, .5f, 0f, 1.012f, 1f, 1f))
        add(LoomDisplayPart("back", front, 0f, .538f, -.505f, 1f, .844f, .025f))
        add(LoomDisplayPart("frame", frame, 0f, .538f, .509f, 1f, .844f, .027f))
        add(LoomDisplayPart("skirt", frame, 0f, .058f, .024f, 1f, .116f, 1.104f))
        add(LoomDisplayPart("top", top, 0f, 1.015f, .024f, 1f, .11f, 1.104f))
        add(LoomDisplayPart("inlay", GOLD_BLOCK, 0f, .979f, .573f, .914f, .024f, .018f))
        if (metal) {
            val core = when (kind) {
                Cabinet.ARCHIVE, Cabinet.CLOCK -> EMERALD_BLOCK
                Cabinet.RELIQUARY, Cabinet.PLANETARIUM, Cabinet.STAR_COUNCIL -> AMETHYST_BLOCK
                Cabinet.SKYWHALE, Cabinet.OCEANARIUM, Cabinet.STASIS -> SEA_LANTERN
                Cabinet.SUN_WINDOW, Cabinet.BELFRY -> HONEYCOMB_BLOCK
                else -> REDSTONE_BLOCK
            }
            add(LoomDisplayPart("lower-face", CHISELED_TUFF_BRICKS, 0f, .326f, .54f, .862f, .37f, .071f))
            add(LoomDisplayPart("lower-plate", GOLD_BLOCK, 0f, .326f, .58f, .175f, .175f, .04f, roll = .7853982f))
            add(LoomDisplayPart("lower-pull", core, 0f, .326f, .601f, .114f, .114f, .034f, roll = .7853982f))
        } else {
            face("lower", front, plate, .326f, 0f, 0)
        }
        val z = if (open) SLIDE else 0f
        add(LoomDisplayPart("drawer-bed", plate, 0f, .614f, .396f + z, .756f, .049f, .29f, ticks = TICKS))
        for (side in listOf(-1, 1)) {
            add(LoomDisplayPart("drawer-side$side", if (metal) POLISHED_BASALT else SPRUCE_PLANKS,
                side * .373f, .719f, .4f + z, .049f, .274f, .28f, ticks = TICKS))
        }
        face("drawer", front, plate, .746f, z, TICKS)
        when (kind) {
            Cabinet.TEA -> tea()
            Cabinet.HERBALIST -> herbalist()
            Cabinet.GRAMOPHONE -> gramophone()
            Cabinet.RELIQUARY -> reliquary()
            Cabinet.ARCHIVE -> archive()
            Cabinet.ORGAN -> addAll(OrganModel.parts())
            Cabinet.LIBRARY -> addAll(LibraryModel.parts())
            Cabinet.CLOCK -> addAll(ClockModel.parts(10 * 60 + 10))
            Cabinet.THRONE -> {
                throne()
                eagle()
                if (!occupied) emperor()
            }
            else -> if (includeExhibit) {
                val frame = ExhibitFrame()
                checkNotNull(kind.prototype).draw(frame)
                // Physical assembly follows the silhouette from the bottom up.
                val pieces = frame.boxes.sortedBy { it.y }
                pieces.forEachIndexed { index, piece ->
                    val step = if (index < pieces.size / 2) 4 else 5
                    add(piece.copy(key = "exhibit-$step-${piece.key}"))
                }
            }
        }
    }

    /** Finished work has a solid plinth instead of handles suggesting usable storage. */
    fun productBase(kind: Cabinet): List<LoomDisplayPart> = buildList {
        require(kind.makesProducts)
        val cabinet = parts(kind, false, includeExhibit = false)
        addAll(cabinet.takeWhile { it.key != "lower-face" })
        val panel = cabinet.first { it.key == "drawer-face" }.material
        add(LoomDisplayPart("panel", panel, 0f, .537f, .538f, .866f, .785f, .058f))
        for (sign in listOf(-1, 1)) {
            add(LoomDisplayPart("fillet$sign", GOLD_BLOCK, sign * .384f, .537f, .573f, .019f, .765f, .019f))
        }
        add(LoomDisplayPart("seal", GOLD_BLOCK, 0f, .537f, .576f, .182f, .182f, .031f, roll = .7853982f))
        add(LoomDisplayPart("enamel", DARK_OAK_PLANKS, 0f, .537f, .596f, .097f, .097f, .021f, roll = .7853982f))
    }

    private fun MutableList<LoomDisplayPart>.face(
        key: String, front: Material, plate: Material, y: Float, z: Float, ticks: Int,
    ) {
        add(LoomDisplayPart("$key-face", front, 0f, y, .54f + z, .862f, .367f, .071f, ticks = ticks))
        add(LoomDisplayPart("$key-plate", plate, 0f, y, .58f + z, .285f, .112f, .036f, ticks = ticks))
        add(LoomDisplayPart("$key-pull", GOLD_BLOCK, 0f, y, .613f + z, .203f, .053f, .057f, ticks = ticks))
    }

    private fun MutableList<LoomDisplayPart>.tea() {
        add(LoomDisplayPart("runner", RED_WOOL, 0f, 1.083f, .024f, .837f, .026f, .877f))
        add(LoomDisplayPart("pot-foot", OXIDIZED_COPPER, -.072f, 1.125f, -.123f, .307f, .058f, .286f))
        add(LoomDisplayPart("pot", WHITE_GLAZED_TERRACOTTA, -.072f, 1.281f, -.123f, .384f, .261f, .365f))
        add(LoomDisplayPart("pot-shoulder", OXIDIZED_COPPER, -.072f, 1.438f, -.123f, .311f, .057f, .302f))
        add(LoomDisplayPart("pot-lid", SMOOTH_QUARTZ, -.072f, 1.484f, -.123f, .259f, .043f, .241f))
        add(LoomDisplayPart("finial", GOLD_BLOCK, -.072f, 1.535f, -.123f, .085f, .073f, .085f))
        add(LoomDisplayPart("spout", SMOOTH_QUARTZ, .209f, 1.365f, -.123f, .1f, .326f, .098f, roll = -.853f))
        add(LoomDisplayPart("lip", OXIDIZED_COPPER, .328f, 1.47f, -.123f, .132f, .048f, .12f, roll = -.39f))
        for (side in listOf(-1, 1)) {
            add(LoomDisplayPart("bow$side", OXIDIZED_COPPER, -.331f, 1.314f + side * .085f,
                -.123f, .194f, .049f, .06f, roll = -side * .206f))
        }
        add(LoomDisplayPart("grip", STRIPPED_DARK_OAK_WOOD, -.422f, 1.314f, -.123f, .054f, .238f, .067f))
        add(LoomDisplayPart("saucer", OXIDIZED_COPPER, .176f, 1.112f, .265f, .324f, .032f, .306f))
        add(LoomDisplayPart("cup", SMOOTH_QUARTZ, .176f, 1.211f, .265f, .183f, .166f, .183f))
        add(LoomDisplayPart("tea", BROWN_TERRACOTTA, .176f, 1.293f, .265f, .143f, .01f, .143f))
        for (side in listOf(-1, 1)) {
            add(LoomDisplayPart("cup-ear$side", GOLD_BLOCK, .295f, 1.217f + side * .041f, .265f, .08f, .026f, .034f))
        }
        add(LoomDisplayPart("cup-grip", GOLD_BLOCK, .337f, 1.217f, .265f, .024f, .099f, .043f))
    }

    private fun MutableList<LoomDisplayPart>.herbalist() {
        for (side in listOf(-1, 1)) {
            add(LoomDisplayPart("shelf-post$side", STRIPPED_DARK_OAK_WOOD, side * .416f, 1.497f, -.316f, .089f, .854f, .189f))
        }
        add(LoomDisplayPart("shelf-board", SPRUCE_PLANKS, 0f, 1.49f, -.203f, .948f, .066f, .468f))
        add(LoomDisplayPart("shelf-crown", DARK_OAK_PLANKS, 0f, 1.949f, -.207f, .982f, .074f, .51f))
        add(LoomDisplayPart("shelf-inlay", GOLD_BLOCK, 0f, 1.947f, .045f, .858f, .024f, .026f))
        // Vanilla pots include both their terracotta base and the plant above it.
        add(LoomDisplayPart("fern", POTTED_FERN, -.269f, 1.71f, -.155f, .421f, .374f, .421f))
        add(LoomDisplayPart("bluet", POTTED_AZURE_BLUET, 0f, 1.675f, -.167f, .351f, .304f, .351f))
        add(LoomDisplayPart("cornflower", POTTED_CORNFLOWER, .269f, 1.706f, -.155f, .386f, .366f, .386f))
        add(LoomDisplayPart("azalea", POTTED_FLOWERING_AZALEA_BUSH, -.231f, 1.308f, .264f, .61f, .482f, .597f))
        bottle("violet", .291f, .145f, .226f, .241f, PURPLE_CONCRETE)
        bottle("amber", .076f, .313f, .174f, .17f, ORANGE_CONCRETE)
    }

    private fun MutableList<LoomDisplayPart>.bottle(
        key: String, x: Float, z: Float, width: Float, height: Float, liquid: Material,
    ) {
        add(LoomDisplayPart("$key-glass", GLASS, x, 1.067f + height / 2, z, width, height, width))
        add(LoomDisplayPart("$key-liquid", liquid, x, 1.084f + height * .32f, z, width - .03f, height * .64f, width - .03f))
        add(LoomDisplayPart("$key-neck", GLASS, x, 1.102f + height, z, width * .45f, .08f, width * .45f))
        add(LoomDisplayPart("$key-cork", STRIPPED_SPRUCE_LOG, x, 1.155f + height, z, width * .5f, .046f, width * .5f))
    }

    private fun MutableList<LoomDisplayPart>.gramophone() {
        // Three identical bars at 60° form a regular hexagon. The arm hovers just over its edge.
        for (i in 0..2) {
            add(LoomDisplayPart("record-vinyl$i", BLACK_CONCRETE, 0f, 1.088f + i * .004f, .139f,
                .569f, .329f, .045f, 1.5707964f, roll = i * 1.0471976f))
        }
        add(LoomDisplayPart("record-label", RED_CONCRETE, 0f, 1.124f, .139f, .151f, .014f, .151f))
        add(LoomDisplayPart("record-pivot", GOLD_BLOCK, .315f, 1.153f, -.188f, .109f, .166f, .109f))
        add(LoomDisplayPart("record-arm", IRON_BLOCK, .309f, 1.205f, .012f, .046f, .042f, .45f, .105f))
        add(LoomDisplayPart("record-needle", GOLD_BLOCK, .272f, 1.15f, .224f, .114f, .067f, .065f))

        add(LoomDisplayPart("horn-stand", GOLD_BLOCK, -.121f, 1.307f, -.366f, .113f, .474f, .122f))
        val tilt = -.408f
        // A down-facing hopper has a real concave cup and a narrow stem. Tilt its
        // open +Y face forward, then bring the octagonal brass rim around it.
        add(LoomDisplayPart("horn-cup", HOPPER, -.121f, 1.63f + .255f * sin(tilt),
            .042f - .255f * cos(tilt), .411f, .436f, .411f, tilt + 1.5707964f))
        for (i in 0..7) {
            val angle = i * .7853982f
            val radius = .248f
            val y = radius * sin(angle)
            val z = (i % 2) * .006f
            add(LoomDisplayPart("horn-lip$i", GOLD_BLOCK, -.121f + radius * cos(angle),
                1.63f + y * cos(tilt) - z * sin(tilt), .042f + y * sin(tilt) + z * cos(tilt),
                .103f, .25f, .174f, tilt, roll = angle))
        }
    }

    private fun MutableList<LoomDisplayPart>.throne() {
        // The middle cell still holds the whole drawer. Side steps carry the two piers.
        add(LoomDisplayPart("throne-back", RED_WOOL, 0f, 2.257f, -.418f, 1.916f, 2.388f, .148f))
        add(LoomDisplayPart("throne-shell", NETHERITE_BLOCK, 0f, 2.251f, -.497f, 1.843f, 2.396f, .043f))
        for (side in listOf(-1, 1)) {
            add(LoomDisplayPart("throne-step$side", POLISHED_BLACKSTONE_BRICKS, side * .982f, .1f, .009f, .952f, .2f, 1.034f))
            add(LoomDisplayPart("throne-plinth$side", NETHERITE_BLOCK, side * .874f, .361f, .027f, .76f, .35f, .974f))
            add(LoomDisplayPart("throne-dais$side", CHISELED_TUFF_BRICKS, side * .75f, .799f, 0f, .51f, .54f, .93f))
            val pier = side * 1.107f
            add(LoomDisplayPart("throne-pier$side", POLISHED_BASALT, pier, 1.633f, -.278f, .262f, 2.213f, .413f))
            add(LoomDisplayPart("throne-collar$side", GOLD_BLOCK, pier, 2.646f, -.278f, .361f, .115f, .444f))
            add(LoomDisplayPart("throne-spire$side", NETHERITE_BLOCK, pier, 2.839f, -.278f, .176f, .355f, .306f))
            add(LoomDisplayPart("throne-finial$side", GOLD_BLOCK, pier, 3.056f, -.278f, .197f, .197f, .312f, roll = .7853982f))

            // Two mitred caps continue the velvet right up to the point of the arch.
            add(LoomDisplayPart("throne-gable$side", RED_WOOL, side * .366f, 3.484f,
                -.421f + side * .004f, 1.059f, .45f, .172f, roll = -side * .46365f))
            add(LoomDisplayPart("throne-piping$side", GOLD_BLOCK, side * .944f, 2.266f, -.408f, .08f, 2.401f, .198f))
            add(LoomDisplayPart("throne-arch$side", GOLD_BLOCK, side * .473f, 3.673f,
                -.41f + side * .004f, 1.09f, .085f, .222f, roll = -side * .46365f))

            val arm = side * .611f
            add(LoomDisplayPart("throne-arm$side", NETHERITE_BLOCK, arm, 1.289f, .057f, .348f, .456f, .818f))
            add(LoomDisplayPart("throne-brass$side", GOLD_BLOCK, arm, 1.524f, .069f, .382f, .066f, .84f))
            add(LoomDisplayPart("throne-pad$side", RED_WOOL, arm, 1.584f, .082f, .326f, .078f, .767f))
            add(LoomDisplayPart("throne-stud$side", GOLD_BLOCK, arm, 1.279f, .469f, .141f, .141f, .047f, roll = .7853982f))
        }
    }

    private fun MutableList<LoomDisplayPart>.eagle() {
        // The wing mantles form one horizontal bar. Short overlapping coverts lead
        // down to separate flight feathers with a stepped outline and swept tips.
        add(LoomDisplayPart("eagle-tail", GOLD_BLOCK, 0f, 3.092f, -.337f, .103f, .208f, .039f))
        add(LoomDisplayPart("eagle-breast", GOLD_BLOCK, 0f, 3.297f, -.329f, .313f, .313f, .044f, roll = .7853982f))
        add(LoomDisplayPart("eagle-heart", EMERALD_BLOCK, 0f, 3.297f, -.31f, .143f, .143f, .034f,
            lit = true, roll = .7853982f))
        for (side in listOf(-1, 1)) {
            add(LoomDisplayPart("eagle-neck$side", GOLD_BLOCK, side * .11f, 3.471f,
                -.335f, .107f, .292f, .041f, roll = -side * .476f))
            add(LoomDisplayPart("eagle-head$side", GOLD_BLOCK, side * .189f, 3.626f,
                -.334f, .209f, .148f, .051f))
            add(LoomDisplayPart("eagle-crest$side", GOLD_BLOCK, side * .136f, 3.663f,
                -.331f, .187f, .062f, .053f, roll = -side * .276f))
            if (side > 0) {
                add(LoomDisplayPart("eagle-eye1", BLACK_CONCRETE, .212f, 3.637f, -.307f, .05f, .05f, .025f))
            }
            add(LoomDisplayPart("eagle-beak$side", GOLD_BLOCK, side * .314f, 3.622f,
                -.334f, .134f, .068f, .042f, roll = -side * .153f))
            add(LoomDisplayPart("eagle-hook$side", GOLD_BLOCK, side * .357f, 3.579f,
                -.337f, .047f, .102f, .043f, roll = -side * .361f))

            add(LoomDisplayPart("eagle-shoulder$side", GOLD_BLOCK, side * .494f, 3.357f,
                -.334f, .735f, .119f, .051f))
            add(LoomDisplayPart("eagle-covert$side", GOLD_BLOCK, side * .472f, 3.268f,
                -.329f, .592f, .087f, .047f, roll = -side * .114f))
            for (i in 0..3) {
                val length = .235f + .068f * i
                add(LoomDisplayPart("eagle-feather$side-$i", GOLD_BLOCK, side * (.279f + i * .165f),
                    3.328f - length / 2, -.338f, .136f, length, .036f, roll = side * .205f))
            }
            add(LoomDisplayPart("eagle-plume$side", GOLD_BLOCK, side * .095f, 3.125f,
                -.34f, .062f, .196f, .036f, roll = side * .386f))
        }
    }

    private fun MutableList<LoomDisplayPart>.emperor() {
        // Decorative regalia for a seated skeleton, scale 1.171875, feet (0, .32, .075).
        // The skull ends at y = 2.665. Riding feet reach z = .934, beyond the seat.
        add(LoomDisplayPart("emperor-mantle", RED_NETHER_BRICKS, 0f, 1.681f, -.205f, 1.452f, 1.215f, .212f))
        add(LoomDisplayPart("emperor-coat", NETHERITE_BLOCK, 0f, 1.771f, .043f, .78f, .718f, .539f))
        add(LoomDisplayPart("emperor-collar", RED_TERRACOTTA, 0f, 2.163f, -.116f, .937f, .424f, .364f))
        add(LoomDisplayPart("emperor-gorget", GOLD_BLOCK, 0f, 2.036f, .073f, .68f, .111f, .522f))
        add(LoomDisplayPart("emperor-breast", GOLD_BLOCK, 0f, 1.804f, .322f, .328f, .328f, .076f, roll = .7853982f))
        add(LoomDisplayPart("emperor-enamel", POLISHED_BLACKSTONE, 0f, 1.804f, .353f, .231f, .231f, .049f, roll = .7853982f))
        add(LoomDisplayPart("emperor-medal", EMERALD_BLOCK, 0f, 1.804f, .38f, .145f, .145f, .053f, lit = true, roll = .7853982f))
        add(LoomDisplayPart("emperor-belt", POLISHED_BLACKSTONE, 0f, 1.477f, .214f, .804f, .138f, .343f))
        add(LoomDisplayPart("emperor-sash", RED_WOOL, 0f, 1.313f, .444f, .136f, .409f, .337f))
        add(LoomDisplayPart("emperor-clasp", GOLD_BLOCK, 0f, 1.473f, .604f, .122f, .122f, .061f, roll = .7853982f))
        for (side in listOf(-1, 1)) {
            add(LoomDisplayPart("emperor-cape$side", RED_WOOL, side * .736f, 1.619f,
                -.147f, .297f, 1.102f, .325f, roll = side * .185f))
            add(LoomDisplayPart("emperor-high-collar$side", GOLD_BLOCK, side * .409f, 2.212f,
                -.072f, .111f, .504f, .305f, roll = -side * .312f))
            add(LoomDisplayPart("emperor-stole$side", GOLD_BLOCK, side * .251f, 1.773f,
                .318f, .071f, .568f, .069f, roll = -side * .296f))

            add(LoomDisplayPart("emperor-inlay$side", BONE_BLOCK, side * .193f, 1.926f,
                .343f, .199f, .034f, .044f, roll = side * .364f))
            add(LoomDisplayPart("emperor-rib$side", BONE_BLOCK, side * .232f, 1.849f,
                .346f, .137f, .032f, .045f, roll = side * .347f))
            add(LoomDisplayPart("emperor-ermine$side", WHITE_WOOL, side * .469f, 2.241f,
                -.047f, .158f, .375f, .356f, roll = -side * .37f))

            // Three sloping plates stack from the red mantle out toward each wrist.
            val slope = -side * .202f
            add(LoomDisplayPart("emperor-shoulder$side", GOLD_BLOCK, side * .621f, 2.083f,
                .037f, .523f, .302f, .652f, roll = slope))
            add(LoomDisplayPart("emperor-crest$side", RED_NETHER_BRICKS, side * .607f, 2.215f,
                .023f, .409f, .158f, .463f, roll = slope))
            add(LoomDisplayPart("emperor-lamella$side", POLISHED_BLACKSTONE, side * .664f, 1.943f,
                .052f, .481f, .195f, .637f, roll = slope))
            add(LoomDisplayPart("emperor-rim$side", GOLD_BLOCK, side * .705f, 1.873f,
                .069f, .437f, .159f, .622f, roll = slope))
            add(LoomDisplayPart("emperor-ruby$side", REDSTONE_BLOCK, side * .632f, 2.081f,
                .365f, .145f, .145f, .05f, roll = .7853982f))
            add(LoomDisplayPart("emperor-stud$side", GOLD_BLOCK, side * .632f, 2.081f,
                .391f, .069f, .069f, .028f, roll = .7853982f))
            // The riding arm pitches forward by pi/5. Oversize cuffs cover the idle shoulder sway.
            val pitch = -.62831855f
            add(LoomDisplayPart("emperor-sleeve$side", NETHERITE_BLOCK, side * .44f, 1.767f,
                .206f, .352f, .496f, .335f, pitch))
            add(LoomDisplayPart("emperor-cuff$side", POLISHED_BLACKSTONE, side * .444f, 1.641f,
                .292f, .374f, .151f, .369f, pitch))
            add(LoomDisplayPart("emperor-glove$side", GOLD_BLOCK, side * .436f, 1.452f,
                .437f, .351f, .336f, .321f, pitch))
            add(LoomDisplayPart("emperor-thumb$side", GOLD_BLOCK, side * .278f, 1.522f,
                .493f, .103f, .159f, .167f, pitch, roll = side * .18f))
            for (finger in 0..2) {
                add(LoomDisplayPart("emperor-knuckle$side-$finger", GOLD_BLOCK, side * (.338f + .098f * finger),
                    1.463f, .585f, .08f, .156f, .112f, pitch))
            }

            val foot = side * .39f
            add(LoomDisplayPart("emperor-boot$side", NETHERITE_BLOCK, foot, 1.12f, .756f, .327f, .261f, .407f, .145f))
            add(LoomDisplayPart("emperor-boot-rim$side", GOLD_BLOCK, foot, 1.186f, .909f, .349f, .055f, .174f, .145f))
            add(LoomDisplayPart("emperor-boot-toe$side", POLISHED_BLACKSTONE, foot, 1.061f, .912f,
                .32f, .161f, .141f, .145f))
            add(LoomDisplayPart("emperor-boot-stud$side", GOLD_BLOCK, foot, 1.059f, .973f,
                .081f, .081f, .039f, .145f, roll = .7853982f))
        }
        crown()
    }

    private fun MutableList<LoomDisplayPart>.crown() {
        add(LoomDisplayPart("emperor-circlet", GOLD_BLOCK, 0f, 2.584f, .075f, .727f, .11f, .728f))
        add(LoomDisplayPart("emperor-velvet", RED_WOOL, 0f, 2.65f, .075f, .673f, .141f, .674f))
        add(LoomDisplayPart("emperor-crown", GOLD_BLOCK, 0f, 2.679f, .418f, .186f, .186f, .102f, roll = .7853982f))
        add(LoomDisplayPart("emperor-gem", EMERALD_BLOCK, 0f, 2.663f, .462f, .096f, .096f, .044f, lit = true, roll = .7853982f))
        for (side in listOf(-1, 1)) {
            // The dark sockets on the native 8-pixel skull stay visible around the pin lights.
            add(LoomDisplayPart("emperor-eye$side", EMERALD_BLOCK, side * .1465f, 2.335f,
                .368f, .04f, .038f, .014f, lit = true))
            add(LoomDisplayPart("emperor-peak$side", GOLD_BLOCK, side * .322f, 2.681f,
                .075f, .091f, .205f, .71f, roll = -side * .219f))
            add(LoomDisplayPart("emperor-point$side", GOLD_BLOCK, side * .167f, 2.665f,
                .404f, .054f, .159f, .052f))
        }
    }

    private fun MutableList<LoomDisplayPart>.seal(prefix: String, x: Float, y: Float, z: Float) {
        for (side in listOf(-1, 1)) {
            add(LoomDisplayPart("$prefix-seal-ribbon$side", BONE_BLOCK, x + side * .033f, y - .12f,
                z - .008f, .044f, .191f + side * .029f, .018f, roll = side * .126f))
        }
        add(LoomDisplayPart("$prefix-seal-wax", RED_CONCRETE, x, y, z, .132f, .132f, .041f))
        add(LoomDisplayPart("$prefix-seal-stamp", REDSTONE_BLOCK, x, y, z + .009f, .125f, .125f, .038f, roll = .7853982f))
        add(LoomDisplayPart("$prefix-seal-gilt", GOLD_BLOCK, x, y, z + .029f, .047f, .047f, .019f, roll = .7853982f))
    }

    private fun MutableList<LoomDisplayPart>.reliquary() {
        seal("shrine", .363f, 2.16f, .178f)
        for (i in 0..3) {
            add(LoomDisplayPart("shrine-sun$i", GOLD_BLOCK, 0f, 2.739f, .174f + i * .004f,
                .041f, .38f, .051f, roll = i * .7853982f))
        }
        add(LoomDisplayPart("shrine-sun-core", OCHRE_FROGLIGHT, 0f, 2.739f, .207f,
            .133f, .133f, .031f, lit = true, roll = .7853982f))
        add(LoomDisplayPart("shrine-curtain", RED_WOOL, 0f, 1.605f, -.323f, .659f, 1.078f, .062f))
        for (side in listOf(-1, 1)) {
            val x = side * .363f
            add(LoomDisplayPart("shrine-column$side", POLISHED_BASALT, x, 1.622f, -.123f, .161f, 1.103f, .465f))
            add(LoomDisplayPart("shrine-base$side", CHISELED_DEEPSLATE, x, 1.175f, -.112f, .24f, .216f, .551f))
            add(LoomDisplayPart("shrine-capital$side", CHISELED_TUFF_BRICKS, x, 2.163f, -.103f, .228f, .153f, .529f))
            add(LoomDisplayPart("shrine-vault$side", POLISHED_BLACKSTONE_BRICKS, side * .183f, 2.474f,
                -.1f + side * .004f, .147f, .761f, .517f, roll = side * .542f))
            add(LoomDisplayPart("shrine-rib$side", GOLD_BLOCK, side * .297f, 1.649f, .117f, .041f, .934f, .044f))
            add(LoomDisplayPart("shrine-arch$side", GOLD_BLOCK, side * .149f, 2.353f,
                .162f + side * .005f, .049f, .597f, .052f, roll = side * .535f))

            // A single native candle is six pixels of wax and one pixel of wick.
            val size = if (side < 0) .726f else .528f
            add(LoomDisplayPart("shrine-saucer$side", GOLD_BLOCK, x, 1.093f, .346f, .169f, .052f, .165f))
            add(LoomDisplayPart("shrine-candle$side", CANDLE, x, 1.115f + size / 2, .346f, .734f, size, .734f))
            add(LoomDisplayPart("shrine-flame$side", OCHRE_FROGLIGHT, x, 1.134f + size * .4375f, .346f,
                .04f, .08f, .041f, lit = true, roll = side * .126f))
        }
        add(LoomDisplayPart("shrine-pedestal", POLISHED_BLACKSTONE, 0f, 1.239f, -.037f, .241f, .347f, .235f))
        add(LoomDisplayPart("shrine-chalice", GOLD_BLOCK, 0f, 1.416f, -.036f, .392f, .069f, .389f))
        add(LoomDisplayPart("shrine-relic", AMETHYST_CLUSTER, 0f, 1.777f, -.026f, .573f, .664f, .552f, lit = true))
        add(LoomDisplayPart("shrine-keystone", GOLD_BLOCK, 0f, 2.792f, -.092f, .158f, .158f, .553f, roll = .7853982f))
    }

    private fun MutableList<LoomDisplayPart>.archive() {
        seal("terminal", .211f, 1.477f, .043f)
        add(LoomDisplayPart("terminal-stand", POLISHED_BASALT, -.098f, 1.238f, -.234f, .334f, .345f, .292f))
        // Bezel, phosphor, script and cursor share the pitch of the terminal.
        val tilt = -.19f
        fun screen(key: String, mat: Material, x: Float, y: Float, z: Float, w: Float, h: Float, d: Float, lit: Boolean = false) {
            add(LoomDisplayPart("terminal-$key", mat, -.098f + x, 1.627f + y * cos(tilt) - z * sin(tilt),
                -.205f + y * sin(tilt) + z * cos(tilt), w, h, d, tilt, lit))
        }
        screen("housing", NETHERITE_BLOCK, 0f, 0f, 0f, .712f, .531f, .407f)
        for (i in 0..2) {
            screen("vent$i", GOLD_BLOCK, -.282f + i * .047f, .234f, .211f, .022f, .031f, .029f)
        }
        screen("bezel", WEATHERED_COPPER, 0f, 0f, .21f, .629f, .419f, .063f)
        screen("screen", GREEN_CONCRETE, 0f, 0f, .242f, .555f, .342f, .036f)
        screen("heading", LIME_CONCRETE, -.064f, .099f, .262f, .339f, .039f, .012f, true)
        screen("line", LIME_CONCRETE, -.014f, .012f, .262f, .439f, .024f, .012f, true)
        screen("prompt", LIME_CONCRETE, -.149f, -.077f, .262f, .166f, .025f, .012f, true)
        screen("cursor", VERDANT_FROGLIGHT, -.012f, -.076f, .262f, .043f, .05f, .012f, true)

        add(LoomDisplayPart("terminal-keys", POLISHED_BLACKSTONE, -.156f, 1.129f, .281f, .552f, .086f, .298f, .164f))
        add(LoomDisplayPart("terminal-grid", DEEPSLATE_TILES, -.156f, 1.183f, .242f, .497f, .023f, .143f, .164f))
        add(LoomDisplayPart("terminal-space", IRON_BLOCK, -.184f, 1.16f, .37f, .248f, .025f, .04f, .164f))
        add(LoomDisplayPart("terminal-return", EMERALD_BLOCK, .036f, 1.161f, .366f, .079f, .028f, .048f, .164f, lit = true))
        for (i in 0..1) {
            val x = .292f + i * .023f
            val y = 1.126f + i * .111f
            val z = .26f - i * .022f
            add(LoomDisplayPart("terminal-cover$i", if (i == 0) CRIMSON_PLANKS else STRIPPED_MANGROVE_WOOD,
                x, y, z, .283f, .115f, .341f))
            add(LoomDisplayPart("terminal-pages$i", BONE_BLOCK, x + .008f, y, z + .03f, .276f, .066f, .305f))
        }
        add(LoomDisplayPart("terminal-cell", POLISHED_BASALT, .377f, 1.396f, -.241f, .155f, .657f, .18f))
        add(LoomDisplayPart("terminal-rim", CUT_COPPER, .377f, 1.701f, -.241f, .206f, .11f, .231f))
        add(LoomDisplayPart("terminal-diode", EMERALD_BLOCK, .377f, 1.774f, -.241f, .104f, .083f, .118f, lit = true))
        add(LoomDisplayPart("terminal-cable", COPPER_BLOCK, .29f, 1.505f, -.114f, .047f, .322f, .067f, roll = -.72f))
        add(LoomDisplayPart("terminal-jack", GOLD_BLOCK, .39f, 1.61f, -.121f, .088f, .101f, .09f))
    }
}
