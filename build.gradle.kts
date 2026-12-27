import org.gradle.api.provider.Property
import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters
import org.gradle.internal.os.OperatingSystem
import ru.arc.testing.containers.RedisTestService
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.Properties
import java.net.Socket
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.time.Duration
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

buildscript {
    val arcCoreVersion: String by project
    // Gradle resolves this classpath even for profiles that never start Redis.
    val shared = providers.gradleProperty("paperE2eInputs").orNull
    repositories {
        maven(shared?.let { file(it).resolve("maven").toURI() } ?: uri("https://repo.rus-crafting.ru/grocermc/")) {
            content { includeModule("ru.ruscrafting.arc", "arc-core-integration-testing") }
        }
        mavenCentral()
    }
    dependencies {
        classpath("ru.ruscrafting.arc:arc-core-integration-testing:$arcCoreVersion")
    }
}

abstract class E2eRedisService : BuildService<E2eRedisService.Parameters>, AutoCloseable {
    interface Parameters : BuildServiceParameters {
        val image: Property<String>
    }

    private var redis: RedisTestService? = null
    private var catalogHeartbeat: ScheduledExecutorService? = null

    private fun service(): RedisTestService = synchronized(this) {
        redis ?: RedisTestService.Companion.start(parameters.image.get()).also { redis = it }
    }

    val endpoint get() = service().endpoint

    fun startCatalogHeartbeat(refresh: Runnable) {
        synchronized(this) {
            if (catalogHeartbeat != null) return
            catalogHeartbeat = Executors.newSingleThreadScheduledExecutor { task ->
                Thread(task, "arc-e2e-glyph-catalog-refresh").apply { isDaemon = true }
            }.also { scheduler ->
                scheduler.scheduleAtFixedRate({
                    try {
                        refresh.run()
                    } catch (failure: Exception) {
                        System.err.println("Could not refresh disposable E2E glyph catalog: $failure")
                    }
                }, 45, 45, TimeUnit.SECONDS)
            }
        }
    }

    override fun close() {
        synchronized(this) {
            catalogHeartbeat?.shutdownNow()
            catalogHeartbeat = null
            redis?.close()
            redis = null
        }
    }
}

plugins {
    id("io.github.drownek.plugwright") version "2.0.4"
    java
    kotlin("jvm") version "2.3.0"
    id("com.gradleup.shadow") version "9.3.0"
    jacoco
}

group = "ARC"
version = "1.4.695"
description = "ARC"
val pluginVersion = version.toString()
val arcCoreVersion: String by project
val arcCorePluginVersion: String by project
val arcDungeonsPluginVersion: String by project
val arcDungeonsCoreApiVersion: String by project
val adaptApiVersion = "2.2.7-r4"
val adaptApi = "ru.ruscrafting.thirdparty:adapt-api:$adaptApiVersion"
val landsJar = providers.gradleProperty("landsJar").orNull?.let(::file)
if (landsJar != null) require(landsJar.isFile) { "Lands JAR does not exist: $landsJar" }
val landsCompileDependency: Any = landsJar?.let { files(it) } ?: libs.com.github.angeschossen.landsapi
val crateApiJar = providers.gradleProperty("crateApiJar").orNull?.let(::file)
if (crateApiJar != null) require(crateApiJar.isFile) { "Crate API JAR does not exist: $crateApiJar" }
val crateApiDependency: Any = crateApiJar?.let { files(it) } ?: "ru.ruscrafting.arc:arc-crate-api:0.1.2"

// Compile against the host facade only. Its fat runtime JAR embeds older consumer
// implementation classes; allowing those onto compileClasspath can mask the explicitly
// selected arc-core version (for example the new viewer-glow completion methods).
val coreHostCompile by configurations.creating { isCanBeConsumed = false; isTransitive = false }
val coreHostCompileJar = tasks.register<Jar>("coreHostCompileJar") {
    from({ coreHostCompile.map { zipTree(it) } })
    include("ru/arc/coreplugin/**")
    archiveFileName.set("arc-core-host-compile.jar")
    destinationDirectory.set(layout.buildDirectory.dir("provider-compile-api"))
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}


java { toolchain { languageVersion.set(JavaLanguageVersion.of(25)) } }
kotlin { jvmToolchain(25) }

val integrationTestSourceSet = sourceSets.create("integrationTest") {
    kotlin.srcDir("src/integrationTest/kotlin")
    compileClasspath += sourceSets.main.get().output + sourceSets.test.get().output
    runtimeClasspath += sourceSets.main.get().output + sourceSets.test.get().output
}
kotlin.target.compilations.getByName("integrationTest")
    .associateWith(kotlin.target.compilations.getByName("main"))

repositories {
    exclusiveContent {
        forRepository { mavenCentral { name = "RebarCentral" } }
        filter {
            includeModule("io.github.pylonmc", "rebar")
            includeModule("io.github.pylonmc", "pylon")
        }
    }
    mavenCentral {
        name = "CitizensLibby"
        content { onlyForConfigurations("e2eCitizensLibby") }
    }
    // Jenkins publishes these pinned plugin builds as artifacts without Maven metadata.
    mapOf("MyWorlds" to "370/artifact/target", "BKCommonLib" to "2110/artifact/build").forEach { (plugin, path) ->
        exclusiveContent {
            forRepository {
                ivy("https://ci.mg-dev.eu/job/$plugin/$path/") {
                    name = "BergerHealer$plugin"
                    patternLayout { artifact("[artifact]-[revision].[ext]") }
                    metadataSources { artifact() }
                }
            }
            filter { includeModule("com.bergerkiller.bukkit", plugin) }
        }
    }
    providers.gradleProperty("originApiRepository").orNull?.let { staging ->
        maven(staging) { content { includeModule("ru.ruscrafting.arc", "arc-origin-api") } }
    }
    exclusiveContent {
        forRepository { maven("https://repo.codemc.io/repository/maven-public/") { name = "CodeMCNbt" } }
        filter { includeGroup("de.tr7zw") }
    }
    exclusiveContent {
        forRepository { maven("https://repo.auxilor.io/repository/maven-public/") }
        filter {
            includeModule("com.willfp", "EcoJobs")
            includeModule("com.willfp", "eco")
        }
    }
    mavenLocal()
    maven("https://repo.olziedev.com/") {
        content { includeModule("com.olziedev", "playerwarps-api") }
    }
    maven("https://repo.rosewooddev.io/repository/public/") {
        content { includeGroup("dev.esophose") }
    }
    maven("https://repo.rus-crafting.ru/grocermc/") {
        // Only our releases and the legacy plugins mirrored under their original coordinates.
        // Do not block unrelated dependencies on a timeout from the project repository.
        content {
            includeGroupAndSubgroups("ru.ruscrafting")
            includeModule("bank", "Bank")
            includeModule("betterrtp", "BetterRTP")
            includeModule("com.github.Slimefun", "Slimefun4")
            includeModule("com.github.Zrips", "Jobs")
            includeModule("com.magmaguy", "BetterStructures")
            includeModule("io.josemmo", "Yamipa")
            includeModule("net.advancedplugins", "AdvancedEnchantments")
        }
    }
    maven("https://maven.maxhenkel.de/repository/public") {
        content { includeGroup("de.maxhenkel.voicechat") }
    }
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://oss.sonatype.org/content/groups/public/")
    maven("https://repo.alessiodp.com/releases/")
    exclusiveContent {
        forRepository { maven("https://maven.enginehub.org/repo/") }
        filter {
            includeGroupByRegex("com\\.sk89q(\\..*)?")
            includeGroupByRegex("org\\.enginehub(\\..*)?")
        }
    }
    maven("https://maven.citizensnpcs.co/repo")
    maven("https://repo.codemc.io/repository/maven-public/")
    maven("https://repo.william278.net/releases/")
    maven("https://repo.viaversion.com")
    maven("https://jitpack.io")
    maven("https://mvn-repo.arim.space/lesser-gpl3/")
    maven("https://repo.magmaguy.com/releases")
    maven("https://repo.bluecolored.de/releases")
    maven("https://repo.bg-software.com/repository/api/") {
        content { includeGroup("com.bgsoftware") }
    }
    mavenCentral()
}

