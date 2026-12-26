package ru.arc.cosmetics

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import ru.arc.ARC
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.hooks.HookRegistry
import ru.arc.hooks.luckperms.LuckPermsHook
import java.nio.file.Files
import java.security.MessageDigest
import java.sql.DriverManager
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.logging.Logger

class WardrobeParticlesGatewayTest : StringSpec({
    "a registered PlayerParticles keeps the ARC renderer and its catalogue disabled on a main node" {
        val previous = ARC.serverName
        val previousPlugin = mockk<Plugin>()
        val plugin = mockk<Plugin> {
            every { server.pluginManager.getPlugin("PlayerParticles") } returns previousPlugin
            every { logger } returns Logger.getAnonymousLogger()
        }
        try {
            ARC.serverName = "spawn"
            Tasks.withScheduler(TestTaskScheduler()) {
                WardrobeParticlesGateway(plugin).use { gateway ->
                    gateway.snapshot(mockk<Player>()).available shouldBe false
                    WardrobeParticlesGateway.ready("arc_frost") shouldBe false
                }
            }
        } finally {
            ARC.serverName = previous
        }
    }

    "starter, rank and certificate grants stay distinct and a revoked selection cannot be applied" {
        particleFixture {
            val starters = snapshot()
            starters.presets.size shouldBe 6
            starters.resolvePreset("arc_angel") shouldBe null
            permissions += "playerparticles.style.wings"
            permissions += "playerparticles.style.halo"
            snapshot().presets.size shouldBe 6
            permissions += "playerparticles.effect.dust"
            val ranked = snapshot()
            ranked.presets.size shouldBe 7
            ranked.resolvePreset("arc_angel")?.active shouldBe false
            permissions -= "playerparticles.style.halo"
            effects.applyPreset(player, "arc_angel", ranked).join().applied shouldBe false
            effects.applyPreset(player, "arc_angel", starters).join().applied shouldBe false
            effects.applyPreset(player, "arc_ember", starters.copy(playerId = UUID.randomUUID())).join().applied shouldBe false
            values.isEmpty() shouldBe true
            permissions += "arc.cosmetics.particles.arc_angel"
            select("arc_angel").outfitPreset() shouldBe "arc_angel"
            permissions -= "arc.cosmetics.particles.arc_angel"
            snapshot().activeCount shouldBe 0
            select("arc_frost").outfitPreset() shouldBe "arc_frost"
        }
    }

    "rank slots enforce the highest grant, reject stale clicks and preserve the first equipped effect on downgrade" {
        particleFixture {
            snapshot().limit shouldBe 1
            permissions += "playerparticles.particles.max.1"
            val single = select("arc_frost")
            single.limit shouldBe 1
            effects.addPreset(player, "arc_angler", single).join().applied shouldBe false
            permissions += "playerparticles.particles.max.2"
            val pair = add("arc_angler")
            pair.limit shouldBe 2
            pair.activeCount shouldBe 2
            pair.activeIds().toList() shouldBe listOf("arc_frost", "arc_angler")
            pair.outfitPreset() shouldBe null
            values[WardrobeParticlesGateway.EFFECT] shouldBe "arc_frost,arc_angler"
            effects.addPreset(player, "arc_ember", pair).join().applied shouldBe false
            permissions -= "playerparticles.particles.max.2"
            effects.removePreset(player, "arc_angler", pair).join().applied shouldBe false
            snapshot().outfitPreset() shouldBe "arc_frost"
            values[WardrobeParticlesGateway.EFFECT] shouldBe "arc_frost,arc_angler"
            permissions += "playerparticles.particles.max.2"
            snapshot() shouldBe pair
            val remove = effects.removePreset(player, "arc_frost", pair)
            scheduler.tick()
            remove.join().applied shouldBe true
            snapshot().outfitPreset() shouldBe "arc_angler"
            values[WardrobeParticlesGateway.EFFECT] shouldBe "arc_angler"
            effects.removePreset(player, "arc_frost", snapshot()).join().applied shouldBe false
            val last = effects.removePreset(player, "arc_angler", snapshot())
            scheduler.tick()
            last.join().applied shouldBe true
            values[WardrobeParticlesGateway.EFFECT] shouldBe "off"
        }
    }

    "combinations never exceed five, duplicate a preset, bypass access or change the replace action" {
        particleFixture {
            permissions += setOf("playerparticles.particles.max.2", "playerparticles.particles.max.3")
            val one = select("arc_meadow")
            one.limit shouldBe 3
            effects.addPreset(player, "arc_meadow", one).join().applied shouldBe false
            effects.addPreset(player, "arc_angel", one).join().applied shouldBe false
            effects.addPreset(player, "arc_frost,arc_ember", one).join().applied shouldBe false
            val oldRank = add("arc_ember")
            permissions += "playerparticles.particles.max.5"
            effects.addPreset(player, "arc_frost", oldRank).join().applied shouldBe false
            snapshot().limit shouldBe 5
            add("arc_frost")
            add("arc_angler")
            val full = add("arc_petals")
            full.activeCount shouldBe 5
            effects.addPreset(player, "arc_wayfarer", full).join().applied shouldBe false
            values[WardrobeParticlesGateway.EFFECT] shouldBe "arc_meadow,arc_ember,arc_frost,arc_angler,arc_petals"
            select("arc_ember").activeIds() shouldBe setOf("arc_ember")
            values[WardrobeParticlesGateway.EFFECT] shouldBe "arc_ember"
        }
    }

    "reads ignore invalid combinations and filter revoked grants without rewriting shared selections" {
        particleFixture(legacy = true) {
            permissions += setOf("playerparticles.particles.max.5", "playerparticles.effect.dolphin", "playerparticles.style.arrows")
            val old = snapshot()
            old.legacyId shouldBe "legacy_dolphin"
            effects.addPreset(player, "arc_frost", old).join().applied shouldBe false
            effects.removePreset(player, "legacy_dolphin", old).join().applied shouldBe false
            for (saved in listOf("arc_frost,arc_frost", "arc_frost,unknown", "arc_frost,", "legacy_dolphin,arc_frost",
                "arc_meadow,arc_ember,arc_frost,arc_angler,arc_petals,arc_wayfarer")) {
                values[WardrobeParticlesGateway.EFFECT] = saved
                snapshot().activeCount shouldBe 0
            }
            values[WardrobeParticlesGateway.EFFECT] = "arc_angel,arc_frost"
            permissions += "arc.cosmetics.particles.arc_angel"
            val combined = snapshot()
            combined.activeCount shouldBe 2
            permissions -= "arc.cosmetics.particles.arc_angel"
            snapshot().activeIds() shouldBe setOf("arc_frost")
            effects.addPreset(player, "arc_meadow", combined).join().applied shouldBe false
            effects.removePreset(player, "arc_frost", combined).join().applied shouldBe false
            values[WardrobeParticlesGateway.EFFECT] shouldBe "arc_angel,arc_frost"
            verify(exactly = 0) { hook.setMeta(any(), any(), any()) }
        }
    }

    "partial edits and a matching look keep temporarily unavailable effects" {
        particleFixture {
            permissions += "playerparticles.particles.max.2"
            values[WardrobeParticlesGateway.EFFECT] = "arc_frost,arc_angel"
            val before = snapshot()
            before.hasDormant() shouldBe true
            effects.applyLook(player, "arc_frost", before).join().applied shouldBe true
            verify(exactly = 0) { hook.setMeta(any(), any(), any()) }
            val combined = add("arc_ember")
            values[WardrobeParticlesGateway.EFFECT] shouldBe "arc_frost,arc_angel,arc_ember"
            val change = effects.removePreset(player, "arc_frost", combined)
            scheduler.tick()
            change.join().applied shouldBe true
            values[WardrobeParticlesGateway.EFFECT] shouldBe "arc_angel,arc_ember"
            permissions += "arc.cosmetics.particles.arc_angel"
            snapshot().activeIds() shouldBe setOf("arc_angel", "arc_ember")
        }
    }

    "a viewer can hide all effects without unequipping and cannot double-submit or report a failed save" {
        particleFixture {
            val before = select("arc_meadow")
            val result = effects.setVisible(player, false, before)
            effects.reset(player, before).join().applied shouldBe false
            scheduler.tick()
            result.join().applied shouldBe true
            snapshot().visible shouldBe false
            snapshot().outfitPreset() shouldBe "arc_meadow"
            effects.reset(player, before).join().applied shouldBe false
            ignoreWrite = true
            val change = effects.applyPreset(player, "arc_frost", snapshot())
            scheduler.tick()
            change.join().applied shouldBe false
            snapshot().outfitPreset() shouldBe "arc_meadow"
            ignoreWrite = false
            val reset = effects.reset(player, snapshot())
            scheduler.tick()
            reset.join().applied shouldBe true
            snapshot().activeCount shouldBe 0
            snapshot().visible shouldBe false
        }
    }

    "old active groups never become public unlocks, and reset permanently overrides the old group" {
        particleFixture(legacy = true) {
            snapshot().visible shouldBe false
            snapshot().activeCount shouldBe 0
            permissions += setOf("playerparticles.effect.dolphin", "playerparticles.style.arrows")
            snapshot().legacyId shouldBe "legacy_dolphin"
            snapshot().activeCount shouldBe 1
            snapshot().outfitPreset() shouldBe null
            snapshot().presets.size shouldBe 6
            effects.applyPreset(player, "legacy_dolphin", snapshot()).join().applied shouldBe false
            val clear = effects.reset(player, snapshot())
            scheduler.tick()
            clear.join().applied shouldBe true
            snapshot().activeCount shouldBe 0
            val enable = effects.setVisible(player, true, snapshot())
            scheduler.tick()
            enable.join().applied shouldBe true
            effects.close()
            WardrobeParticlesGateway(previous).use { reloaded ->
                reloaded.snapshot(player).activeCount shouldBe 0
                reloaded.snapshot(player).visible shouldBe true
            }
        }
    }

    "a completed write cannot refresh a disconnected or closed session" {
        particleFixture {
            val write = effects.applyPreset(player, "arc_angler", snapshot())
            online = false
            scheduler.tick()
            write.join().applied shouldBe false
            online = true
            val pending = effects.reset(player, snapshot())
            effects.close()
            pending.isCompletedExceptionally shouldBe true
            snapshot().available shouldBe false
        }
    }

    "legacy SQLite stays unchanged and fixed decorations remain separate from player selections" {
        val dir = Files.createTempDirectory("wardrobe-test")
        val path = dir.resolve("particles db.sqlite")
        try {
            LegacyWardrobeParticles.read(path) shouldBe LegacyWardrobeParticles()
            Files.exists(path) shouldBe false
            val first = UUID.randomUUID()
            val second = UUID.randomUUID()
            val third = UUID.randomUUID()
            DriverManager.getConnection("jdbc:sqlite:$path").use { db ->
                db.createStatement().use { sql ->
                    sql.execute("create table playerparticles_settings(player_uuid text, particles_hidden integer)")
                    sql.execute("create table playerparticles_group(uuid text, owner_uuid text, name text)")
                    sql.execute("create table playerparticles_particle(group_uuid text, effect text, style text)")
                    sql.execute("create table playerparticles_fixed(world text, xPos real, yPos real, zPos real, particle_uuid text)")
                    sql.execute("insert into playerparticles_settings values ('broken',1),('$first',1),(null,1),('$second',0)")
                    sql.execute("insert into playerparticles_group values ('a','$first','Active'),('b','$first','saved'),('bad','1-2-3-4-5','active'),('c','$second','active'),('d','$third','active')")
                    sql.execute("insert into playerparticles_particle values ('bad','snowflake','move')")
                    sql.execute("insert into playerparticles_particle values ('a','dripping_water','overhead'),('a','cloud','death'),('b','dust','orbit'),('c','dragon_breath','arrows'),('d','dust','wings'),(null,'note','normal')")
                    sql.execute("alter table playerparticles_particle add column uuid text")
                    sql.execute("alter table playerparticles_particle add column note integer")
                    sql.execute("update playerparticles_particle set uuid = 'note-1', note = 5 where group_uuid is null")
                    sql.execute("insert into playerparticles_fixed values ('world', 1.5, 65.0, -3.0, 'note-1')")
                }
            }
            val sha256 = MessageDigest.getInstance("SHA-256")
            val before = sha256.digest(Files.readAllBytes(path))
            val imported = LegacyWardrobeParticles.read(path)
            imported.skippedInvalidUuids shouldBe 3
            imported.scenes shouldBe listOf(WardrobeSceneEffect("world", 1.5, 65.0, -3.0, "note", "normal", 5))
            imported.hidden shouldBe setOf(first)
            imported.selected shouldBe mapOf(first to "legacy_rain", second to "legacy_dragon_breath")
            sha256.digest(Files.readAllBytes(path)).contentEquals(before) shouldBe true
        } finally {
            Files.deleteIfExists(path)
            Files.deleteIfExists(dir)
        }
    }
})

