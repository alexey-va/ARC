plugins {
    kotlin("jvm")
    id("com.gradleup.shadow")
}

group = "ru.ruscrafting.arc"
version = "0.4.0"
base.archivesName.set("ArcGarden")
java { toolchain.languageVersion.set(JavaLanguageVersion.of(25)) }
kotlin { jvmToolchain(25) }

repositories {
    mavenCentral()
    maven("https://repo.rus-crafting.ru/grocermc/") { content { includeGroup("ru.ruscrafting.arc") } }
    exclusiveContent {
        forRepository { maven("https://maven.enginehub.org/repo/") }
        filter {
            includeGroupByRegex("com[.]sk89q([.].*)?")
            includeGroupByRegex("org[.]enginehub([.].*)?")
        }
    }
    maven("https://jitpack.io") { content { includeGroup("com.github.MilkBowl"); includeGroup("com.github.LoneDev6"); includeGroup("com.github.angeschossen") } }
    maven("https://repo.codemc.io/repository/maven-public/") { content { includeGroup("com.github.retrooper") } }
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://repo.william278.net/releases/") { content { includeGroup("net.william278.husksync") } }
}

dependencies {
    implementation(kotlin("stdlib"))
    implementation("ru.ruscrafting.arc:arc-core:2.7.100")
    implementation("ru.ruscrafting.arc:arc-core-logging:2.7.100")
    implementation("ru.ruscrafting.arc:arc-core-paper:2.7.100")
    implementation("ru.ruscrafting.arc:arc-core-menu:2.7.100")
    implementation("ru.ruscrafting.arc:arc-core-paper-menu:2.7.100")
    // Import Zstandard-compressed legacy regions. No third-party crop engine is loaded or bundled.
    implementation("io.airlift:aircompressor:0.27")
    compileOnly("net.kyori:adventure-nbt:4.26.1")
    testImplementation("net.kyori:adventure-nbt:4.26.1")
    compileOnly(libs.com.github.angeschossen.landsapi)
    compileOnly(libs.com.sk89q.worldguard.worldguard.bukkit)
    compileOnly(libs.com.sk89q.worldedit.worldedit.bukkit)
    compileOnly(libs.com.github.lonedev6.api.itemsadder) { isTransitive = false }
    compileOnly(libs.net.luckperms.api)
    compileOnly(libs.com.github.milkbowl.vaultapi) { isTransitive = false }
    compileOnly("ru.ruscrafting.arc:arc-core-paper-api:2.7.100")
    compileOnly("io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT")
    compileOnly("net.william278.husksync:husksync-bukkit:3.8.7+1.21.8") { isTransitive = false }
    compileOnly(libs.com.github.retrooper.packetevents.spigot) { exclude(group = "io.netty") }

    testImplementation(libs.com.github.lonedev6.api.itemsadder) { isTransitive = false }
    testImplementation(libs.net.luckperms.api)
    testImplementation(libs.com.github.milkbowl.vaultapi) { isTransitive = false }
    testImplementation(libs.test.packetevents.spigot) { exclude(group = "io.netty") }
    testImplementation("ru.ruscrafting.arc:arc-core-paper-api:2.7.100")
    testImplementation("ru.ruscrafting.arc:arc-core-paper-testing:2.7.100")
    testImplementation("net.william278.husksync:husksync-bukkit:3.8.7+1.21.8") { isTransitive = false }
    // HuskSync's broker type is part of the mocked plugin API. Match arc-core-redis.
    testRuntimeOnly("redis.clients:jedis:5.2.0") { isTransitive = false }
    testImplementation("io.kotest:kotest-runner-junit5:6.0.7")
    testImplementation("io.kotest:kotest-assertions-core:6.0.7")
    testImplementation("io.mockk:mockk:1.14.7")
    testImplementation(platform("org.junit:junit-bom:6.0.3"))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
    maxHeapSize = "1g"
    jvmArgs("-XX:+EnableDynamicAgentLoading")
}
tasks.processResources {
    inputs.property("version", project.version)
    filesMatching("plugin.yml") { expand("version" to project.version) }
}
tasks.jar { archiveClassifier.set("plain") }
tasks.shadowJar {
    archiveClassifier.set("")
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    mergeServiceFiles()
    relocate("io.airlift.compress", "ru.arc.garden.internal.compress")
    exclude("ru/arc/paper/api/**", "ru/arc/paper/runtime/PaperNativeCleanupServiceProvider*.class")
    exclude("ru/arc/paper/packet/PaperVisualPacketRuntime*.class")
    exclude("ru/arc/paper/display/PaperDisplayPassengerServiceProvider*.class")
    exclude("ru/arc/paper/scene/PaperSceneObservationServiceProvider*.class")
    exclude("ru/arc/paper/scene/PaperSceneEntityInfoServiceProvider*.class")
    exclude("ru/arc/paper/redis/PaperRedisServiceProvider*", "ru/arc/paper/sql/PaperSqlServiceProvider*", "ru/arc/paper/metrics/PaperArcMetricsProvider*")
    exclude("ru/arc/paper/redis/SharedPaperRedisService*", "ru/arc/paper/sql/SharedPaperSqlService*")
}
tasks.build { dependsOn(tasks.shadowJar) }