dependencies {
    compileOnly(project(":arc-aurora-api"))
    implementation(project(":arc-onboarding-api"))
    // Keep the server API ahead of HuskHomes' bundled older Adventure classes.
    compileOnly("net.kyori:adventure-api:4.26.1")
    // Kotlin coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-jdk8:1.10.2")

    implementation(kotlin("stdlib"))
    implementation("ru.ruscrafting.arc:arc-core:$arcCoreVersion")
    implementation("ru.ruscrafting.arc:arc-core-logging:$arcCoreVersion")
    implementation("ru.ruscrafting.arc:arc-core-metrics:$arcCoreVersion")
    implementation("ru.ruscrafting.arc:arc-core-redis:$arcCoreVersion")
    implementation("ru.ruscrafting.arc:arc-core-sql:$arcCoreVersion")
    implementation("ru.ruscrafting.arc:arc-core-telemetry:$arcCoreVersion")
    implementation("ru.ruscrafting.arc:arc-core-paper:$arcCoreVersion")
    implementation("ru.ruscrafting.arc:arc-core-paper-api:$arcCoreVersion")
    coreHostCompile("ru.ruscrafting:ArcCore:$arcCorePluginVersion")
    compileOnly(files(coreHostCompileJar))
    testCompileOnly(files(coreHostCompileJar))
    testRuntimeOnly("ru.ruscrafting:ArcCore:$arcCorePluginVersion") { isTransitive = false }
    implementation("ru.ruscrafting.arc:arc-core-menu:$arcCoreVersion")
    implementation("ru.ruscrafting.arc:arc-core-paper-menu:$arcCoreVersion")
    implementation("ru.ruscrafting.arc:arc-core-ai:$arcCoreVersion")
    // ARC owns this service API at runtime. Keep the unrelocated contract classes in its provider JAR.
    implementation(project(":arc-staff-spells-api"))
    implementation(project(":arc-dungeons-api"))
    implementation("ru.ruscrafting.arc:arc-mounts-api:0.1.1")
    implementation("ru.ruscrafting.arc:arc-origin-api:0.1.4")
    implementation("ru.ruscrafting.arc:arc-contracts-api:0.1.1")

    // snakeyaml-engine comes transitively from arc-core

    implementation(libs.com.github.stefvanschie.inventoryframework.`if`)
    implementation(libs.com.jeff.media.custom.block.data)
    implementation(libs.de.tr7zw.item.nbt.api)
    implementation(libs.org.apache.logging.log4j.log4j.api)
    implementation(libs.org.apache.logging.log4j.log4j.core)
    implementation(libs.com.google.code.gson.gson)

    // Read-only current profession state; both plugins remain server-provided.
    compileOnly("com.willfp:EcoJobs:2026.33") { isTransitive = false }
    compileOnly("com.willfp:eco:2026.33") { isTransitive = false }

    // ArcExcellentCrates owns this service contract at runtime; never shade it into ARC.
    compileOnly(crateApiDependency)
    compileOnly("ru.ruscrafting.arc:arc-ranks-api:0.1.4")
    compileOnly(libs.io.papermc.paper.paper.api)
    compileOnly("io.github.pylonmc:pylon:0.45.2-26.3") { isTransitive = false }
    compileOnly("io.github.pylonmc:rebar:0.47.1-26.3") { isTransitive = false }
    compileOnly("com.bergerkiller.bukkit:MyWorlds:2.0.1-370")
    compileOnly("com.bergerkiller.bukkit:BKCommonLib:2.0.6-2110")
    compileOnly("de.maxhenkel.voicechat:voicechat-api:2.6.20")
    implementation("com.squareup.okhttp3:okhttp:5.4.0")
    compileOnly("javazoom:jlayer:1.0.1")
    testImplementation("javazoom:jlayer:1.0.1")
    // Exact GravesX 2026.4.9.2 release API. Runtime is server-provided; never shade this GPL-3.0 JAR.
    compileOnly(files("libs/gravesx-api-2026.4.9.2.jar"))
    testImplementation(files("libs/gravesx-api-2026.4.9.2.jar"))
    compileOnly(libs.net.advancedplugins.advancedenchantments)
    compileOnly("io.netty:netty-transport:4.2.7.Final") // Supplied by Paper. Project inventory packets before encoding.
    compileOnly(libs.com.github.retrooper.packetevents.spigot) {
        // PacketEvents is server-provided; its legacy netty-all graph is not part of ARC compilation.
        exclude(group = "io.netty")
    }
    compileOnly(libs.com.denizenscript.denizen) { isTransitive = false }
    compileOnly(libs.com.github.slimefun.slimefun4)
    // SSB is server-provided; compile against its published API without shading it into ARC.
    compileOnly("com.bgsoftware:SuperiorSkyblockAPI:2026.2")
    compileOnly(libs.com.magmaguy.betterstructures)
    compileOnly(libs.betterrtp.betterrtp)
    // Private mirror of the exact server-provided LeafRTP JAR; never shaded.
    compileOnly("ru.ruscrafting.thirdparty:leafrtp-lite:3.2.0")
    compileOnly(libs.dev.espi.protectionstones)
    compileOnly(libs.com.alessiodp.parties.parties.api)
    compileOnly(libs.me.clip.placeholderapi)
    // Exact optional API baseline used by the native Parkour presentation bridge.
    // Parkour remains server-provided and is never shaded into ARC.
    compileOnly("com.github.A5H73Y:Parkour:Parkour-7.2.8-RELEASE.136") { isTransitive = false }
    // Private mirror of the exact server-provided Premium JAR; never shaded.
    compileOnly("ru.ruscrafting.thirdparty:economyshopgui-premium:6.3.0")
    compileOnly(libs.net.william278.huskhomes)
    // These sync-event API classes match the installed HuskSync 3.8.8 build.
    compileOnly("net.william278.husksync:husksync-bukkit:3.8.7+1.21.8") { isTransitive = false }
    // CI uses the current public API. Release verification may supply the exact
    // active server JAR with -PlandsJar=/absolute/path/Lands.jar.
    compileOnly(landsCompileDependency)
    compileOnly(libs.com.github.milkbowl.vaultapi) {
        exclude(group = "org.bukkit", module = "bukkit")
    }
    compileOnly(libs.redis.clients.jedis)
    compileOnly(libs.com.sk89q.worldguard.worldguard.bukkit)
    compileOnly(libs.com.sk89q.worldedit.worldedit.bukkit)
    compileOnly(libs.com.zrips.cmi.api)
    compileOnly(libs.com.olziedev.playerwarps)
    compileOnly(libs.com.github.lonedev6.api.itemsadder)
    compileOnly(libs.net.citizensnpcs.citizens.main) { exclude(group = "*", module = "*") }
    compileOnly("de.bluecolored:bluemap-api:2.7.7")
    compileOnly(libs.com.viaversion.viaversion.api)
    compileOnly(libs.io.josemmo.yamipa)
    compileOnly(libs.net.luckperms.api)
    // Exact API extracted from the active zAuctionHouse 4.0.1.3 release; the
    // upstream project does not publish this release to Maven repositories.
    // This remains compile-only and is never shaded into ARC.
    compileOnly(files("libs/zauctionhouse-api-4.0.1.3.jar"))
    compileOnly(libs.com.github.zrips.jobs)
    compileOnly(libs.bank.bank)
    // API-compatible compile baseline for the active 4.5.13 runtime; never
    // shaded. The private mirror currently publishes 4.5.12.
    compileOnly(libs.ru.ruscrafting.thirdparty.rediseconomy)
    compileOnly(libs.io.lettuce.lettuce.core)
    compileOnly(libs.dev.aurelium.auraskills.api.bukkit)
    compileOnly(adaptApi)
    compileOnly(libs.com.github.zrips.cmilib)
    // These are optional runtime plugins - provided by server at runtime
    // compileOnly("me.ulrich:uclans-api:1.0.0")
    compileOnly("commons-lang:commons-lang:2.6")

    // tests
    testImplementation(platform("org.junit:junit-bom:6.0.3"))
    testImplementation(libs.org.junit.jupiter.junit.jupiter.api)
    testImplementation(libs.org.junit.jupiter.junit.jupiter.engine)
    testImplementation(libs.org.junit.jupiter.junit.jupiter.params)
    testImplementation(libs.com.thedeanda.lorem)
    testImplementation("ru.ruscrafting.arc:arc-core-paper-testing:$arcCoreVersion")
    testImplementation(landsCompileDependency)
    testImplementation(libs.net.advancedplugins.advancedenchantments) { isTransitive = false }
    testImplementation(libs.com.magmaguy.betterstructures) { isTransitive = false }
    testImplementation(project(":arc-aurora-api"))
    testImplementation(libs.test.packetevents.spigot) { exclude(group = "io.netty") }
    testImplementation("org.mockito:mockito-core:5.14.2")
    testImplementation("org.mockito.kotlin:mockito-kotlin:5.4.0")
    testImplementation("com.openai:openai-java:3.5.2") // Matches arc-core-ai 2.7.81 runtime for the bounded-search client test.
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testRuntimeOnly("org.xerial:sqlite-jdbc:3.51.3.0") // Paper supplies SQLite on standalone nodes.
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")

    // Kotest
    testImplementation("io.kotest:kotest-runner-junit5:6.0.7")
    testImplementation("io.kotest:kotest-assertions-core:6.0.7")
    testImplementation("io.kotest:kotest-property:6.0.7")

    // MockK
    testImplementation("io.mockk:mockk:1.14.7")
    testImplementation(libs.com.olziedev.playerwarps)
    testRuntimeOnly("com.bgsoftware:SuperiorSkyblockAPI:2026.2")

    // Testcontainers — integration tests source set
    "integrationTestImplementation"("ru.ruscrafting.arc:arc-core-integration-testing:$arcCoreVersion")
    "integrationTestImplementation"("org.testcontainers:testcontainers-junit-jupiter:2.0.5")
    // Integration tests reuse all test dependencies (Kotest, MockK, Paper API, etc.)
    "integrationTestImplementation"(sourceSets.test.get().output)
    configurations["integrationTestImplementation"].extendsFrom(configurations["testImplementation"])

    testImplementation(libs.com.github.milkbowl.vaultapi) {
        exclude(group = "org.bukkit", module = "bukkit")
    }
    testImplementation(libs.redis.clients.jedis)
    testImplementation(libs.ru.ruscrafting.thirdparty.rediseconomy)
    testImplementation(libs.io.lettuce.lettuce.core)
    testImplementation(libs.net.luckperms.api)
    testImplementation(libs.me.clip.placeholderapi)
    testImplementation(libs.dev.aurelium.auraskills.api.bukkit)
    testImplementation(adaptApi)
    testImplementation("commons-lang:commons-lang:2.6")
    testImplementation(libs.com.zrips.cmi.api)
    testImplementation(libs.net.william278.huskhomes)
    testImplementation("net.william278.husksync:husksync-bukkit:3.8.7+1.21.8") { isTransitive = false }
    testImplementation(libs.net.citizensnpcs.citizens.main) { exclude(group = "*", module = "*") }
    testImplementation(libs.com.denizenscript.denizen) { isTransitive = false }
    testImplementation(libs.com.github.zrips.cmilib)
    testImplementation(libs.com.github.lonedev6.api.itemsadder)
    testImplementation("ru.ruscrafting.thirdparty:leafrtp-lite:3.2.0")
    testImplementation("ru.ruscrafting.thirdparty:economyshopgui-premium:6.3.0")
    // Jackson databind needed for Log4j JsonLayout used in Logging.addLokiAppender()
    testImplementation("com.fasterxml.jackson.core:jackson-databind:2.18.2")
    // Log4j dependencies needed for Logging class
    testImplementation(libs.org.apache.logging.log4j.log4j.api)
    testImplementation(libs.org.apache.logging.log4j.log4j.core)
    // Log4j layout template JSON needed for ThreadContextDataInjector
    testImplementation("org.apache.logging.log4j:log4j-layout-template-json:2.24.1")
    // WorldEdit dependency needed for Building class tests
    testImplementation(libs.com.sk89q.worldedit.worldedit.bukkit)
    testImplementation(crateApiDependency)
    testImplementation("ru.ruscrafting.arc:arc-ranks-api:0.1.4")
}

