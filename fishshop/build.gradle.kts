plugins { java }
group = "it.abnt.moyu"
version = "0.3.0"
repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}
dependencies {
    compileOnly("io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT")
    compileOnly("org.xerial:sqlite-jdbc:3.54.1.0")
    compileOnly(files("../build-server/plugins/FancyDialogs-1.4.0.jar"))
    compileOnly("com.google.code.gson:gson:2.11.0")
    testImplementation("io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT")
    testImplementation("org.xerial:sqlite-jdbc:3.54.1.0")
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}
// FancyDialogs 1.4.0's API is compiled for Java 25; keep our bytecode compatible with Java 21.
java { toolchain.languageVersion.set(JavaLanguageVersion.of(25)) }
tasks.withType<JavaCompile>().configureEach { options.encoding = "UTF-8"; options.release.set(21) }
tasks.test { useJUnitPlatform() }
tasks.processResources { filesMatching("plugin.yml") { expand("version" to project.version) } }
val smoke = sourceSets.create("smoke") {
    compileClasspath += sourceSets.main.get().output + sourceSets.main.get().compileClasspath
    runtimeClasspath += sourceSets.main.get().output + sourceSets.main.get().runtimeClasspath
}
tasks.register<Jar>("smokeJar") {
    dependsOn(tasks.named("smokeClasses"))
    archiveBaseName.set("MoyuFishShopSmoke")
    from(smoke.output)
}
