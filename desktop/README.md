# ASLTV per a Windows (Compose Multiplatform Desktop)

Aplicació d'escriptori per a **Windows 10/11 x64** amb les mateixes funcions que
l'app Android d'ASLTV, sense obrir cap aplicació externa: el motor AceStream
(Outpace) i el túnel WARP selectiu (wireproxy) es gestionen des de la mateixa
aplicació.

> L'app Android (`app/`) és la principal i **no s'ha modificat**. Tot el codi
> de Windows viu a `desktop/` amb el seu propi build de Gradle.

## Funcions

- **Llistes JSON múltiples:** afegir, activar, eliminar i actualitzar; URL
  principal i mirall; actualització automàtica en obrir l'app i cada 6 hores.
- **Mode complet o bàsic:** el mode bàsic només mostra els canals `lite: true`.
- **Canals i grups:** logos, banner, miralls (diverses fonts del mateix canal),
  contingut manual (ID/enllaç AceStream o URL IPTV) i missatge informatiu.
- **Reproductor integrat (libVLC/vlcj):** HLS, DASH, TS, MP4/MKV, MP3/AAC,
  RTSP, llistes IPTV M3U i streams AceStream via Outpace.
- **Àudio auxiliar:** ràdios externes (`audiovideo: true`) i directes de
  YouTube (NewPipe Extractor) al selector d'àudio, amb retard de **-40 a 180 s**
  i memòria per canal (i per font de YouTube).
- **EPG XMLTV:** fitxers `.xml` i `.xml.gz`, programa actual i següent a la
  llista de canals i al reproductor, amb `epghora`, redirecció ES2→ES1 i SQLite.
- **Motor AceStream integrat:** detecta un motor extern a `127.0.0.1:6878` o
  arrenca `outpace.exe` com a procés fill (perfil d'estabilitat, logs, estat del
  camí de control, aturada per inactivitat, reinici automàtic).
- **Túnel WARP selectiu:** `wireproxy.exe` local amb SOCKS5 autenticat; només el
  trànsit de control d'Outpace hi passa. Botons activar/aturar, arrencada
  automàtica en obrir l'app, comprovar, renovar claus i logs.
- **Sense res d'Android:** les pantalles d'APKs i `appUpdate` s'ignoren (els
  camps `apks` i `appUpdate` del JSON es descarten sense error).
- **En tancar la finestra:** s'aturen el motor i el túnel, i un Job Object de
  Windows garanteix que no quedin processos fills orfes.

## Requisits per compilar

- JDK 21 (el projecte en porta el wrapper de Gradle 8.14.3).
- Windows 10/11 x64.
- Connexió a Internet per baixar dependències Gradle.

## Binaris de runtime

Els binaris no es guarden al repositori (`desktop/runtime/` és a `.gitignore`).
Descarrega'ls amb:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File desktop\scripts\fetch-binaries.ps1
```

El script deixa:

- `desktop/runtime/bin/outpace.exe` — Outpace Engine 1.5.1 (Windows x64)
- `desktop/runtime/bin/wireproxy.exe` — wireproxy 1.1.3 (Windows amd64)
- `desktop/runtime/vlc/` — VLC portable 3.0.x (win64)

L'aplicació també pot fer servir un VLC ja instal·lat al sistema o indicar-ne
una carpeta amb la variable d'entorn `VLC_HOME`.

### Pedaç WARP selectiu d'Outpace

El binari oficial d'Outpace **no** inclou el pedaç `OUTPACE_CATALOG_PROXY`
d'ASLTV. Sense aquest pedaç, WARP funciona i Outpace arrenca, però el trànsit de
control del motor no passa pel túnel selectiu (el motor ignora la variable).

Per tenir el túnel selectiu complet, compila un `outpace.exe` amb el pedaç:

1. Clona `https://github.com/outpace-stream/outpace-engine` al commit
   `6d0b8b982a6c7ecd9740d6f50d76f4797bb57c80`.
2. Aplica `docs/engine/asltv-1.6.0.patch` del repositori ASLTV.
3. Compila amb Rust MSVC: `cargo build --release --locked -p ace-engine --bin outpace`.
4. Copia `target\release\outpace.exe` a `desktop\runtime\bin\outpace.exe`
   (o passa el zip amb `fetch-binaries.ps1 -OutpaceZip <zip>`).

## Executar en desenvolupament

