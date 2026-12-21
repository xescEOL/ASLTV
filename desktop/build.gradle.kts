import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.2.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.21"
    id("org.jetbrains.compose") version "1.9.3"
}

group = "com.xesc.asltv"
version = "1.0.3"

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.code.gson:gson:2.10.1")
    implementation("org.xerial:sqlite-jdbc:3.55.0.0")
    implementation("com.github.teamnewpipe:NewPipeExtractor:v0.27.1")
    implementation("org.bouncycastle:bcprov-jdk18on:1.78.1")

    // Reproductor incrustat (libvlc). Plan B del libmpv previst inicialment.
    implementation("uk.co.caprica:vlcj:4.12.1")
    // Trucades a la API de Windows (Job Objects perquè els processos fills morin amb l'app).
    implementation("net.java.dev.jna:jna:5.19.1")
    implementation("net.java.dev.jna:jna-platform:5.19.1")

    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
}

// Copia els binaris de runtime/ (descarregats amb scripts/fetch-binaries.ps1) com a
// recursos de l'aplicació empaquetada: l'instal·lador MSI/EXE ja els inclou.
val prepareRuntimeResources by tasks.registering(Copy::class) {
    val runtimeDir = layout.projectDirectory.dir("runtime")
    from(runtimeDir.dir("bin")) { into("common/bin") }
    from(runtimeDir.dir("vlc")) { into("common/vlc") }
    into(layout.buildDirectory.dir("app-resources"))
}

tasks.matching { it.name.startsWith("prepareAppResources") }.configureEach {
    dependsOn(prepareRuntimeResources)
}

compose.desktop {
    application {
        mainClass = "com.xesc.asltv.desktop.MainKt"
        jvmArgs += listOf("-Dfile.encoding=UTF-8")

        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe)
            packageName = "ASLTV"
            packageVersion = "1.0.3"
            description = "ASLTV per a Windows: llistes IPTV, AceStream (Outpace), WARP selectiu i ràdios de YouTube"
            vendor = "xescEOL"
            appResourcesRootDir.set(layout.buildDirectory.dir("app-resources"))
            modules("java.sql", "java.naming", "jdk.unsupported", "jdk.httpserver")
            windows {
                iconFile.set(project.file("src/main/resources/icon.ico"))
                menuGroup = "ASLTV"
                shortcut = true
                dirChooser = true
                perUserInstall = true
                upgradeUuid = "7c9f1a5e-3b1d-4e0f-9a62-1d2c4e5f6a7b"
            }
        }
    }
}