private fun particleFixture(legacy: Boolean = false, test: ParticleFixture.() -> Unit) {
    val scheduler = TestTaskScheduler()
    Tasks.withScheduler(scheduler) {
        val old = HookRegistry.luckPermsHook
        val fixture = ParticleFixture(scheduler, legacy)
        try {
            HookRegistry.luckPermsHook = fixture.hook
            fixture.effects.use { fixture.test() }
        } finally {
            HookRegistry.luckPermsHook = old
        }
    }
}

private class ParticleFixture(val scheduler: TestTaskScheduler, legacy: Boolean) {
    val id = UUID.randomUUID()
    val permissions = mutableSetOf("arc.wardrobe.starter")
    val values = mutableMapOf<String, String>()
    var online = true
    var ignoreWrite = false
    val previous = if (legacy) LegacyWardrobeParticles(setOf(id), mapOf(id to "legacy_dolphin")) else LegacyWardrobeParticles()
    val effects = WardrobeParticlesGateway(previous)
    val player = mockk<Player> {
        every { uniqueId } returns id
        every { isOnline } answers { online }
        every { isDead } returns false
        every { hasPermission(any<String>()) } answers { firstArg<String>() in permissions }
    }
    val hook = mockk<LuckPermsHook> {
        every { cachedMetaLookup(id) } returns values::get
        every { getCachedMeta(id, any()) } answers { values[secondArg<String>()] }
        every { setMeta(id, any(), any()) } answers {
            if (!ignoreWrite) values[secondArg<String>()] = thirdArg<String>()
            CompletableFuture.completedFuture(null)
        }
    }

    fun snapshot() = effects.snapshot(player)

    fun add(id: String): ParticlePresetsSnapshot {
        val change = effects.addPreset(player, id, snapshot())
        scheduler.tick()
        change.join().applied shouldBe true
        return snapshot()
    }

    fun select(id: String): ParticlePresetsSnapshot {
        val change = effects.applyPreset(player, id, snapshot())
        scheduler.tick()
        change.join().applied shouldBe true
        return snapshot()
    }
}
