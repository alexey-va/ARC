package ru.arc.landsui

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import me.angeschossen.lands.api.player.LandPlayer
import java.nio.file.Path
import java.util.jar.JarFile

class LandsNativeVersionTest : StringSpec({
    val api = LandPlayer::class.java
    val loader = api.classLoader

    "only audited versions expose native actions" {
        for (version in listOf("", "8.6.6", "8.9.7", "9.4.0-dev", "9.4.1", "9.5.0")) {
            LandsNativeVersion.find(version) shouldBe null
            shouldThrow<IllegalArgumentException> { LandsPlayerNameDirectory.resolve(loader, version) }
            shouldThrow<IllegalArgumentException> { nativeLandsRoleEditing(loader, version) }
            shouldThrow<IllegalArgumentException> { LandsNativeMenus.bind(loader, version) }
            if (version != "8.6.6") shouldThrow<IllegalArgumentException> { nativeLandsClaimQuote(loader, version) }
        }
    }

    // The compile-only API has no implementation classes. With -PlandsJar, use its own
    // descriptor, never the filename or a class name shared by two different versions.
    val runtime = JarFile(Path.of(api.protectionDomain.codeSource.location.toURI()).toFile()).use { jar ->
        if (jar.getEntry("me/angeschossen/lands/Lands.class") == null) return@use null
        jar.getInputStream(checkNotNull(jar.getEntry("plugin.yml"))).bufferedReader().useLines { lines ->
            lines.first { it.startsWith("version:") }.substringAfter(':').trim().trim('"', '\'')
        }
    }
    if (runtime != null) {
        "Lands $runtime binds the actual NORMAL claim counter and aggregate calculator" {
            nativeLandsClaimQuote(loader, runtime)
        }
        if (runtime != "8.6.6") {
            "Lands $runtime resolves the native area role menu" {
                LandsNativeMenus.bind(loader, runtime)
            }
            "Lands $runtime resolves the role guards and cancellation dispatcher" {
                nativeLandsRoleEditing(loader, runtime)
            }
            "Lands $runtime resolves both player lookups before accessing the live directory" {
                LandsPlayerNameDirectory.resolve(loader, runtime)
            }
            "Lands $runtime exposes the two plot readers with their exact types" {
                val names = LandsNativeVersion.requireKnown(runtime)
                val root = "me.angeschossen.lands.Dgduf.RLHXh"
                val player = loader.loadClass("$root.lGdKv.RLHXh.Dgduf")
                val auto = player.getMethod(names.autoMode)
                auto.declaringClass shouldBe player
                auto.returnType.name shouldBe "$root.lGdKv.UhzX"
                val mode = auto.returnType.getField("RLHXh").type
                mode.name shouldBe "$root.lGdKv.Dgduf"
                mode.isEnum shouldBe true
                val selection = loader.loadClass("$root.OvlG.pdjAO")
                val fullHeight = selection.getMethod(names.fullHeight)
                fullHeight.declaringClass shouldBe selection
                fullHeight.returnType shouldBe Boolean::class.javaPrimitiveType
            }
        }
    }
})
