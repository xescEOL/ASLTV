package com.xesc.asltv.warp

import android.content.Context
import android.os.Build
import com.xesc.asltv.acestream.EngineAssets
import java.io.File
import java.io.FileOutputStream

/**
 * Binari de wireproxy inclòs a l'APK.
 *
 * És un build de `windtf/wireproxy` (ISC) per a Android. S'extreu al
 * directori privat de l'app i es verifica amb SHA-256 abans d'executar-lo.
 */
object WarpAssets {

    const val WIREPROXY_VERSION = "1.1.3"

    data class WarpAbi(
        val name: String,
        val assetName: String,
        val is64Bit: Boolean,
        val sha256: String
    )

    // Les sumes s'actualitzen en compilar els binaris.
    val ARM64 = WarpAbi(
        name = "arm64-v8a",
        assetName = "wireproxy-arm64-v8a",
        is64Bit = true,
        sha256 = "49bbe3bcb7d1d07122bf9efebcec0e2591a12f9dbbdbce044e548c67f242ffff"
    )

    val ARMV7 = WarpAbi(
        name = "armeabi-v7a",
        assetName = "wireproxy-armeabi-v7a",
        is64Bit = false,
        sha256 = "a6b92e6f63f5851f5587102f3e241e2c787e80525ae66aa5a0c7a21192b67e33"
    )

    val X86_64 = WarpAbi(
        name = "x86_64",
        assetName = "wireproxy-x86_64",
        is64Bit = true,
        sha256 = "4484efecc5a5c8bab879b68baf0dc6cdcfc7fbb1871cdac95fdaf6250cd49556"
    )

    fun selectAbi(): WarpAbi? {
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

    @Synchronized
    fun ensureBinary(context: Context, abi: WarpAbi = selectAbi()
        ?: throw IllegalStateException("Aquesta CPU no té cap wireproxy compatible")): File {
        val dir = File(context.filesDir, "warp/bin/${abi.name}")
        if (!dir.exists() && !dir.mkdirs()) {
            throw IllegalStateException("No s'ha pogut crear el directori de wireproxy")
        }
        val binary = File(dir, "wireproxy")
        if (binary.isFile && EngineAssets.sha256(binary) == abi.sha256) {
            binary.setExecutable(true, false)
            return binary
        }
        val temp = File(dir, "wireproxy.tmp")
        if (temp.exists()) temp.delete()
        try {
            context.assets.open("warp/${abi.assetName}").use { input ->
                FileOutputStream(temp).use { output ->
                    input.copyTo(output, bufferSize = 1024 * 1024)
                }
            }
            val actual = EngineAssets.sha256(temp)
            if (actual != abi.sha256) {
                throw IllegalStateException(
                    "El wireproxy ${abi.name} està corrupte (SHA-256 $actual)"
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
}
