plugins { `java-library`; `maven-publish` }
group = "ru.ruscrafting.arc"
version = "0.1.6"
repositories { mavenCentral() }
dependencies {
    testImplementation(platform("org.junit:junit-bom:6.0.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}
tasks.test { useJUnitPlatform() }

java { toolchain { languageVersion.set(JavaLanguageVersion.of(25)) }; withSourcesJar() }
publishing {
    repositories { maven { name = "ApiStaging"; url = rootProject.layout.buildDirectory.dir("api-release-repository").get().asFile.toURI() } }
    publications { create<MavenPublication>("mavenJava") { from(components["java"]); artifactId = "arc-onboarding-api" } }
}