val runtimeClasspathConfiguration = configurations.named("runtimeClasspath")
val loggingModuleResources =
    zipTree(
        runtimeClasspathConfiguration.map { configuration ->
            configuration.files.first { it.name.startsWith("arc-core-logging") }
        },
    )
val redisModuleResources =
    zipTree(
        runtimeClasspathConfiguration.map { configuration ->
            configuration.files.first { it.name.startsWith("arc-core-redis") }
        },
    )
val schedulingModuleResources =
    zipTree(
        runtimeClasspathConfiguration.map { configuration ->
            configuration.files.first {
                it.name.startsWith("arc-core-") &&
                    !it.name.startsWith("arc-core-logging") &&
                    !it.name.startsWith("arc-core-redis") &&
                    !it.name.startsWith("arc-core-paper") &&
                    !it.name.startsWith("arc-core-velocity")
            }
        },
    )

tasks {
    processResources {
        inputs.property("pluginVersion", pluginVersion)
        filesMatching("plugin.yml") {
            expand(
                "version" to pluginVersion,
                "project" to mapOf("version" to pluginVersion),
            )
        }
    }

    withType<JavaCompile> {
        options.encoding = "UTF-8"
        options.compilerArgs.addAll(listOf("-Xlint:deprecation", "-Xlint:unchecked"))
    }
    withType<Javadoc> { options.encoding = "UTF-8" }
    test {
        // Third-party plugin JARs (HuskHomes) bundle older unrelocated Adventure classes.
        // Prefer the resolved Paper/MockBukkit modules, as the real Paper classloader does.
        classpath = files(classpath.filter { it.name.startsWith("adventure-") }, classpath)
        useJUnitPlatform()
        // The Test worker otherwise defaults to 512 MiB, too small for the full 3,000+ case suite.
        maxHeapSize = "2g"
        systemProperty("arc.test.unit", "true")
        // Forward the deploy helper's catalogue inputs and track their contents.
        providers.systemProperty("arc.rewardCatalogPaths").orNull?.let { paths ->
            systemProperty("arc.rewardCatalogPaths", paths)
            inputs.files(paths.split(File.pathSeparatorChar).map(String::trim).filter(String::isNotEmpty))
                .withPropertyName("rewardCatalogues")
                .withPathSensitivity(PathSensitivity.NONE)
        }
        // MockK/ByteBuddy must self-attach inside the Java 25 test worker. Without
        // these test-only flags it can wait forever for an external attach helper.
        jvmArgs("-Djdk.attach.allowAttachSelf=true", "-XX:+EnableDynamicAgentLoading")
    }

    // Never let the plain archive race with or overwrite the deployable
    // dependency-complete shadow JAR at build/libs/ARC-1.0.jar.
    jar {
        archiveClassifier.set("plain")
    }

    register<Test>("integrationTest") {
        description = "Runs Redis/Testcontainers integration tests (requires Docker)."
        group = "verification"

        testClassesDirs = integrationTestSourceSet.output.classesDirs
        classpath = integrationTestSourceSet.runtimeClasspath
        useJUnitPlatform()

        val os = OperatingSystem.current()
        if (os.isMacOsX) {
            environment(
                "DOCKER_HOST",
                "unix://${System.getProperty("user.home")}/.colima/default/docker.sock",
            )
            environment(
                "TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE",
                "/var/run/docker.sock",
            )
        }

        shouldRunAfter("test")
    }

    shadowJar {
        exclude("ru/arc/aurora/api/**")
        archiveClassifier.set("")

        mergeServiceFiles()
        exclude("ru/arc/paper/runtime/PaperNativeCleanupServiceProvider*.class")
        transform(
            com.github.jengelman.gradle.plugins.shadow.transformers
                .Log4j2PluginsCacheFileTransformer(),
        )

        exclude("META-INF/DEPENDENCIES", "META-INF/LICENSE", "META-INF/NOTICE")

        // ArcCore owns these runtime types. Keep consumer factories and domain APIs local.
        exclude("ru/arc/paper/api/ArcSql*", "ru/arc/paper/api/ArcRedis*", "ru/arc/paper/api/ArcMetric*", "ru/arc/paper/api/ArcSchematic*")
        exclude("ru/arc/paper/api/ArcBlockProtectionService*", "ru/arc/paper/api/ArcNativeCleanupService*")
        exclude("ru/arc/paper/api/ArcVisualPacketBudget*", "ru/arc/paper/api/VisualPacketAdmission*")
        exclude("ru/arc/paper/api/ArcAfkProvider*")
        exclude("ru/arc/paper/api/ArcDisplayPassenger*", "ru/arc/paper/api/ArcScene*", "ru/arc/paper/api/ArcNameplateClaim*")
        exclude("ru/arc/paper/display/PaperDisplayPassengerServiceProvider*")
        exclude("ru/arc/paper/scene/PaperSceneObservationServiceProvider*", "ru/arc/paper/scene/PaperSceneEntityInfoServiceProvider*")
        exclude("ru/arc/paper/packet/PaperVisualPacketRuntime*", "ru/arc/metrics/core/MetricPoint*")
        exclude("ru/arc/paper/sql/PaperSqlServiceProvider*", "ru/arc/paper/sql/SharedPaperSqlService*")
        exclude("ru/arc/paper/redis/PaperRedisServiceProvider*", "ru/arc/paper/redis/SharedPaperRedisService*")
        exclude("ru/arc/paper/metrics/PaperArcMetricsProvider*")
        exclude("ru/arc/redis/RedisTelemetrySink*", "ru/arc/redis/NoOpRedisTelemetrySink*")
        exclude("ru/arc/redis/RedisOperation.class", "ru/arc/redis/RedisOperationResult*", "ru/arc/redis/RedisReconnect*")
        exclude("io/micrometer/core/**", "io/micrometer/common/**", "io/micrometer/observation/**")

        // Canonical logging.yml / redis.yml live in arc-core-* (not duplicated in this repo).
        from(loggingModuleResources) {
            include("modules/logging.yml")
        }
        from(redisModuleResources) {
            include("modules/redis.yml")
        }
        from(schedulingModuleResources) {
            include("modules/scheduling.yml")
        }

        relocate("com.jeff_media.customblockdata", "arc.arc.libs.customblockdata")
        relocate("com.github.stefvanschie.inventoryframework", "arc.arc.libs.inventoryframework")
        relocate("de.tr7zw.changeme.nbtapi", "arc.arc.libs.nbtapi")
    }

    build {
        dependsOn(shadowJar)
    }

    jacocoTestReport {
        dependsOn(test)
        reports {
            xml.required.set(true)
            html.required.set(true)
            csv.required.set(false)
        }

        classDirectories.setFrom(
            files(
                classDirectories.files.map {
                    fileTree(it) {
                        exclude(
                            "**/ARC.class",
                            "**/test/**",
                            "**/*Test*.class",
                            "**/*Mock*.class",
                        )
                    }
                },
            ),
        )
    }

    jacocoTestCoverageVerification {
        violationRules {
            rule {
                limit {
                    minimum = "0.70".toBigDecimal()
                }
            }
        }
    }

    register("publishPlugin") {
        group = "publishing"
        description = "Upload shadow JAR to remote server and run update script via SSH"
        dependsOn(shadowJar)

        doLast {
            val deployFile = rootProject.file("deploy.properties")
            require(deployFile.exists()) {
                "deploy.properties not found. Create it with SERVER_IP=<ip> and SERVER_USER=<user>"
            }

            val props = Properties().apply { deployFile.inputStream().use(::load) }
            val serverIp = requireNotNull(props.getProperty("SERVER_IP")?.trim()) {
                "SERVER_IP is missing in deploy.properties"
            }
            val serverUser = props.getProperty("SERVER_USER")?.trim() ?: "root"

            val jarFile = shadowJar.get().archiveFile.get().asFile
            val remotePath = "$serverUser@$serverIp:~/McFine/update/"

            fun run(vararg cmd: String) {
                val code = ProcessBuilder(*cmd)
                    .inheritIO()
                    .start()
                    .waitFor()
                check(code == 0) { "Command failed (exit $code): ${cmd.joinToString(" ")}" }
            }

            println("Uploading ${jarFile.name} → $remotePath")
            run("scp", jarFile.absolutePath, remotePath)

            println("Running ./update.sh on $serverIp")
            run("ssh", "$serverUser@$serverIp", "cd ~/McFine && ./update.sh")
        }
    }
}

