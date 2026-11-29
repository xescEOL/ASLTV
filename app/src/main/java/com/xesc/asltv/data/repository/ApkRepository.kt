package com.xesc.asltv.data.repository

import android.content.Context
import com.xesc.asltv.data.model.Apk
import com.xesc.asltv.utils.ArmDetector
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Repositori encarregat de la gestió de fitxers APK.
 * Inclou la descàrrega amb progrés, la detecció de compatibilitat ARM i la neteja de fitxers.
 */
@Singleton
class ApkRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient
) {
    /** Directori on s'emmagatzemen els APKs descarregats. */
    private val downloadDir: File
        get() = File(context.getExternalFilesDir(null), "Downloads").also { it.mkdirs() }

    /**
     * Filtra la llista d'APKs per mostrar només la versió compatible amb el dispositiu.
     * Prioritza la versió específica de l'arquitectura ARM de l'usuari.
     */
    fun filterCompatibleApks(apks: List<Apk>): List<Apk> {
        val deviceArm = ArmDetector.getArmVersion()

        return apks
            .groupBy { it.name }
            .map { (_, versions) ->
                when {
                    versions.size == 1 -> versions.first()
                    else -> {
                        // Preferència: 1) versió exacta per al ARM, 2) versió universal (null), 3) primera disponible
                        versions.firstOrNull { it.armv == deviceArm }
                            ?: versions.firstOrNull { it.armv == null }
                            ?: versions.first()
                    }
                }
            }
            .sortedBy { it.name }
    }

    /**
     * Descarrega un fitxer APK amb notificació del progrés.
     * 
     * @param apk Objecte APK a descarregar.
     * @param onProgress Callback que rep el progrés (0.0 a 1.0).
     * @param onComplete Callback que rep el fitxer descarregat.
     * @param onError Callback que rep el missatge d'error.
     */
    suspend fun downloadApk(
        apk: Apk,
        onProgress: (Float) -> Unit,
        onComplete: (File) -> Unit,
        onError: (String) -> Unit
    ) = withContext(Dispatchers.IO) {
        try {
            val fileName = buildFileName(apk)
            val destFile = File(downloadDir, fileName)

            // Si el fitxer ja existeix completament, no el tornem a descarregar.
            if (destFile.exists() && destFile.length() > 0) {
                withContext(Dispatchers.Main) { onComplete(destFile) }
                return@withContext
            }

            val request = Request.Builder().url(apk.url).build()
            val response = okHttpClient.newCall(request).execute()

            if (!response.isSuccessful) {
                withContext(Dispatchers.Main) {
                    onError("Error HTTP ${response.code}: ${response.message}")
                }
                return@withContext
            }

            val body = response.body ?: run {
                withContext(Dispatchers.Main) { onError("Resposta buida del servidor") }
                return@withContext
            }

            val totalBytes = body.contentLength()
            val tempFile = File(downloadDir, "$fileName.tmp")

            body.byteStream().use { input ->
                tempFile.outputStream().use { output ->
                    val buffer = ByteArray(8192)
                    var bytesRead = 0L
                    var read: Int

                    while (input.read(buffer).also { read = it } != -1) {
                        output.write(buffer, 0, read)
                        bytesRead += read
                        if (totalBytes > 0) {
                            val progress = bytesRead.toFloat() / totalBytes
                            withContext(Dispatchers.Main) { onProgress(progress) }
                        }
                    }
                }
            }

            // Un cop acabada la descàrrega amb èxit, canviem el nom del fitxer temporal al final.
            tempFile.renameTo(destFile)
            withContext(Dispatchers.Main) {
                onProgress(1f)
                onComplete(destFile)
            }

        } catch (e: Exception) {
            withContext(Dispatchers.Main) {
                onError(e.message ?: "Error desconegut")
            }
        }
    }

    /**
     * Comprova si un APK ja ha estat descarregat prèviament.
     */
    fun isDownloaded(apk: Apk): Boolean {
        val file = File(downloadDir, buildFileName(apk))
        return file.exists() && file.length() > 0
    }

    /**
     * Obté el fitxer d'un APK descarregat.
     */
    fun getDownloadedFile(apk: Apk): File? {
        val file = File(downloadDir, buildFileName(apk))
        return if (file.exists()) file else null
    }

    /**
     * Elimina els fitxers APK antics per alliberar espai.
     * @param maxAgeDays Dies de vellesa màxima abans de ser esborrats.
     */
    fun cleanOldApks(maxAgeDays: Int = 7) {
        val cutoff = System.currentTimeMillis() - maxAgeDays * 86_400_000L
        downloadDir.listFiles()
            ?.filter { it.extension == "apk" && it.lastModified() < cutoff }
            ?.forEach { it.delete() }
    }

    /**
     * Retorna una llista amb informació detallada dels APKs descarregats.
     */
    fun getDownloadedApks(): List<DownloadedApkInfo> {
        return downloadDir.listFiles()
            ?.filter { it.extension == "apk" }
            ?.map { file ->
                DownloadedApkInfo(
                    file = file,
                    name = file.nameWithoutExtension,
                    sizeMb = file.length() / (1024f * 1024f),
                    downloadedAt = file.lastModified()
                )
            } ?: emptyList()
    }

    // ── Mètodes Privats ──────────────────────────────────────────────────────

    /**
     * Construeix un nom de fitxer segur per a l'APK basat en el seu nom i versió.
     */
    private fun buildFileName(apk: Apk): String {
        val safeName = apk.name.replace("[^a-zA-Z0-9._-]".toRegex(), "_")
        val armSuffix = apk.armv?.let { "_armv$it" } ?: ""
        val version = apk.version?.let { "_v$it" } ?: ""
        return "${safeName}${version}${armSuffix}.apk"
    }
}

/**
 * Informació sobre un fitxer APK descarregat localment.
 */
data class DownloadedApkInfo(
    val file: File,
    val name: String,
    val sizeMb: Float,
    val downloadedAt: Long
)
