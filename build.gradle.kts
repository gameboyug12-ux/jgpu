plugins { `java-library` }
group = "org.jgpu"
version = "0.1.0"
repositories { mavenCentral() }
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
    withSourcesJar()
}
tasks.withType<JavaCompile>().configureEach { options.release.set(17) }
tasks.withType<Jar>().configureEach { from(rootProject.file("LICENSE")) { into("META-INF") } }
sourceSets { main { java.setSrcDirs(listOf(".")); java.include("org/**/*.java") }; test { java.setSrcDirs(listOf("tests")) } }
val lwjglVersion = "3.3.6"
val os = System.getProperty("os.name").lowercase()
val arch = System.getProperty("os.arch").lowercase()
val nativeClassifier = when {
    os.contains("win") && arch in listOf("aarch64", "arm64") -> "natives-windows-arm64"
    os.contains("win") && arch in listOf("x86", "i386") -> "natives-windows-x86"
    os.contains("win") -> "natives-windows"
    os.contains("linux") && arch in listOf("aarch64", "arm64") -> "natives-linux-arm64"
    os.contains("linux") && arch in listOf("amd64", "x86_64") -> "natives-linux"
    else -> error("Unsupported JGPU platform: $os / $arch")
}
dependencies {
    api("org.lwjgl:lwjgl:$lwjglVersion")
    api("org.lwjgl:lwjgl-vulkan:$lwjglVersion")
    runtimeOnly("org.lwjgl:lwjgl:$lwjglVersion:$nativeClassifier")
    implementation("com.google.code.gson:gson:2.11.0")
}
tasks.register<JavaExec>("unitCheck") {
    dependsOn(tasks.testClasses); classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("org.jgpu.tests.UnitChecks")
}
tasks.test { enabled = false } // unitCheck is the dependency-free test runner.
tasks.named("check") { dependsOn("unitCheck") }
tasks.register<JavaExec>("vulkanSmoke") {
    dependsOn(tasks.testClasses); classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("org.jgpu.tests.VulkanSmoke")
}