val contractE2eFiles = layout.buildDirectory.dir("plugwright-e2e-generated")
val arcDungeonsE2eFixture = sourceSets.create("arcDungeonsE2eFixture") {
    kotlin.srcDir("src/dungeonsE2eFixture/kotlin")
    resources.srcDir("src/dungeonsE2eFixture/resources")
    compileClasspath += sourceSets.main.get().output
    runtimeClasspath += sourceSets.main.get().output
}
configurations[arcDungeonsE2eFixture.implementationConfigurationName].extendsFrom(configurations.implementation.get())
configurations[arcDungeonsE2eFixture.compileOnlyConfigurationName].extendsFrom(configurations.compileOnly.get())
kotlin.target.compilations.getByName("arcDungeonsE2eFixture")
    .associateWith(kotlin.target.compilations.getByName("main"))
val arcDungeonsE2eFixtureJar = tasks.register<Jar>("arcDungeonsE2eFixtureJar") {
    archiveBaseName.set("ArcDungeonsE2eFixture")
    archiveVersion.set("")
    from(arcDungeonsE2eFixture.output)
}
val cleanupE2e = providers.gradleProperty("cleanupE2e").map(String::toBoolean).orElse(false).get()
val standaloneE2e = providers.gradleProperty("standaloneE2e").map(String::toBoolean).orElse(false).get()
val dialogE2e = providers.gradleProperty("dialogE2e").map(String::toBoolean).orElse(false).get()
val parkourE2e = providers.gradleProperty("parkourE2e").map(String::toBoolean).orElse(false).get()
val dungeonsE2e = providers.gradleProperty("dungeonsE2e").map(String::toBoolean).orElse(false).get()
val contractCrashE2e = providers.gradleProperty("contractCrashE2e").map(String::toBoolean).orElse(false).get()
val containerPreviewE2e = providers.gradleProperty("containerPreviewE2e").map(String::toBoolean).orElse(false).get()
val e2eMinecraftVersion = providers.gradleProperty("e2eMinecraftVersion").orElse("26.3").get()
require(e2eMinecraftVersion == "26.3") { "Expected the current Paper 26.3 E2E profile, got $e2eMinecraftVersion" }
val standardE2eTestFiles = fileTree("src/test/e2e") {
    include("**/*.spec.js")
    // These run with dedicated fixtures in separate profiles.
    exclude(
        "**/dungeons-real-paper.spec.js", "**/container-preview.spec.js", "**/standalone-plugins.spec.js",
        "**/dialog-designs.spec.js", "**/entity-cleanup.spec.js", "**/parkour-real-paper.spec.js",
        "**/contracts-crash.spec.js", "**/node_modules/**",
    )
}.files.map { it.name.removeSuffix(".spec.js") }.sorted().joinToString(",")

