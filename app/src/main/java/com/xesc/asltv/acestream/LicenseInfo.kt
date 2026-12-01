package com.xesc.asltv.acestream

/**
 * Informació mostrada al popup de llicències de Configuració.
 *
 * IMPORTANT: abans de distribuir l'APK, canvia ASLTV_SOURCE_URL per la URL
 * pública real del codi font d'aquesta versió. L'AGPLv3 exigeix que el codi
 * font corresponent estigui disponible.
 */
object LicenseInfo {

    const val ASLTV_SOURCE_URL = "https://github.com/xesc/asltv"
    const val OUTPACE_SOURCE_URL =
        "https://github.com/outpace-stream/outpace-engine/tree/6d0b8b982a6c7ecd9740d6f50d76f4797bb57c80"
    const val NEWPIPE_SOURCE_URL = "https://github.com/TeamNewPipe/NewPipeExtractor"

    const val SUMMARY = """
ASLTV
Llicència: GNU Affero General Public License v3.0 o posterior.
Codi font: $ASLTV_SOURCE_URL

MOTOR ACESTREAM INCLÒS
Outpace Engine ${EngineAssets.OUTPACE_VERSION}
Llicència: GNU Affero General Public License v3.0 o posterior.
Codi font: $OUTPACE_SOURCE_URL
Els binaris inclosos són un build del commit 6d0b8b98 (correccions
#605/#607/#608/#609/#611) amb les correccions #626/#629/#634/#635. El
pedaç complet és a docs/engine/asltv-1.5.3.patch i el detall a
docs/outpace-1.5.3.md del codi font d'ASLTV.

ALTRES COMPONENTS
NewPipe Extractor: GPL-3.0.
Codi font: $NEWPIPE_SOURCE_URL
AndroidX, Media3/ExoPlayer, Hilt, OkHttp, Gson i Coil: Apache-2.0.

El text complet de l'AGPLv3 s'inclou a l'APK (assets/licenses/agpl-3.0.txt) i al repositori d'ASLTV. En distribuir aquesta aplicació, el codi font complet corresponent ha d'estar disponible a les URL anteriors.
"""
}
