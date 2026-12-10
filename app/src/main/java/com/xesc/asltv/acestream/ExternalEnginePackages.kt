package com.xesc.asltv.acestream

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

data class InstalledExternalEngine(
    val packageName: String,
    val label: String
)

/**
 * Aplicacions externes conegudes que poden fer de motor AceStream.
 *
 * La comprovació és només de paquets instal·lats; no arrenca res ni toca
 * el motor. Els paquets han de constar a <queries> del manifest perquè
 * Android 11+ els faci visibles.
 */
object ExternalEnginePackages {

    private val packageNames = listOf(
        "org.acestream.node.web",
        "org.acestream.node",
        "org.free.aceserve"
    )

    fun detect(context: Context): List<InstalledExternalEngine> {
        val packageManager = context.packageManager
        return packageNames.mapNotNull { packageName ->
            val info = applicationInfo(packageManager, packageName) ?: return@mapNotNull null
            InstalledExternalEngine(
                packageName = packageName,
                label = packageManager.getApplicationLabel(info).toString()
                    .ifBlank { packageName }
            )
        }
    }

    fun isInstalled(context: Context, packageName: String): Boolean =
        applicationInfo(context.packageManager, packageName) != null

    private fun applicationInfo(
        packageManager: PackageManager,
        packageName: String
    ): android.content.pm.ApplicationInfo? = try {
        if (Build.VERSION.SDK_INT >= 33) {
            packageManager.getApplicationInfo(
                packageName,
                PackageManager.ApplicationInfoFlags.of(0)
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.getApplicationInfo(packageName, 0)
        }
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }
}