fun pinnedE2eDownload(taskName: String, destination: File, url: String, sha256: String) = tasks.register(taskName) {
    inputs.property("url", url)
    inputs.property("sha256", sha256)
    outputs.file(destination)
    outputs.upToDateWhen { false }
    doLast {
        fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
        if (destination.isFile && digest(destination.readBytes()) == sha256) return@doLast
        val client = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(30))
            .build()
        val request = HttpRequest.newBuilder(URI(url))
            .header("User-Agent", "RusCrafting-CI/1.0 (https://github.com/alexey-va/ARC)")
            .timeout(Duration.ofMinutes(2))
            .GET()
            .build()
        fun download(attempt: Int = 1): ByteArray = try {
            val response = client.send(request, HttpResponse.BodyHandlers.ofByteArray())
            val status = response.statusCode()
            if (status == 429 || status >= 500) throw IOException("HTTP $status")
            check(status in 200..299) { "${destination.name} download failed with HTTP $status" }
            response.body()
        } catch (failure: IOException) {
            if (attempt >= 3) throw failure
            logger.warn("Retrying ${destination.name} download after ${failure.message}")
            Thread.sleep(attempt * 1000L)
            download(attempt + 1)
        }
        val bytes = download()
        val actual = digest(bytes)
        check(actual == sha256) {
            "Unexpected ${destination.name} SHA-256: $actual"
        }
        destination.apply {
            parentFile.mkdirs()
            writeBytes(bytes)
        }
    }
}
val contractCitizensJar = contractE2eFiles.map { it.file("Citizens-2.0.45-b4287.jar") }
val prepareContractCitizens = pinnedE2eDownload(
    "prepareContractCitizens", contractCitizensJar.get().asFile,
    "https://ci.citizensnpcs.co/job/Citizens2/4287/artifact/dist/target/Citizens-2.0.45-b4287.jar",
    "35cbb4c4e987c149f7db4b38ef56452cf3887081d0475f275ac217e79555c3ce",
)
// Citizens 4287 loads these exact JARs in loadAdventure() and Libby's RelocationHelper.
// Resolve them with Gradle retries before Paper starts. Citizens still relocates and loads them.
val e2eCitizensLibby = configurations.create("e2eCitizensLibby") {
    isCanBeConsumed = false
    isTransitive = false
}
val citizensLibbyPaths = listOf(
    "net.kyori:adventure-text-minimessage:4.26.1",
    "net.kyori:adventure-api:4.26.1",
    "net.kyori:adventure-key:4.26.1",
    "net.kyori:examination-api:1.3.0",
    "net.kyori:examination-string:1.3.0",
    "net.kyori:adventure-platform-bukkit:4.4.1",
    "net.kyori:adventure-platform-api:4.4.1",
    "net.kyori:adventure-text-serializer-bungeecord:4.4.1",
    "net.kyori:adventure-text-serializer-legacy:4.26.1",
    "net.kyori:adventure-nbt:4.26.1",
    "net.kyori:adventure-text-serializer-gson:4.26.1",
    "net.kyori:adventure-text-serializer-json:4.26.1",
    "net.kyori:option:1.1.0",
    "org.jspecify:jspecify:1.0.0",
    "net.kyori:adventure-text-serializer-commons:4.26.1",
    "net.kyori:adventure-text-serializer-gson-legacy-impl:4.26.1",
    "net.kyori:adventure-text-serializer-json-legacy-impl:4.26.1",
    "net.kyori:adventure-platform-facet:4.4.1",
    "net.kyori:adventure-platform-viaversion:4.4.1",
    "net.megavex:scoreboard-library-api:2.8.2",
    "net.megavex:scoreboard-library-implementation:2.8.2",
    "org.ow2.asm:asm-commons:9.2",
    "org.ow2.asm:asm:9.2",
    "me.lucko:jar-relocator:1.5",
).associate { coordinate ->
    dependencies.add(e2eCitizensLibby.name, "$coordinate@jar")
    val (group, artifact, version) = coordinate.split(':')
    "$artifact-$version.jar" to "${group.replace('.', '/')}/$artifact/$version"
}
val prepareCitizensLibby = tasks.register<Sync>("prepareCitizensLibby") {
    // Libby checks these three SHA-256 values on download, but trusts files already on disk.
    val checksums = mapOf(
        "asm-commons-9.2.jar" to "vkzlMTiiOLtSLNeBz5Hzulzi9sqT7GLUahYqEnIl4KY=",
        "asm-9.2.jar" to "udT+TXGTjfOIOfDspCqqpkz4sxPWeNoDbwyzyhmbR/U=",
        "jar-relocator-1.5.jar" to "0D6eM99gKpEYFNDydgnto3Df0ygZGdRVqy5ahtj0oIs=",
    )
    into(layout.buildDirectory.dir("plugwright/plugins/Citizens/lib"))
    from(e2eCitizensLibby) {
        eachFile {
            checksums[name]?.let { expected ->
                val hash = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
                check(Base64.getEncoder().encodeToString(hash) == expected) { "Unexpected Libby SHA-256 for $name" }
            }
            path = "${citizensLibbyPaths.getValue(name)}/$name"
        }
    }
}
// Pin the exact Paper build. Plugwright passes the matching 26.3 version to Mineflayer.
val e2ePaperJar = contractE2eFiles.map { it.file("paper-$e2eMinecraftVersion-277.jar") }
val paperSha256 = "7b1ede07ecd07adea3b6fa1f6438a4e05c9ad7884306f9f91529e702be66c425"
val prepareE2ePaper = pinnedE2eDownload(
    "prepareE2ePaper", e2ePaperJar.get().asFile,
    "https://fill-data.papermc.io/v1/objects/$paperSha256/${e2ePaperJar.get().asFile.name}", paperSha256,
)
val e2ePacketEventsJar = contractE2eFiles.map { it.file("packetevents-spigot-2.15.1.jar") }
val prepareE2ePacketEvents = pinnedE2eDownload(
    "prepareE2ePacketEvents", e2ePacketEventsJar.get().asFile,
    "https://github.com/retrooper/packetevents/releases/download/v2.15.1/packetevents-spigot-2.15.1.jar",
    "7574f06ce5bbe2fc6c342c220465eeba4bae95b1aa9765d7ae2c636f370ddd53",
)
val e2eLuckPermsJar = contractE2eFiles.map { it.file("LuckPerms-Bukkit-5.5.95.jar") }
val prepareE2eLuckPerms = pinnedE2eDownload(
    "prepareE2eLuckPerms", e2eLuckPermsJar.get().asFile,
    "https://cdn.modrinth.com/data/Vebnzrzj/versions/kDV5uNjT/LuckPerms-Bukkit-5.5.95.jar",
    "f559bad1effa0eaa00f44191d13512dcce962f271186043ed7ee1c10f39f36cf",
)