```powershell
.\desktop\gradlew.bat -p desktop run
```

## Proves

```powershell
.\desktop\gradlew.bat -p desktop test
```

Les proves de lògica no fan xarxa (DelayPlan, HlsAudioSelector, ChannelKey,
ManualContentParser, EpgParser, WarpEndpointSelector, EngineProxyReconciler,
repositoris amb un servidor HTTP local i preferències). La prova de VLC només
s'executa si `desktop/runtime/vlc/libvlc.dll` existeix.

## Empaquetar

```powershell
.\desktop\gradlew.bat -p desktop createDistributable
.\desktop\gradlew.bat -p desktop packageMsi
```

- `createDistributable` genera una carpeta `build\compose\binaries\main\app\ASLTV`
  amb `ASLTV.exe`, el runtime Java i, si existeixen a `desktop\runtime\`, els
  binaris `outpace.exe`, `wireproxy.exe` i VLC portable dins
  `app\resources\bin` i `app\resources\vlc`.
- `packageMsi` / `packageExe` generen l'instal·lador amb tot inclòs
  (`build\compose\binaries\main\msi\ASLTV-1.0.0.msi`) i requereixen WiX
  Toolset (el plugin de Compose el descarrega sol).

Si empaquetes sense haver executat abans `scripts\fetch-binaries.ps1`, pots
copiar després el **contingut** de `desktop\runtime\bin` i `desktop\runtime\vlc`
a `bin\` i `vlc\` dins de la carpeta instal·lada, al costat d'`ASLTV.exe` (no a
`runtime\`, que és el runtime de Java). L'app busca `bin\` i `vlc\` als
recursos empaquetats, a la carpeta de l'aplicació, a `ASLTV_BIN_DIR` /
`VLC_HOME`, a la carpeta de treball i a `%LOCALAPPDATA%\ASLTV`.

## Dades i rutes

- Dades: `%LOCALAPPDATA%\ASLTV` (es pot sobreescriure amb `ASLTV_DATA_DIR`).
  - `lists.json`, `settings.json`, `warp.json`, `epg.db`
  - `engine/data`, `engine/cache` (estat i memòria cau d'Outpace)
  - `warp/wireproxy.conf` (escriptura per a wireproxy)
  - `bin/` (binaris extrets de recursos si n'hi ha)
- Binaris: es busquen a `ASLTV_BIN_DIR`, als recursos empaquetats
  (`app\resources\bin`), a `bin/` al costat de l'app empaquetada,
  `runtime/bin` (projecte), `bin/` a la carpeta de treball i
  `%LOCALAPPDATA%\ASLTV\bin`.
- VLC: `VLC_HOME`, recursos empaquetats (`app\resources\vlc`), `vlc/` al
  costat de l'app empaquetada, `runtime/vlc` (projecte),
  `%LOCALAPPDATA%\ASLTV\vlc` o la instal·lació del sistema.

## Estructura del codi

```text
desktop/src/main/kotlin/com/xesc/asltv/desktop/
├─ Main.kt                 finestra, navegació, safata d'estat
├─ AppContainer.kt         injecció manual de dependències i arrencada
├─ data/                   Models, Storage, ChannelRepository, EpgRepository
├─ youtube/                YouTubeRepository (NewPipe Extractor a JVM)
├─ engine/                 EngineManager, EngineHttp, detector extern, pedaç proxy
├─ warp/                   WarpRepository, WarpTunnelManager, SOCKS5, endpoints
├─ process/                Job Object de Windows i llançador de processos
├─ player/                 libVLC (vídeo incrustat + àudio auxiliar), PlayerController
├─ util/                   DelayPlan, HlsAudioSelector, ChannelKey, ManualContent, EpgParser
└─ ui/                     Theme, Components, Channels, Player, Settings i ViewModels
```

## Llicències

ASLTV es distribueix sota **AGPL-3.0-or-later**. Components de tercers:
Outpace (AGPL-3.0-or-later), wireproxy (ISC), NewPipe Extractor (GPL-3.0+),
libVLC (LGPL-2.1+), vlcj (GPL-3.0), Bouncy Castle, OkHttp, Gson, SQLite JDBC,
JNA, Kotlin, kotlinx.coroutines i Compose Multiplatform. El resum complet és al
popup **Llicències i codi font** de Configuració i al fitxer `LICENSE` del
repositori.
