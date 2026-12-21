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
  RTSP, llistes IPTV M3U i streams AceStream via Outpace. Pantalla completa
  real (sense barra de títol ni de tasques) amb **F11**, **doble clic** sobre
  el vídeo per entrar/sortir i **Esc** per sortir.
- **Àudio auxiliar:** ràdios externes (`audiovideo: true`) i directes de
  YouTube (NewPipe Extractor) integrats a la columna dreta del reproductor
  (sense popups), amb retard de **-40 a 180 s** i memòria per canal (i per
  font de YouTube). Els errors de xarxa a les ràdios es reintenten
  automàticament. Els directes HLS (ràdios HLS i YouTube) passen per un
  **proxy local amb time-shift** perquè el retard positiu es mantingui encara
  que VLC, en reprendre, tornaria al directe; el retard negatiu fa una pausa
  del vídeo i la recuperació es fa a 2x. En entrar o tornar a un canal el
  retard comença sempre a 0 i es recupera l'àudio del vídeo; el perfil
  d'àudio/retard guardat només s'aplica si es prem **Aplicar** a l'avís que
  apareix a sota. El vídeo se silencia desactivant-ne la pista d'àudio (no amb
  el mute global de libVLC), perquè la ràdio o YouTube sonin independentment.
  En arrencar es desmunta explícitament la sessió d'àudio de Windows de
  l'aplicació (el mesclador de volum recorda el mute per aplicació entre
  execucions) i les pistes d'àudio es refresquen periòdicament perquè VLC en
  renumera els identificadors en reactivar-les.
- **EPG XMLTV:** fitxers `.xml` i `.xml.gz`, programa actual i següent a la
  llista de canals i al reproductor, amb `epghora`, redirecció ES2→ES1 i SQLite.
- **Motor AceStream integrat:** detecta un motor extern a `127.0.0.1:6878` o
  arrenca `outpace.exe` (build propi amb WARP selectiu inclòs) com a procés
  fill: perfil d'estabilitat, logs, estat del camí de control, aturada per
  inactivitat i reinici automàtic.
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

- `desktop/runtime/bin/outpace.exe` — Outpace Engine 1.4.0+fix634.3 amb els
  pedaços d'ASLTV (copiat de `desktop/prebuilt/windows-x64/outpace.exe`,
  SHA-256 `B02C1EA387AA25FBC4C39550DEC6B40791BB5BE02B3785F1B77BDAD72702A36A`).
- `desktop/runtime/bin/wireproxy.exe` — wireproxy 1.1.3 (Windows amd64)
- `desktop/runtime/vlc/` — VLC portable 3.0.x (win64)

L'aplicació també pot fer servir un VLC ja instal·lat al sistema o indicar-ne
una carpeta amb la variable d'entorn `VLC_HOME`.

**L'usuari final no ha de fer res especial:** tots aquests binaris queden dins
de l'instal·lador MSI/EXE. Només cal instal·lar ASLTV, obrir-lo i afegir la
llista des de Paràmetres.

### Outpace amb WARP selectiu (inclòs)

El binari d'Outpace de `prebuilt/windows-x64/outpace.exe` és un build propi
sobre el commit `6d0b8b98` amb:

- `docs/engine/asltv-1.5.3.patch` (correccions #626/#629/#634/#635),
- `desktop/patches/asltv-catalog-proxy-base.patch` (base `OUTPACE_CATALOG_PROXY`),
- `docs/engine/asltv-1.6.0.patch` (proxy de control selectiu i
  `OUTPACE_CONTROL_ROUTES`),
- `desktop/patches/outpace-windows-no-jemalloc.patch` (allocator del sistema a
  Windows, igual que el build MSVC oficial).

Així el catàleg, les APIs, el registre i els descriptors d'Outpace passen pel
túnel WARP selectiu, mentre els peers, els trackers i el vídeo continuen
directes. L'Outpace oficial de GitHub no porta aquests pedaços; per això no es
descarrega per defecte.

Per reconstruir-lo des del codi font (opcional, només per a desenvolupadors):

```powershell
# Amb Visual Studio C++ Build Tools (toolchain MSVC):
.\desktop\scripts\build-outpace-windows.ps1

# O amb la toolchain GNU + MinGW-w64 (p. ex. winlibs):
.\desktop\scripts\build-outpace-windows.ps1 `
  -Toolchain 1.100.1-x86_64-pc-windows-gnu -MinGWBin C:\mingw64\bin
```

El script descarrega Outpace al commit `6d0b8b98`, hi aplica els pedaços, compila
`outpace.exe` i el copia a `desktop\runtime\bin\outpace.exe`.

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
  (`build\compose\binaries\main\msi\ASLTV-1.0.8.msi`) i requereixen WiX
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
  - `logs/asltv.log` (registre de diagnòstic; també accessible des de
    Paràmetres → Obrir registre)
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