// These immutable artifacts were built and tested in their owning repositories.
val extractedArtifactVersions = mapOf(
    "ArcCore" to arcCorePluginVersion,
    "ArcMounts" to "0.1.20",
    "ArcOrigin" to "0.1.126",
    "ArcContracts" to "0.1.42",
    "ArcContractsContractTestFixture" to "0.1.4",
    "ArcContractsContractCrashFixture" to "0.1.4",
)
// CI resolves immutable Maven inputs once per workflow. Every Paper profile
// uses that same set, including when a failed profile is rerun in isolation.
val paperInputs = providers.gradleProperty("paperE2eInputs").orNull?.let(::file)
// Stage each module's own declarations, including with configuration on demand.
val paperConsumers = listOf(project, evaluationDependsOn(":arc-dungeons"))
configure(paperConsumers) {
    repositories.exclusiveContent {
        forRepository { repositories.mavenCentral { name = "TjahziCentral" } }
        filter { includeGroup("pl.tkowalcz.tjahzi") }
    }
}

if (paperInputs != null) {
    // The host and the public Adapt signature stub are standalone JARs with no transitive dependencies.
    repositories.exclusiveContent {
        forRepository {
            repositories.ivy(paperInputs.toURI()) {
                patternLayout { artifact("[artifact]-[revision].[ext]") }
                metadataSources { artifact() }
            }
        }
        filter {
            includeVersion("ru.ruscrafting", "ArcCore", arcCorePluginVersion)
            includeVersion("ru.ruscrafting.thirdparty", "adapt-api", adaptApiVersion)
        }
    }
    configure(paperConsumers + project(":arc-dungeons-api")) {
        // A local Origin build can explicitly supply its unpublished API for the host.
        val localOrigin = this == rootProject && providers.gradleProperty("originApiRepository").isPresent
        repositories.exclusiveContent {
            forRepository { repositories.maven(paperInputs.resolve("maven")) }
            filter {
                if (localOrigin) includeModuleByRegex("ru\\.ruscrafting\\.arc", "(?!arc-origin-api$).+")
                else includeGroup("ru.ruscrafting.arc")
            }
        }
    }
}

fun paperArtifact(group: String, name: String, version: String): Provider<File> {
    val jar = "$name-$version.jar"
    val local = paperInputs?.resolve(jar)
    if (local != null) return providers.provider {
        check(local.isFile) { "Missing Paper input: $local" }
        local
    }
    val dependency = configurations.detachedConfiguration(dependencies.create("$group:$name:$version"))
    dependency.isTransitive = false
    return providers.provider { dependency.singleFile.also { check(it.name == jar) { "Expected $jar, found $it" } } }
}
val extractedArtifacts = extractedArtifactVersions.map { (name, version) -> paperArtifact("ru.ruscrafting", name, version) }
val e2eRedisEconomy = paperArtifact("ru.ruscrafting.thirdparty", "rediseconomy", "4.5.12")
fun extractedJar(name: String) = layout.buildDirectory.file("extracted-plugins/$name-${extractedArtifactVersions.getValue(name)}.jar")
val prepareExtractedPluginArtifacts = tasks.register<Sync>("prepareExtractedPluginArtifacts") {
    from(extractedArtifacts)
    into(layout.buildDirectory.dir("extracted-plugins"))
}

tasks.named<Test>("test") {
    dependsOn(prepareExtractedPluginArtifacts)
    systemProperty(
        "arc.domainPluginJars",
        listOf("ArcMounts", "ArcOrigin", "ArcContracts")
            .joinToString(File.pathSeparator) { extractedJar(it).get().asFile.absolutePath },
    )
}

// Drawers is a separate Gradle root. Both plugins run with an isolated ARC host.
val buildE2eDrawers = tasks.register<GradleBuild>("buildE2eDrawers") {
    dir = file("arc-drawers")
    tasks = listOf("stageStandaloneE2eJar")
}
val e2eAurora = evaluationDependsOn(":arc-aurora")
val standaloneE2eJars = layout.buildDirectory.dir("plugwright-standalone-plugins")
val prepareStandaloneE2ePlugins = tasks.register<Sync>("prepareStandaloneE2ePlugins") {
    dependsOn(buildE2eDrawers)
    into(standaloneE2eJars)
    duplicatesStrategy = DuplicatesStrategy.FAIL
    // Older releases may coexist in build/libs. Only use the two current shadowJar outputs.
    from(e2eAurora.tasks.named<Jar>("shadowJar").flatMap { it.archiveFile }) {
        rename { "ArcAurora.jar" }
    }
    from("arc-drawers/build/standalone-e2e/ArcDrawers.jar")
}

