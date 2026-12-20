package ru.arc

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.bukkit.plugin.PluginDescriptionFile
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import org.mockbukkit.mockbukkit.inventory.ItemStackMock
import ru.arc.config.ConfigManager
import ru.arc.coreplugin.ArcCorePlugin
import ru.arc.gui.GuiItems
import ru.arc.gui.MockGuiItemFactory
import ru.arc.util.GuiUtils
import ru.arc.util.ItemStackFactory
import ru.arc.util.Logging
import java.io.File
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.jar.JarFile

abstract class TestBase {

    companion object {
        private val mockGuiItemFactory = MockGuiItemFactory()

        init {
            Logging.disableLokiAppender = true
            Logging.quietMode = false
            Logging.bootstrapForTests()

            // Use MockBukkit's ItemStackMock instead of real ItemStack to avoid Paper ClassLoader issues
            ItemStackFactory.factory = { material, amount -> ItemStackMock(material, amount) }

            // Use mock GuiItem factory to avoid Paper ClassLoader issues with InventoryFramework
            GuiItems.factory = mockGuiItemFactory

        }
    }

    protected lateinit var server: ServerMock
    protected lateinit var plugin: ARC
    protected lateinit var dataPath: Path

    @BeforeEach
    open fun setUpBase() {
        // Ensure clean state before mocking
        if (MockBukkit.isMocked()) {
            MockBukkit.unmock()
        }
        ConfigManager.clear()

        server = MockBukkit.mock(ArcTestServerMock())
        loadArcCoreHostForTest()

        // Set server name first
        ARC.serverName = "test-server"

        // Load the plugin - must succeed for tests to run
        plugin = MockBukkit.load(ARC::class.java)
        awaitMainThreadFuture(server, plugin.readiness())
        ARC.plugin = plugin
        dataPath = plugin.dataFolder.toPath()

        // Copy test schematics after plugin is loaded
        createMockDataFiles(plugin.dataFolder)
    }

    /**
     * Creates mock data files needed for tests.
     * Config files are created by the plugin in onLoad().
     * This method only creates test-specific files like schematics.
     */
    protected open fun createMockDataFiles(dataFolder: File) {
        // Create schematics folder and copy test schematics
        val schematicsDir = File(dataFolder, "schematics")
        schematicsDir.mkdirs()
        copyTestResource("amogus_1.schem", File(schematicsDir, "amogus_1.schem"))

        // Create subdirectories
        File(dataFolder, "lootchests").mkdirs()
        File(dataFolder, "stocks").mkdirs()
        File(dataFolder, "treasures").mkdirs()

        // Create empty lang.json to suppress warning
        File(dataFolder, "lang.json").writeText("{}")

        // Fix announce.yml if it has wrong format (Array instead of Map)
        val announceFile = ConfigManager.moduleYamlPath(dataFolder.toPath(), "announce.yml").toFile()
        if (announceFile.exists()) {
            val content = announceFile.readText()
            if (content.contains("messages: []")) {
                announceFile.writeText(content.replace("messages: []", "messages: {}"))
            }
        }
    }

    /**
     * Helper to create a config file with content.
     */
    protected fun createConfigFile(dataFolder: File, name: String, content: String) {
        val file = File(dataFolder, name)
        file.parentFile?.mkdirs()
        file.writeText(content)
    }

    /**
     * Creates a mock schematic file for testing.
     */
    protected fun createMockSchematic(dataFolder: File, name: String) {
        val schematicsDir = File(dataFolder, "schematics")
        schematicsDir.mkdirs()
        File(schematicsDir, name).createNewFile()
    }

    /**
     * Copies a file from test resources to a destination file.
     */
    protected fun copyTestResource(resourceName: String, destination: File) {
        val resourceStream = javaClass.classLoader.getResourceAsStream(resourceName)
        if (resourceStream != null) {
            destination.parentFile?.mkdirs()
            resourceStream.use { input ->
                destination.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
        }
    }

    @AfterEach
    fun tearDownBase() {
        try {
            plugin.onDisable()
            plugin.closeCompletion().get(10, TimeUnit.SECONDS)
        } catch (_: Exception) {
            // Ignore disable errors
        }
        MockBukkit.unmock()
        ARC.plugin = null
        ARC.serverName = null
        // Clear cached configs to ensure clean state for next test
        ConfigManager.clear()
        // Clear GUI backgrounds cache (may contain test mocks)
        GuiUtils.clearBackgrounds()
        // Clear mock GUI factory state
        mockGuiItemFactory.clear()
    }
}

/** Exercise full shutdown explicitly. Ordinary plugin disable/re-enable keeps the server running. */
internal class ArcTestServerMock : ServerMock() {
    var fullShutdown = false
    override fun isStopping(): Boolean = fullShutdown
}

/** Use ARC's command and permission declarations for alternate runtime profiles. */
internal fun <T : ARC> loadArcProfileForTest(type: Class<T>): T {
    val descriptor = ARC::class.java.classLoader.getResourceAsStream("plugin.yml")
        ?.use { PluginDescriptionFile(it) }
        ?: error("ARC plugin.yml must be available to profile tests")
    return MockBukkit.loadWith(type, descriptor)
}

// The shared test classpath exposes ARC's plugin.yml first. Read the host's own packaged commands.
private val arcCoreDescriptor by lazy {
    val location = ArcCorePlugin::class.java.protectionDomain.codeSource.location
    JarFile(File(location.toURI())).use { jar ->
        jar.getInputStream(requireNotNull(jar.getEntry("plugin.yml"))).use { it.readBytes() }
    }
}

internal fun loadArcCoreHostForTest(): ArcCorePlugin {
    val descriptor = PluginDescriptionFile(arcCoreDescriptor.inputStream())
    check(descriptor.main == ArcCorePlugin::class.java.name)
    return MockBukkit.loadWith(ArcCorePlugin::class.java, descriptor)
}

/** Drive native attachment while the real worker prepares; never join a future that needs a server tick. */
internal fun <T> awaitMainThreadFuture(server: ServerMock, future: CompletableFuture<T>): T {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
    while (!future.isDone && System.nanoTime() < deadline) {
        server.scheduler.performOneTick()
        Thread.sleep(1)
    }
    return future.get(1, TimeUnit.SECONDS)
}
