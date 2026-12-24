import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    // The same Compose generation as the Android app, so everything looks and moves the same.
    id("org.jetbrains.kotlin.jvm") version "2.2.20"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.20"
    id("org.jetbrains.compose") version "1.9.3"
}

// CI passes its run number, so a newer installer always replaces an older one.
val build = (findProperty("buildNumber") as String?) ?: "1"
version = "1.0.$build"

val linux = System.getProperty("os.name").startsWith("Linux")
val ffmpeg = "8.1.2-1.5.14"
val javacpp = "1.5.14"
val lwjgl = "3.4.3"
val natives = if (linux) "linux-x86_64" else "windows-x86_64"
val lwjglNatives = if (linux) "natives-linux" else "natives-windows"

/**
 * The colours and the stabilising come straight from the Android app, so the two can't drift apart: whole files where
 * they have nothing to do with phones, and the shader out of GradeEffect.kt.
 */
val shared = layout.buildDirectory.dir("shared")
val shareWithAndroid by tasks.registering {
    val from = file("../app/src/main/java/com/skygrade/app")
    val whole = listOf("grade/Adjustments.kt", "grade/StabShader.kt", "grade/CubeLut.kt", "gyro/Stabiliser.kt")
    val effect = File(from, "grade/GradeEffect.kt")
    val out = shared
    inputs.files(whole.map { File(from, it) } + effect)
    outputs.dir(out)
    doLast {
        val to = File(out.get().asFile, "com/skygrade/app")
        to.deleteRecursively()
        for (name in whole) File(from, name).copyTo(File(to, name))
        val text = effect.readText()
        fun part(name: String): String {
            val start = "const val $name = \"\"\""
            check(text.split(start).size == 2) { "GradeEffect.kt has changed: can't find $name" }
            return text.substringAfter(start).substringBefore("\"\"\"")
        }
        File(to, "grade/GradeShader.kt").writeText(
            "package com.skygrade.app.grade\n\n/** Copied out of the Android app's GradeEffect.kt by build.gradle.kts. */\ninternal object GradeShader {\n" +
                listOf("VERTEX", "HEAD", "MAIN").joinToString("") { "    const val $it = \"\"\"${part(it)}\"\"\"\n" } + "}\n")
    }
}

/** The Android app's own sums for what every colour should become, to check this version against. */
val shareTests by tasks.registering(Copy::class) {
    from("../app/src/androidTest/java/com/skygrade/app/TestLuts.kt")
    into(layout.buildDirectory.dir("sharedTests"))
}

kotlin {
    jvmToolchain(21)
    sourceSets["main"].kotlin.srcDir(shareWithAndroid)
    sourceSets["test"].kotlin.srcDir(shareTests)
}

// The licences are the Android app's too, plus src/main/resources/licences/licences-pc.txt.
tasks.processResources { from("../app/src/main/assets") { into("licences") } }

compose.resources { packageOfResClass = "com.skygrade.app.res" }

/** Lies next to the app as normal files, so nothing has to be unpacked the first time it runs. */
val ffmpegNatives: Configuration by configurations.creating { isTransitive = false }
val nativesFolder = layout.buildDirectory.dir("natives/" + if (linux) "linux-x64" else "windows-x64")
val collectNatives by tasks.registering(Copy::class) {
    // The stabiliser and ANGLE, from native/build.sh.
    val built = file("native/built/" + if (linux) "linux-x64" else "windows-x64")
    from(built)
    from({ ffmpegNatives.map(::zipTree) }) {
        include("**/*.dll", "**/*.so", "**/*.so.*")
        exclude("**/*avfilter*", "**/*avdevice*")
        eachFile { path = name }
        includeEmptyDirs = false
    }
    into(nativesFolder)
    // Without these the app would open, but not play anything.
    if (!linux) doFirst { for (name in listOf("skygrade_desktop.dll", "av_libglesv2.dll")) check(File(built, name).length() > 0) { "$name is missing. Run native/build.sh first." } }
}
val forNatives = listOf(
    "-Dorg.bytedeco.javacpp.pathsFirst=true", "-Dorg.bytedeco.javacpp.cacheLibraries=false",
    // FFmpeg looks after its own memory.
    "-Dorg.bytedeco.javacpp.maxPhysicalBytes=0", "-Dorg.bytedeco.javacpp.maxBytes=0",
)

dependencies {
    implementation(compose.desktop.currentOs)
    implementation("org.jetbrains.compose.material3:material3:1.9.0")
    implementation(compose.components.resources)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    implementation("org.json:json:20250517")
    implementation("net.java.dev.jna:jna:5.18.1")
    implementation("net.java.dev.jna:jna-platform:5.18.1")

    implementation("org.bytedeco:javacpp:$javacpp")
    implementation("org.bytedeco:ffmpeg:$ffmpeg")
    ffmpegNatives("org.bytedeco:javacpp:$javacpp:$natives")
    ffmpegNatives("org.bytedeco:ffmpeg:$ffmpeg:$natives-gpl")

    implementation("org.lwjgl:lwjgl:$lwjgl")
    implementation("org.lwjgl:lwjgl-opengles:$lwjgl")
    runtimeOnly("org.lwjgl:lwjgl:$lwjgl:$lwjglNatives")
    runtimeOnly("org.lwjgl:lwjgl-opengles:$lwjgl:$lwjglNatives")

    testImplementation(kotlin("test-junit"))
    testImplementation(compose.desktop.uiTestJUnit4)
}

// Run native/build.sh first, for the stabiliser and ANGLE.
tasks.test {
    dependsOn(collectNatives)
    val folder = nativesFolder.get().asFile
    jvmArgs(forNatives + "-Djava.library.path=$folder" + "-Dskygrade.natives=$folder")
    (findProperty("software") as String?)?.let { systemProperty("skygrade.software", it) }
    if (linux) {
        environment("LD_LIBRARY_PATH", folder.path)
        environment("VK_ICD_FILENAMES", "$folder/vk_swiftshader_icd.json")
    }
    maxHeapSize = "1g"
    testLogging { showStandardStreams = true; events("passed", "failed", "skipped"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
    outputs.upToDateWhen { false }
}

/** Uses the real app like a person would, and takes pictures: -Ptour=script.txt -Pshots=folder */
tasks.register<JavaExec>("tour") {
    dependsOn(collectNatives, tasks.testClasses)
    val folder = nativesFolder.get().asFile
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "TourKt"
    jvmArgs(forNatives + "-Djava.library.path=$folder" + "-Dskygrade.natives=$folder" +
        "-Dskygrade.data=${layout.buildDirectory.get().asFile}/tour/data" + "-Dskygrade.exports=${layout.buildDirectory.get().asFile}/tour/exports")
    args(findProperty("tour") ?: "", findProperty("shots") ?: "build/tour/shots")
}

compose.desktop.application {
    mainClass = "com.skygrade.app.MainKt"
    // With "/", because the packager reads a "\\r" as a new line.
    jvmArgs += forNatives + "-Djava.library.path=\$APPDIR/resources" + "-Xmx1g"
    nativeDistributions {
        appResourcesRootDir = layout.buildDirectory.dir("natives")
        // The smallest Java that runs everything in here.
        modules("java.desktop", "java.logging", "jdk.unsupported", "jdk.accessibility")
        windows { iconFile = file("installer/SkyGrade.ico") }
        targetFormats(TargetFormat.Exe)
        packageName = "SkyGrade"
        packageVersion = version.toString()
        vendor = "SkyGrade"
        description = "SkyGrade"
        copyright = "GPL-3.0-or-later"
    }
}

// jpackage copies whatever is in the folder at that moment.
tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(collectNatives) }