// Build the actual host and companions once. Otherwise each Plugwright process
// implicitly builds shadowJar and resolves the full ARC runtime classpath again.
val e2eDungeonsJar = file("arc-dungeons/build/libs/ArcDungeons-$arcDungeonsPluginVersion.jar")
tasks.register<Sync>("preparePaperE2eInputs") {
    dependsOn(":arc-dungeons:shadowJar")
    from(extractedArtifacts, e2eRedisEconomy, tasks.shadowJar, arcDungeonsE2eFixtureJar)
    from(paperArtifact("ru.ruscrafting.thirdparty", "adapt-api", adaptApiVersion))
    from(e2eDungeonsJar, prepareStandaloneE2ePlugins)
    // ARC and ArcDungeons are released independently. Stage both dependency sets,
    // plus the older compile-only API, without overriding any consumer's version.
    val publishedModules = paperConsumers.flatMap { consumer ->
        val declared = consumer.configurations["integrationTestImplementation"].allDependencies
            .withType(ExternalModuleDependency::class.java)
            .filter { it.group == "ru.ruscrafting.arc" }
            .map { it.name to requireNotNull(it.version) }
        // arc-core-paper exposes metrics transitively on the compile classpath.
        declared + ("arc-core-metrics" to declared.single { it.first == "arc-core-paper" }.second)
    }.toSet() + ("arc-core-paper-api" to arcDungeonsCoreApiVersion)
    // Keep the published variants and transitive dependencies intact.
    for ((module, release) in publishedModules) {
        val coordinate = "ru.ruscrafting.arc:$module:$release"
        // Reuse the binary resolved for compilation. An explicit @jar would
        // make Gradle revalidate that same file with a separate Maven HEAD.
        val binary = configurations.detachedConfiguration(dependencies.create(coordinate)).apply {
            isTransitive = false
        }
        val metadata = configurations.detachedConfiguration(
            dependencies.create("$coordinate@pom"),
            dependencies.create("$coordinate@module")
        )
        from(files(binary, metadata)) {
            into("maven/ru/ruscrafting/arc/$module/$release")
        }
    }
    duplicatesStrategy = DuplicatesStrategy.FAIL
    into(layout.buildDirectory.dir("paper-inputs"))
}

fun sharedPaperJar(name: String): File? = paperInputs?.resolve(name)?.also {
    check(it.isFile) { "Missing Paper input: $it" }
}

// Isolated real-Paper tests run separately from the fast JVM suite.
plugwright {
    minecraftVersion.set(e2eMinecraftVersion)
    useExternalPluginsOnly.set(paperInputs != null)
    if (!standaloneE2e) downloadPlugins {
        url("https://github.com/MilkBowl/Vault/releases/download/1.7.3/Vault.jar")
        url("https://github.com/A5H73Y/Parkour/releases/download/Parkour-7.2.8-RELEASE.136/Parkour-7.2.8-RELEASE.jar")
    }
    runDir.set(layout.buildDirectory.dir("plugwright"))
    testsDir.set(layout.buildDirectory.dir("paper-client/e2e"))
    downloadNode.set(true)
    nodeVersion.set("22.14.0")
    acceptEula.set(true)
    jvmArgs.set(listOf("-Xms512M", "-Xmx2G", "-XX:ActiveProcessorCount=2"))
    writeFiles {
        sharedPaperJar("ARC-$pluginVersion.jar")?.let { file("plugins/${it.name}", it) }
        file("plugins/packetevents-spigot-2.15.1.jar", e2ePacketEventsJar.get().asFile)
        file("plugins/ArcCore-$arcCorePluginVersion.jar", extractedJar("ArcCore").get().asFile)
        file("server.properties", projectDir.resolve("src/test/e2e/fixtures/server.properties"))
        file("permissions.yml", projectDir.resolve(if (containerPreviewE2e) {
            "src/test/e2e/fixtures/container-preview-permissions.yml"
        } else {
            "src/test/e2e/fixtures/permissions.yml"
        }))
        if (standaloneE2e) {
            // With no glyph catalog the full host blocks all non-OP commands before either plugin sees them.
            file("plugins/ARC/modules/runtime.yml", projectDir.resolve("src/test/e2e/fixtures/isolated-runtime.yml"))
            for (name in listOf("ArcAurora.jar", "ArcDrawers.jar")) {
                file("plugins/$name", sharedPaperJar(name) ?: standaloneE2eJars.get().file(name).asFile)
            }
            return@writeFiles
        }
        file("plugins/ARC/modules/entity-cleanup.yml", projectDir.resolve("src/test/e2e/fixtures/entity-cleanup.yml"))
        file("plugins/ARC/modules/parkour.yml", projectDir.resolve("src/test/e2e/fixtures/parkour.yml"))
        file("plugins/Parkour/config.yml", projectDir.resolve("src/test/e2e/fixtures/parkour-config.yml"))
        for (name in listOf("ArcMounts", "ArcOrigin", "ArcContracts")) {
            file("plugins/$name-${extractedArtifactVersions.getValue(name)}.jar", extractedJar(name).get().asFile)
        }
        // Exercise the full plugin stack without the optional Citizens API in the Parkour profile.
        if (!parkourE2e) file("plugins/${contractCitizensJar.get().asFile.name}", contractCitizensJar.get().asFile)
        if (dungeonsE2e) {
            file("plugins/ARC/modules/redis.yml", projectDir.resolve("src/test/e2e/fixtures/entity-cleanup-redis.yml"))
            file("plugins/${e2eDungeonsJar.name}", sharedPaperJar(e2eDungeonsJar.name) ?: e2eDungeonsJar)
            file("plugins/ArcDungeonsE2eFixture.jar",
                sharedPaperJar("ArcDungeonsE2eFixture.jar") ?: arcDungeonsE2eFixtureJar.get().archiveFile.get().asFile)
        } else if (cleanupE2e || parkourE2e || dialogE2e || containerPreviewE2e) {
            file("plugins/ARC/modules/redis.yml", projectDir.resolve("src/test/e2e/fixtures/entity-cleanup-redis.yml"))
        } else {
            file("plugins/ARC/modules/redis.yml", contractE2eFiles.get().file("redis.yml").asFile)
            file("plugins/ARC/modules/contracts.yml", contractE2eFiles.get().file("contracts.yml").asFile)
            file("plugins/RedisEconomy/config.yml", contractE2eFiles.get().file("rediseconomy.yml").asFile)
            file("plugins/RedisEconomy.jar", contractE2eFiles.get().file("RedisEconomy.jar").asFile)
            file("plugins/ARCContractTestFixture.jar", extractedJar("ArcContractsContractTestFixture").get().asFile)
            if (contractCrashE2e) {
                file("plugins/ARCContractCrashFixture.jar", extractedJar("ArcContractsContractCrashFixture").get().asFile)
            } else {
                file("plugins/${e2eLuckPermsJar.get().asFile.name}", e2eLuckPermsJar.get().asFile)
                file("plugins/ARC/modules/mounts.yml", projectDir.resolve("src/test/e2e/fixtures/mounts.yml"))
            }
        }
    }
}

