package ru.arc.radio

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.util.UUID

class RadioAudienceTest : FunSpec({
    val overworld = UUID.randomUUID()
    val nether = UUID.randomUUID()
    val dj = listener(overworld, x = 10.0)
    val edge = listener(overworld, x = 13.0, y = 4.0)
    val out = listener(overworld, x = 15.01)
    val otherWorld = listener(nether, x = 10.0)
    val players = listOf(dj, edge, out, otherWorld)

    test("network includes all local worlds and a named server receives only its own broadcast") {
        RadioScope.Network.localAudience("spawn", players) shouldBe players.map { it.id }.toSet()
        RadioScope.Network.networkRoute("spawn") shouldBe true
        RadioScope.Server("spawn").localAudience("spawn", players) shouldBe players.map { it.id }.toSet()
        RadioScope.Server("survival").localAudience("spawn", players) shouldBe emptySet()
        RadioScope.Server("spawn").networkRoute("spawn") shouldBe false
        RadioScope.Server("survival").networkRoute("spawn") shouldBe true
    }

    test("world uses the exact local world ID and stays on the backend") {
        val scope = RadioScope.World(overworld, "world")
        scope.localAudience("spawn", players) shouldBe setOf(dj.id, edge.id, out.id)
        scope.networkRoute("spawn") shouldBe false
    }

    test("radius follows the DJ and includes the exact 3D boundary in that world only") {
        val scope = RadioScope.Radius(dj.id, 5)
        scope.localAudience("spawn", players) shouldBe setOf(dj.id, edge.id)
        val moved = dj.copy(world = nether)
        scope.localAudience("spawn", listOf(moved, edge, otherWorld)) shouldBe setOf(dj.id, otherWorld.id)
        scope.localAudience("spawn", listOf(edge)) shouldBe emptySet()
        scope.networkRoute("spawn") shouldBe false
    }
})

private fun listener(world: UUID, x: Double, y: Double = 0.0) = RadioListener(UUID.randomUUID(), world, x, y, 0.0)
