package ru.arc.hooks

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Location
import org.bukkit.plugin.ServicePriority
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.ruscrafting.ecia.api.CrateLocationService
import java.util.function.Supplier

class ManagedCratesTest : StringSpec({
    "ARC can load before the owner and observes late service registration, failure and removal" {
        MockBukkitTestRuntime.open().use { paper ->
            val names = setOf(EarlyCrateProbe::class.java.name, ManagedCrates::class.java.name)
            var visible = false
            var prematureLoads = 0
            val loader = object : ClassLoader(EarlyCrateProbe::class.java.classLoader) {
                override fun loadClass(name: String, resolve: Boolean): Class<*> {
                    if (name.startsWith("ru.ruscrafting.ecia.api.") && !visible) {
                        prematureLoads++
                        throw ClassNotFoundException(name)
                    }
                    if (name !in names) return super.loadClass(name, resolve)
                    findLoadedClass(name)?.let { return it }
                    val bytes = requireNotNull(getResourceAsStream(name.replace('.', '/') + ".class")).use { it.readBytes() }
                    return defineClass(name, bytes, 0, bytes.size)
                }
            }
            val probe = loader.loadClass(EarlyCrateProbe::class.java.name).getDeclaredConstructor()
                .also { it.isAccessible = true }.newInstance() as Supplier<*>
            probe.get() shouldBe (false to false)
            prematureLoads shouldBe 0

            visible = true
            val owner = paper.createSimplePlugin("ArcExcellentCrates")
            probe.get() shouldBe (false to null)
            var failing = false
            val service = CrateLocationService { check(!failing); true }
            val services = owner.server.servicesManager
            services.register(CrateLocationService::class.java, service, owner, ServicePriority.Normal)
            probe.get() shouldBe (true to true)
            failing = true
            probe.get() shouldBe (true to null)
            services.unregister(CrateLocationService::class.java, service)
            probe.get() shouldBe (false to null)
        }
    }
})

private class EarlyCrateProbe : Supplier<Pair<Boolean, Boolean?>> {
    override fun get() = (ManagedCrates.service() != null) to ManagedCrates.contains(Location(null, 0.0, 0.0, 0.0))
}