// E2E owns a disposable Redis only for the lifetime of Paper. The service uses
// Testcontainers' mapped port, so the test never binds a shared host port.
val e2eRedis = gradle.sharedServices.registerIfAbsent("plugwrightRedis", E2eRedisService::class) {
    parameters.image.set("redis:7.4-alpine")
}
fun redisFixtureCommand(host: String, port: Int, vararg arguments: String): String {
    Socket(host, port).use { socket ->
        socket.soTimeout = 5_000
        val output = socket.getOutputStream()
        output.write("*${arguments.size}\r\n".toByteArray(Charsets.UTF_8))
        arguments.forEach { argument ->
            val bytes = argument.toByteArray(Charsets.UTF_8)
            output.write("\$${bytes.size}\r\n".toByteArray(Charsets.UTF_8))
            output.write(bytes)
            output.write("\r\n".toByteArray(Charsets.UTF_8))
        }
        output.flush()
        val response = socket.getInputStream().bufferedReader(Charsets.UTF_8).readLine()
            ?: error("Disposable Redis closed the connection without a response")
        check(response.startsWith(":")) { "Unexpected disposable Redis response: $response" }
        return response
    }
}

fun seedContractGlyphCatalog(host: String, port: Int, publishedAtMillis: Long) {
    val catalog = """
        {"schemaVersion":1,"serverId":"spawn","publishedAtMillis":$publishedAtMillis,
         "definitions":[{"id":"e2e:fixture","unicode":"★","permission":null,"technical":false}]}
    """.trimIndent().replace("\n", "")
    redisFixtureCommand(host, port, "HSET", "arc:chat-glyphs:v1:catalog", "spawn", catalog)
}

val prepareContractE2e = tasks.register("prepareContractE2e") {
    usesService(e2eRedis)
    doLast {
        val endpoint = e2eRedis.get().endpoint
        Socket(endpoint.host, endpoint.port).use { }
        // ARC's no-ItemsAdder guard requires a valid fresh spawn snapshot before commands are accepted.
        seedContractGlyphCatalog(endpoint.host, endpoint.port, System.currentTimeMillis())
        e2eRedis.get().startCatalogHeartbeat(Runnable {
            seedContractGlyphCatalog(endpoint.host, endpoint.port, System.currentTimeMillis())
        })

        val generatedDir = contractE2eFiles.get().asFile
        generatedDir.mkdirs()
        generatedDir.resolve("redis.yml").apply {
            writeText(
                """
                enabled: true
                host: ${endpoint.host}
                port: ${endpoint.port}
                username: default
                password: ""
                server-name: e2e
                main-server: true
                """.trimIndent() + "\n",
            )
        }
        generatedDir.resolve("rediseconomy.yml").apply {
            writeText(
                """
                lang: en-US
                debug: false
                migrationEnabled: false
                redis:
                  host: ${endpoint.host}
                  port: ${endpoint.port}
                  user: default
                  password: ""
                  database: 0
                  timeout: 300
                  clientName: RedisEconomyE2E
                  ssl: false
                  poolSize: 2
                  tryAgainCount: 3
                clusterId: e2e
                defaultCurrencyName: vault
                payCooldown: 0
                minPayAmount: 0.01
                currencies:
                  - currencyName: vault
                    currencySingle: ' coin'
                    currencyPlural: ' coins'
                    decimalFormat: '#.##'
                    languageTag: en-US
                    startingBalance: 0.0
                    maxBalance: 1000000.0
                    payTax: 0.0
                    saveTransactions: true
                    transactionsTTL: 604800
                    bankEnabled: true
                    taxOnlyPay: false
                    executorThreads: 1
                """.trimIndent() + "\n",
            )
        }
        generatedDir.resolve("contracts.yml").apply {
            writeText(
                """
                enabled: true
                mode: enforce
                leader-server: e2e
                server-weekly-budget: '100000.00'
                orders:
                  e2e_stone:
                    enabled: true
                    kind: resource
                    group: spawn
                    display-name: E2E stone order
                    item: minecraft:stone
                    funding: server_envelope
                    window-starts-at: '2026-01-01T00:00:00Z'
                    window-ends-at: '2099-01-01T00:00:00Z'
                    payout-per-unit: '100.00'
                    budget: '100000.00'
                    target-quantity: 1000
                    per-player-quantity-cap: 64
                    min-submission-quantity: 1
                    max-submission-quantity: 2
                    dynamic-pricing: true
                """.trimIndent() + "\n",
            )
        }
        generatedDir.resolve("redis-test.json").writeText(
            "{\"host\":\"${endpoint.host}\",\"port\":${endpoint.port}}\n",
        )
        val jar = e2eRedisEconomy.get()
        check(MessageDigest.getInstance("SHA-256").digest(jar.readBytes())
            .joinToString("") { "%02x".format(it) } ==
            "7ccd1c5fbc43ab1a3345f4c9705b71aa39fbbbd457647c1808629bc86884e51f") {
            "Unexpected RedisEconomy 4.5.12 artifact: ${jar.absolutePath}"
        }

        jar.copyTo(generatedDir.resolve("RedisEconomy.jar"), overwrite = true)
    }
}

tasks.named<me.drownek.plugwright.PlugwrightTestTask>("plugwrightTest") {
    dependsOn(prepareExtractedPluginArtifacts)
    dependsOn(prepareE2ePaper, prepareE2ePacketEvents)
    if (!standaloneE2e && !parkourE2e) dependsOn(prepareContractCitizens, prepareCitizensLibby)
    serverJarPath.set(e2ePaperJar.map { jar -> jar.asFile.absolutePath })
    if (containerPreviewE2e) {
        testFiles.set("container-preview")
    } else if (standaloneE2e) {
        if (paperInputs == null) dependsOn(prepareStandaloneE2ePlugins)
        testFiles.set("standalone-plugins")
    } else if (dialogE2e || cleanupE2e) {
        testFiles.set(listOfNotNull(
            "dialog-designs".takeIf { dialogE2e },
            "entity-cleanup".takeIf { cleanupE2e },
        ).joinToString(","))
    } else if (parkourE2e) {
        testFiles.set("parkour-real-paper")
    } else if (dungeonsE2e) {
        if (paperInputs == null) dependsOn(":arc-dungeons:shadowJar", arcDungeonsE2eFixtureJar)
        testFiles.set("dungeons-real-paper")
    } else {
        dependsOn(prepareContractE2e)
        usesService(e2eRedis)
        if (contractCrashE2e) {
            testFiles.set("contracts-crash")
            doFirst {
                check(System.getenv("ARC_CONTRACT_CRASH_FIXTURE") == "1") {
                    "The crash profile requires ARC_CONTRACT_CRASH_FIXTURE=1 in its isolated CI process"
                }
            }
        } else {
            dependsOn(prepareE2eLuckPerms)
            testFiles.set(standardE2eTestFiles)
        }
    }
}

// Staff previews are produced by the plugin that owns their implementation.
tasks.register("exportStaffRedesignPreview") { dependsOn(":arc-dungeons:exportStaffRedesignPreview") }
tasks.register("exportStaffSpellPreview") { dependsOn(":arc-dungeons:exportStaffSpellPreview") }
