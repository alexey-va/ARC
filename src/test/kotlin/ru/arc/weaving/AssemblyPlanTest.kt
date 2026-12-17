package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.bukkit.DyeColor
import org.bukkit.Material

class AssemblyPlanTest : FunSpec({
    val model = LoomDisplayModel(LoomType.ASSEMBLY)
    val products = listOf(
        "furnituresplus:cyan_wooden_sofa_left", "furnituresplus:iron_sofa_middle", "furnituresplus:amethys_buffet_table",
        "furnituresplus:red_wooden_hanginglamp", "furnituresplus:amethyst_storage_furniture", "furnituresplus:radio",
        "gardenplus:banc_oak_droit", "gardenplus:peony_big_barrel", "gardenplus:plantesuspendu_birch",
        "royal:royal_chair_3", "royal:royal_carpet_2", "royal:royal_curtain_2", "royal:royal_table_war",
        "royal:royal_statue_2", "royal:royal_vase_4", "royal:royal_frame_1", "royal:royal_glasses_2",
    )

    test("fittings travel from the highlighted point to their own joint and only the vise completes the order") {
        for (id in products) {
            val game = WorkshopMotion(LoomType.ASSEMBLY, 0, assemblyId = id)
            val stages = checkNotNull(game.pose.assembly).steps
            var tick = 0
            fun pose() = model.moving(DyeColor.CYAN, game.pose).associateBy { it.key }
            var serial = 0
            for ((i, stage) in stages.withIndex()) {
                if (game.pose.gauge != null) {
                    tick = game.tighten(tick)
                    serial++
                    game.finished shouldBe false
                    game.pose.progress shouldBe 0
                    game.pose.fitted shouldBe i
                }
                val piece = stage.pieces.first()
                val start = pose().getValue(piece.key)
                val point = checkNotNull(game.target)
                point.step shouldBe serial++
                point.copy(step = 0) shouldBe stage.target.frontContact(game.type, game.pose)
                (point.z > start.z + start.depth / 2) shouldBe true
                game.touch(point, tick) shouldBe WorkshopMotion.Sound.PUNCH
                game.touch(point, tick) shouldBe null
                game.tick(tick + 4)
                val mid = pose().getValue(piece.key)
                (mid != start) shouldBe true
                game.target shouldBe null
                tick += 8
                game.tick(tick)
                val seated = pose().getValue(piece.key)
                seated.x shouldBe piece.x
                seated.y shouldBe piece.y
                seated.z shouldBe piece.z
                game.pose.progress shouldBe 0
            }
            game.finished shouldBe false
            game.tighten(tick)
            game.pose.progress shouldBe 1
            game.finished shouldBe true
            val pieces = model.frame + model.moving(DyeColor.CYAN, game.pose)
            pieces.distinctBy { it.key }.size shouldBe pieces.size
            (pieces.size <= 72) shouldBe true
        }
    }

    test("sofa modules mirror the arm, while a middle unit gets metal fittings") {
        fun sofa(suffix: String) = AssemblyPlan("furnituresplus:red_wooden_sofa_$suffix").steps.last()
        (sofa("left").target.x < 0) shouldBe true
        sofa("left").target.x shouldBe -sofa("right").target.x
        sofa("middle").pieces.count { it.material == Material.IRON_BLOCK } shouldBe 2
    }
})
