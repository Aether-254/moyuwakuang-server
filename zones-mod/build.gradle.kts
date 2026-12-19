import java.util.zip.ZipFile

plugins {
    id("fabric-loom") version "1.17.21"
}

version = providers.gradleProperty("mod_version").get()
group = "it.abnt.moyu"

val installedAxiom = file(providers.gradleProperty("axiom_jar").getOrElse("../local/minecraft-client/versions/1.21.11/mods/Axiom-6.1.5-for-MC1.21.11.jar"))
val extractedAxiomDependencies = listOf("axiomclientapi.jar", "lattice-1.3.0.jar", "mixinconstraints-1.0.9.jar")
    .map { layout.buildDirectory.file("integration/$it").get().asFile }
if (installedAxiom.exists()) {
    ZipFile(installedAxiom).use { jar ->
        extractedAxiomDependencies.forEach { target ->
            val bytes = jar.getInputStream(jar.getEntry("META-INF/jars/${target.name}")).use { it.readBytes() }
            if (!target.exists() || !target.readBytes().contentEquals(bytes)) {
                target.parentFile.mkdirs()
                target.writeBytes(bytes)
            }
        }
    }
}

repositories {
    mavenCentral()
}

dependencies {
    minecraft("com.mojang:minecraft:${providers.gradleProperty("minecraft_version").get()}")
    mappings(loom.officialMojangMappings())
    modImplementation("net.fabricmc:fabric-loader:${providers.gradleProperty("loader_version").get()}")
    modImplementation("net.fabricmc.fabric-api:fabric-api:${providers.gradleProperty("fabric_api_version").get()}")
    // Use the exact installed integration target. It is never bundled into our mod.
    modImplementation(files(installedAxiom))
    modImplementation(files(extractedAxiomDependencies))
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test { useJUnitPlatform() }

val smokeTest = sourceSets.create("smokeTest") {
    compileClasspath += sourceSets.main.get().output + sourceSets.main.get().compileClasspath
    runtimeClasspath += sourceSets.main.get().output + sourceSets.main.get().runtimeClasspath
}
loom {
    mods {
        register("moyu_zones") { sourceSet(sourceSets.main.get()) }
        register("moyu_zones_smoke") { sourceSet(smokeTest) }
    }
    runs {
        register("zoneSmoke") {
            client()
            source(smokeTest)
            name("Moyu Zone isolated verification")
            runDir("run-axiom-check")
            programArgs("--username", "MoyuZoneQA", "--width", "1280", "--height", "850")
            val smokeServer = providers.gradleProperty("zone_smoke_server").orNull
            if (smokeServer == null) programArgs("--quickPlaySingleplayer", "ZoneSmoke")
            else {
                programArgs("--quickPlayMultiplayer", smokeServer)
                vmArg("-Dmoyu.zones.smoke.remote=true")
            }
            vmArg("-Dmoyu.zones.smoke=true")
            if (providers.gradleProperty("zone_air_smoke").isPresent) vmArg("-Dmoyu.zones.smoke.air=true")
            if (providers.gradleProperty("zone_selection_smoke").isPresent) vmArg("-Dmoyu.zones.smoke.selection=true")
            if (providers.gradleProperty("zone_replacement_smoke").isPresent) vmArg("-Dmoyu.zones.smoke.replacement=true")
            if (providers.gradleProperty("zone_shop_smoke").isPresent) vmArg("-Dmoyu.zones.smoke.shop=true")
            vmArg("-Xmx1G")
            vmArg("-XX:ActiveProcessorCount=2")
        }
    }
}
tasks.named("runZoneSmoke") { dependsOn(tasks.named("smokeTestClasses")) }

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(21)
}

tasks.processResources {
    inputs.property("version", project.version)
    filesMatching("fabric.mod.json") { expand("version" to project.version) }
}
