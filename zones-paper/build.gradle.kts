plugins { java }
group = "it.abnt.moyu"
version = "0.3.2"
repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}
dependencies {
    compileOnly("io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT")
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}
sourceSets.main {
    java.srcDir("../zones-mod/src/main/java")
    java.include("it/abnt/moyu/zonespaper/**", "it/abnt/moyu/zones/ZoneData.java", "it/abnt/moyu/zones/ZoneType.java", "it/abnt/moyu/zones/ZoneJobs.java")
}
java { toolchain.languageVersion.set(JavaLanguageVersion.of(21)) }
tasks.withType<JavaCompile>().configureEach { options.encoding = "UTF-8"; options.release.set(21) }
tasks.test { useJUnitPlatform() }
tasks.processResources {
    inputs.property("version", project.version)
    filesMatching("plugin.yml") { expand("version" to project.version) }
}
