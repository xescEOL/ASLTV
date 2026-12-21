package com.xesc.asltv.desktop.util

object LicenseInfo {
    const val ASLTV_SOURCE_URL = "https://github.com/xescEOL/ASLTV"
    const val OUTPACE_SOURCE_URL = "https://github.com/outpace-stream/outpace-engine"
    const val NEWPIPE_SOURCE_URL = "https://github.com/TeamNewPipe/NewPipeExtractor"
    const val WIREPROXY_SOURCE_URL = "https://github.com/windtf/wireproxy"
    const val VLCJ_SOURCE_URL = "https://github.com/caprica/vlcj"

    const val SUMMARY = """
ASLTV per a Windows 1.0.0
Llicència: GNU Affero General Public License v3.0 o posterior.
Codi font: $ASLTV_SOURCE_URL

MOTOR ACESTREAM
Outpace Engine (https://github.com/outpace-stream/outpace-engine)
Llicència: GNU Affero General Public License v3.0 o posterior.
El binari outpace.exe de Windows s'inclou al runtime de l'aplicació. Per al
túnel WARP selectiu cal el build amb el pedaç OUTPACE_CATALOG_PROXY
(docs/engine/asltv-1.6.0.patch del repositori ASLTV).

TÚNEL WARP SELECTIU
Wireproxy (windtf/wireproxy): ISC. Codi font: $WIREPROXY_SOURCE_URL
ASLTV no està afiliat a Cloudflare. WARP és un servei de tercers i el
registre automàtic pot deixar de funcionar si el servei canvia.

REPRODUCTOR
libVLC (VideoLAN): LGPL 2.1 o posterior. VLC: https://www.videolan.org
vlcj (Caprica Software): GPL v3. Codi font: $VLCJ_SOURCE_URL

ALTRES COMPONENTS
NewPipe Extractor: GPL-3.0 o posterior. Codi font: $NEWPIPE_SOURCE_URL
Bouncy Castle: llicència Bouncy Castle (estil MIT), per a X25519.
OkHttp, Gson, SQLite JDBC, JNA, Kotlin i kotlinx.coroutines: Apache-2.0.
Compose Multiplatform (JetBrains): Apache-2.0.

El text complet de l'AGPLv3 és al fitxer LICENSE del repositori d'ASLTV.
En distribuir aquesta aplicació, el codi font complet corresponent ha d'estar
disponible a les URL anteriors.
"""
}
