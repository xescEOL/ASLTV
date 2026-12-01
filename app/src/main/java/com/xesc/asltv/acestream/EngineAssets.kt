package com.xesc.asltv.acestream

import android.content.Context
import android.os.Build
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * Binaris d'Outpace inclosos a l'APK.
 *
 * Build propi sobre el commit 6d0b8b98 (main, 30/11/2026) amb les
 * correccions #626, #629, #634 i #635 d'Outpace: memòria de caiguda del
 * catàleg, redescoberta amb un sol upstream, sonda abans de substituir
 * peers i estalvi d'allocacions. A més, el pedaç local
 * `OUTPACE_CATALOG_PROXY` i `OUTPACE_CONTROL_ROUTES` envien només el
 * control seleccionat (catàleg, APIs, registre i descriptors) pel túnel
 * WARP selectiu; la resta de trànsit queda directe. Les sumes
 * SHA-256 es comproven després d'extreure'ls dels assets.
 */
object EngineAssets {

    const val OUTPACE_VERSION = "1.4.0+fix634.3"

    data class EngineAbi(
        val name: String,
        val assetName: String,
        val is64Bit: Boolean,
        val sha256: String
    )

    val ARM64 = EngineAbi(
        name = "arm64-v8a",
        assetName = "outpace-arm64-v8a",
        is64Bit = true,
        sha256 = "bf6ec8d002a769f9374f0c1886ce41fa7b6ec8d8819535757a6ab83ffd4218ad"
    )

    val ARMV7 = EngineAbi(
        name = "armeabi-v7a",
        assetName = "outpace-armeabi-v7a",
        is64Bit = false,
        sha256 = "c06c4dbd6cba6e8e5a2ece37894323bd61a6e8f61ce12e4f5274654173632a75"
    )

    val X86_64 = EngineAbi(
        name = "x86_64",
        assetName = "outpace-x86_64",
        is64Bit = true,
        sha256 = "93317ab0d8155f976e149a213a5bba689afdfbd583c87f1466f89fa7e8b9ab01"
    )

    /**
     * Tria el binari segons l'ABI principal del procés. És important no triar
     * un binari de 64 bits en un Android de 32 bits encara que el maquinari
     * sigui de 64 bits.
     */
    fun selectAbi(): EngineAbi? {
        val first = Build.SUPPORTED_ABIS.firstOrNull() ?: return null
        return when {
            first == "arm64-v8a" -> ARM64
            first == "armeabi-v7a" || first == "armeabi" -> ARMV7
            first == "x86_64" -> X86_64
            first == "x86" -> null
            Build.SUPPORTED_ABIS.contains("arm64-v8a") -> ARM64
            Build.SUPPORTED_ABIS.contains("armeabi-v7a") -> ARMV7
            Build.SUPPORTED_ABIS.contains("x86_64") -> X86_64
            else -> null
        }
    }

    /**
     * Extreu el binari a l'emmagatzematge privat si cal i en verifica la suma.
     */
    @Synchronized
    fun ensureBinary(context: Context, abi: EngineAbi = selectAbi()
        ?: throw IllegalStateException("Aquesta CPU no té cap motor AceStream compatible")): File {
        // Mateix tipus de directori que fa servir l'app d'Outpace a Android.
        val dir = File(context.filesDir, "acestream/engine/${abi.name}")
        if (!dir.exists() && !dir.mkdirs()) {
            throw IllegalStateException("No s'ha pogut crear el directori del motor")
        }

        val binary = File(dir, "outpace")
        if (binary.isFile && sha256(binary) == abi.sha256) {
            binary.setExecutable(true, false)
            return binary
        }

        val temp = File(dir, "outpace.tmp")
        if (temp.exists()) temp.delete()

        try {
            context.assets.open("engine/${abi.assetName}").use { input ->
                FileOutputStream(temp).use { output ->
                    input.copyTo(output, bufferSize = 1024 * 1024)
                }
            }
            val actual = sha256(temp)
            if (actual != abi.sha256) {
                throw IllegalStateException(
                    "El motor ${abi.name} està corrupte (SHA-256 $actual)"
                )
            }
            if (binary.exists()) binary.delete()
            if (!temp.renameTo(binary)) {
                temp.copyTo(binary, overwrite = true)
                temp.delete()
            }
            binary.setReadable(true, false)
            binary.setExecutable(true, false)
            return binary
        } catch (e: Exception) {
            temp.delete()
            throw e
        }
    }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") {
            "%02x".format(it.toInt() and 0xff)
        }
    }
}
