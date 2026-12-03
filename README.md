# ASLTV

**Reproductor de llistes personalitzables de contingut en streaming per a Android TV i Android.**

[Català](#català) · [Castellano](#castellano) · [English](#english)

> **Avís legal:** ASLTV no inclou canals, llistes, guies EPG, APKs ni credencials. L'aplicació només reprodueix les fonts que l'usuari afegeix. Utilitza només contingut legal i respecta els drets d'autor i les condicions dels proveïdors.

## Català

### Què és ASLTV?

ASLTV és un reproductor per a **Android TV, Google TV i dispositius Android** que organitza el contingut en llistes JSON personalitzables. L'aplicació no porta cap canal ni cap llista: l'usuari n'afegeix una o diverses, i ASLTV les descarrega, les guarda localment i les presenta agrupades per categories.

Pot reproduir **HLS, DASH, TS, MP4/MKV, MP3/AAC i RTSP**, a més d'enllaços **AceStream** gràcies al motor intern inclòs. També pot sincronitzar **ràdios externes o directes de YouTube** amb el vídeo, amb un retard ajustable per canal.

### Característiques principals

- **Llistes JSON múltiples:** afegeix, activa, elimina i actualitza tantes llistes com vulguis. Cada llista pot tenir una URL principal i un mirall.
- **Actualització automàtica:** en obrir l'app i, si no es força, cada 6 hores.
- **Interfície per a TV i mòbil:** navegació amb comandament, mode fosc i disseny adaptat a Android TV i a pantalles tàctils.
- **Mode complet o bàsic:** el mode bàsic només mostra els canals marcats amb `lite: true`.
- **Reproductor integrat:** Media3/ExoPlayer per a HLS, DASH, TS, MP4/MKV, MP3/AAC i RTSP; també pot obrir enllaços de vídeo, HLS o DASH des d'altres aplicacions.
- **AceStream sense instal·lacions externes:** motor **Outpace** integrat per a `arm64-v8a`, `armeabi-v7a` i `x86_64`. No cal root, Termux ni una app externa. Si detecta un motor compatible a `127.0.0.1:6878`, l'utilitza.
- **Àudio auxiliar:** ràdios M3U/MP3 i directes de YouTube al selector d'àudio, amb delay de **-40 a 180 segons** i memòria per canal.
- **EPG XMLTV:** programa actual i següent a la barra lateral, amb suport per a fitxers `.xml` i `.xml.gz`.
- **Túnel WARP selectiu:** només el trànsit de control del motor passa per WARP; els peers, el vídeo, els trackers i la resta del trànsit continuen directes. No és una `VpnService`.
- **Actualitzacions de l'app:** el JSON pot indicar una versió nova i l'APK per descarregar-la.
- **APKs complementaris:** pantalla **Aplicacions** per instal·lar APKs opcionals definits al JSON, amb filtre per arquitectura.
- **Contingut manual:** enganxa un ID/enllaç AceStream o una URL IPTV per reproduir-lo sense afegir-lo a la llista.
- **Personalització:** logos de grups i canals, banner, missatge informatiu i autor de la llista.
- **Mirrors:** si diverses entrades d'un mateix grup tenen el mateix nom, es tracten com a fonts alternatives i l'app permet triar-ne una.

### Requisits i instal·lació

- **Android 8.0 (API 26) o superior.**
- **Android TV / Google TV** i també **mòbil o tablet**.
- L'APK és universal i inclou binaris per a **`arm64-v8a`**, **`armeabi-v7a`** i **`x86_64`**. No hi ha build per a `x86` de 32 bits, iOS, escriptori ni web.
- Descarrega l'APK des de [Releases](https://github.com/xescEOL/ASLTV/releases) i instal·la'l. Cal permetre la instal·lació d'aplicacions de fonts desconegudes.
- En Android TV, l'app apareix al launcher de TV; també es pot obrir des d'un mòbil.

### Configuració de l'aplicació

1. Obre **Paràmetres**.
2. A **Llistes de canals**, prem **Afegeix una llista nova** i enganxa la URL del JSON. Si no inclou `http://` o `https://`, s'assumeix `https://`.
3. Selecciona la llista activa. Pots tenir diverses llistes i canviar-ne l'activa quan vulguis.
4. Tria **Completa** o **Bàsica**. El mode bàsic només mostra els canals amb `lite: true`.
5. Prem **Actualitzar llista** per refrescar-la manualment. L'app també la refresca en obrir-se i, si no es força, cada 6 hores.
6. **Motor AceStream:** des de Paràmetres pots iniciar o aturar el motor intern, comprovar si hi ha un motor extern i consultar-ne els logs.
7. **Túnel WARP selectiu:** activa'l o atura'l, decideix si s'inicia automàticament en obrir l'app, renova les claus i consulta els logs.
8. **Contingut manual:** enganxa un ID/enllaç AceStream o una URL IPTV per reproduir-lo directament.
9. **Aplicacions:** instal·la els APKs complementaris definits al JSON.

### Configuració del JSON

El JSON es pot allotjar en qualsevol servidor HTTP/HTTPS públic (un servidor web, GitHub Raw, etc.). L'app el descarrega i en guarda una còpia local. El fitxer ha de ser **UTF-8** i el JSON ha de ser vàlid.

> El JSON no admet comentaris. Per això cada camp s'explica a les taules que hi ha després de l'exemple.

**Exemple complet amb dades fictícies:** tots els noms, dominis i identificadors són inventats; els `x` de l'ID AceStream són un marcador de posició.

```json
{
  "name": "Lista de ejemplo",
  "author": "tu-nombre",
  "url": "https://example.com/asltv/lista.json",
  "urlmirror": "https://mirror.example.com/asltv/lista.json",
  "epgUrl": "https://example.com/epg/",
  "msginfo": "Missatge informatiu opcional",
  "bannerImage": "https://example.com/images/banner.jpg",
  "appUpdate": {
    "url": "https://example.com/asltv/ASLTV.apk",
    "version": "1.0.0",
    "description": "Notes de l'actualització"
  },
  "groups": [
    {
      "name": "Grupo de ejemplo",
      "image": "https://example.com/images/grupo.png",
      "stations": [
        {
          "name": "Canal AceStream de ejemplo",
          "image": "https://example.com/images/canal-ace.png",
          "url": "acestream://xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx",
          "lite": true,
          "epgfile": "epg_ejemplo.xml.gz",
          "epgId": "Canal.Ejemplo",
          "epghora": 1
        },
        {
          "name": "Canal HLS de ejemplo",
          "image": "https://example.com/images/canal-hls.png",
          "url": "http://iptvejemplo.com/fichero.m3u8",
          "lite": false
        },
        {
          "name": "Radio de ejemplo",
          "url": "http://radioejemplo.com/stream.mp3",
          "audiovideo": true
        }
      ]
    }
  ],
  "youtubeRadios": [
    {
      "id": "youtube_ejemplo",
      "name": "Radio de YouTube de ejemplo",
      "type": "youtube_live",
      "channelUrl": "https://www.youtube.com/@canal_ficticio_asltv",
      "enabled": true,
      "audioOnly": true,
      "image": "https://example.com/images/youtube.png"
    }
  ],
  "apks": [
    {
      "name": "Aplicación complementaria de ejemplo",
      "url": "https://example.com/apps/ejemplo.apk",
      "armv": 8,
      "version": "1.0.0",
      "description": "Aplicació opcional per al reproductor",
      "image": "https://example.com/images/apk.png"
    }
  ]
}
```

**Camps de primer nivell**

| Camp | Obligatori | Descripció |
|---|---|---|
| `name` | Sí | Nom de la llista. És el nom que veuràs a Paràmetres. |
| `author` | No | Autor o propietari de la llista. |
| `url` | Sí | URL pública d'aquest mateix JSON. L'app la fa servir per refrescar la llista. |
| `urlmirror` | No | URL alternativa que es prova si falla la principal. |
| `epgUrl` | No | URL base on hi ha els fitxers XMLTV. Si falta, no es carrega EPG. |
| `msginfo` | No | Missatge que es mostra en obrir l'app. |
| `bannerImage` | No | Imatge de banner opcional per a la pantalla principal. |
| `appUpdate` | No | Informació per oferir una actualització de l'APK d'ASLTV. |
| `groups` | Sí | Llista de grups o categories. Cada grup conté els seus canals. |
| `youtubeRadios` | No | Fonts d'àudio de directes de YouTube. |
| `apks` | No | APKs complementaris que es poden instal·lar des de la pantalla Aplicacions. |

**Grups i canals**

| Camp | Obligatori | Descripció |
|---|---|---|
| `groups[].name` | Sí | Nom del grup o categoria. |
| `groups[].image` | No | Logo del grup. |
| `groups[].stations` | Sí | Llista de canals del grup. |
| `stations[].name` | Sí | Nom del canal. Si es repeteix dins del grup, es tracta com un mirror. |
| `stations[].image` | No | Logo del canal. |
| `stations[].url` | Sí | Enllaç del canal: `acestream://<40 hex>`, `http(s)://` (HLS `.m3u8`, DASH `.mpd`, TS, MP3/AAC, MP4/MKV) o `rtsp://`. |
| `stations[].lite` | No | `true` marca el canal com a bàsic. El mode Bàsic només mostra aquests canals. Per defecte: `false`. |
| `stations[].audiovideo` | No | `true` marca l'estació com a font d'àudio extern per al selector d'àudio (per exemple, una ràdio). Per defecte: `false`. |
| `stations[].epgId` | No | Identificador del canal dins de l'XMLTV. |
| `stations[].epgfile` | No | Nom del fitxer XMLTV dins de `epgUrl`. Pot ser `.xml` o `.xml.gz`. |
| `stations[].epghora` | No | Desplaçament en hores de l'EPG. Pot ser negatiu. Per defecte: `0`. |

**Fonts de YouTube (`youtubeRadios`)**

| Camp | Obligatori | Descripció |
|---|---|---|
| `id` | Recomanat | Identificador estable de la font. S'usa per recordar-ne el delay. Si falta, s'usa `channelUrl`. |
| `name` | Sí | Nom que apareixerà al selector d'àudio. |
| `channelUrl` | Sí | URL permanent del canal de YouTube. També s'accepta l'àlies `url`. |
| `type` | No | Si existeix, ha de ser `youtube_live` o `youtube`. |
| `enabled` | No | `false` desactiva la font. Per defecte: `true`. |
| `audioOnly` | No | `false` fa que la font no s'afegeixi com a ràdio. Per defecte: `true`. |
| `image` | No | Imatge opcional de la font. |

Les URL temporals dels directes de YouTube no es guarden mai al JSON ni a la base de dades: es resolen en memòria quan obres el selector d'àudio. Només s'afegeixen els canals que estan realment en directe.

**APKs complementaris (`apks`)**

| Camp | Obligatori | Descripció |
|---|---|---|
| `name` | Sí | Nom de l'aplicació. |
| `url` | Sí | URL de descàrrega de l'APK. |
| `armv` | No | `8` per a `arm64-v8a`, `7` per a `armeabi-v7a`. Si falta, es considera universal. |
| `version` | No | Versió de l'APK. |
| `description` | No | Descripció breu. |
| `image` | No | Imatge opcional. |

**Actualització de l'app (`appUpdate`)**

| Camp | Obligatori | Descripció |
|---|---|---|
| `url` | Sí | URL de descàrrega de l'APK nou. |
| `version` | Sí | Versió en format `X.Y.Z`. Si és més gran que la instal·lada, s'ofereix l'actualització. |
| `description` | No | Notes de la versió. |

**Àudio, delay i EPG**

- Les estacions amb `audiovideo: true` apareixen al selector d'àudio del reproductor com a fonts externes. Pots sincronitzar-les amb un canal de vídeo i ajustar el delay de **-40 a 180 segons**.
- El delay i la ràdio triada es guarden **localment per canal**; no s'escriuen al JSON.
- Els directes de YouTube es comproven quan obres el selector d'àudio, no en obrir el canal.
- L'EPG es construeix amb `epgUrl` + `epgfile`; `epgId` ha de coincidir amb el `channel` de l'XMLTV i `epghora` ajusta el desplaçament horari.

### Sistemes i compilació

- **Sistema:** Android 8.0 (API 26) o superior. `targetSdk 36`, `compileSdk 35`.
- **Arquitectures:** `arm64-v8a`, `armeabi-v7a` i `x86_64`.
- **Dispositius:** Android TV, Google TV, mòbil i tablet.
- **Stack:** Kotlin, Jetpack Compose i Compose for TV, Media3/ExoPlayer, Hilt, Room, DataStore, WorkManager, OkHttp/Retrofit/Gson, Coil, NewPipe Extractor, Outpace (Rust) i wireproxy (Go).
- **Build:** Gradle Kotlin DSL, JDK 17 i Android SDK 35. Comandes habituals: `./gradlew assembleDebug` i `./gradlew assembleRelease`.
- La firma de release no s'inclou al repositori: cal configurar un keystore propi.

### Llicència i avisos

ASLTV es distribueix sota **GNU Affero General Public License v3.0 o posterior** (`AGPL-3.0-or-later`). El text complet és a [`LICENSE`](LICENSE) i els avisos de components de tercers a [`NOTICE.md`](NOTICE.md).

ASLTV no està afiliat a AceStream, Outpace, Cloudflare WARP, YouTube ni NewPipe. Aquests serveis i components tenen les seves pròpies condicions i llicències.

---

## Castellano

### ¿Qué es ASLTV?

ASLTV es un reproductor para **Android TV, Google TV y dispositivos Android** que organiza el contenido en listas JSON personalizables. La aplicación no incluye canales ni listas: el usuario añade una o varias, y ASLTV las descarga, las guarda localmente y las presenta agrupadas por categorías.

Puede reproducir **HLS, DASH, TS, MP4/MKV, MP3/AAC y RTSP**, además de enlaces **AceStream** gracias al motor interno incluido. También puede sincronizar **radios externas o directos de YouTube** con el vídeo, con un retardo ajustable por canal.

### Características principales

- **Varias listas JSON:** añade, activa, elimina y actualiza tantas listas como quieras. Cada lista puede tener una URL principal y un espejo.
- **Actualización automática:** al abrir la app y, si no se fuerza, cada 6 horas.
- **Interfaz para TV y móvil:** navegación con mando, tema oscuro y diseño adaptado a Android TV y a pantallas táctiles.
- **Modo completo o básico:** el modo básico solo muestra los canales marcados con `lite: true`.
- **Reproductor integrado:** Media3/ExoPlayer para HLS, DASH, TS, MP4/MKV, MP3/AAC y RTSP; también puede abrir enlaces de vídeo, HLS o DASH desde otras aplicaciones.
- **AceStream sin instalaciones externas:** motor **Outpace** integrado para `arm64-v8a`, `armeabi-v7a` y `x86_64`. No requiere root, Termux ni una app externa. Si detecta un motor compatible en `127.0.0.1:6878`, lo utiliza.
- **Audio auxiliar:** radios M3U/MP3 y directos de YouTube en el selector de audio, con retardo de **-40 a 180 segundos** y memoria por canal.
- **EPG XMLTV:** programa actual y siguiente en la barra lateral, con soporte para archivos `.xml` y `.xml.gz`.
- **Túnel WARP selectivo:** solo el tráfico de control del motor pasa por WARP; los peers, el vídeo, los trackers y el resto del tráfico siguen directos. No es un `VpnService`.
- **Actualizaciones de la app:** el JSON puede indicar una versión nueva y el APK para descargarla.
- **APKs complementarios:** pantalla **Aplicaciones** para instalar APKs opcionales definidos en el JSON, con filtro por arquitectura.
- **Contenido manual:** pega un ID/enlace AceStream o una URL IPTV para reproducirlo sin añadirlo a la lista.
- **Personalización:** logos de grupos y canales, banner, mensaje informativo y autor de la lista.
- **Mirrors:** si varias entradas de un mismo grupo tienen el mismo nombre, se tratan como fuentes alternativas y la app permite elegir una.

### Requisitos e instalación

- **Android 8.0 (API 26) o superior.**
- **Android TV / Google TV** y también **móvil o tablet**.
- El APK es universal e incluye binarios para **`arm64-v8a`**, **`armeabi-v7a`** y **`x86_64`**. No hay build para `x86` de 32 bits, iOS, escritorio ni web.
- Descarga el APK desde [Releases](https://github.com/xescEOL/ASLTV/releases) e instálalo. Hay que permitir la instalación de aplicaciones de fuentes desconocidas.
- En Android TV, la app aparece en el launcher de TV; también se puede abrir desde un móvil.

### Configuración de la aplicación

1. Abre **Parámetros**.
2. En **Listas de canales**, pulsa **Añadir una lista nueva** y pega la URL del JSON. Si no incluye `http://` o `https://`, se asume `https://`.
3. Selecciona la lista activa. Puedes tener varias listas y cambiar la activa cuando quieras.
4. Elige **Completa** o **Básica**. El modo básico solo muestra los canales con `lite: true`.
5. Pulsa **Actualizar lista** para refrescarla manualmente. La app también la refresca al abrirse y, si no se fuerza, cada 6 horas.
6. **Motor AceStream:** desde Parámetros puedes iniciar o detener el motor interno, comprobar si hay un motor externo y consultar sus logs.
7. **Túnel WARP selectivo:** actívalo o detenlo, decide si se inicia automáticamente al abrir la app, renueva las claves y consulta los logs.
8. **Contenido manual:** pega un ID/enlace AceStream o una URL IPTV para reproducirlo directamente.
9. **Aplicaciones:** instala los APKs complementarios definidos en el JSON.

### Configuración del JSON

El JSON se puede alojar en cualquier servidor HTTP/HTTPS público (un servidor web, GitHub Raw, etc.). La app lo descarga y guarda una copia local. El archivo debe ser **UTF-8** y el JSON debe ser válido.

> El JSON no admite comentarios. Por eso cada campo se explica en las tablas que hay después del ejemplo.

**Ejemplo completo con datos ficticios:** todos los nombres, dominios e identificadores son inventados; las `x` del ID AceStream son un marcador de posición.

```json
{
  "name": "Lista de ejemplo",
  "author": "tu-nombre",
  "url": "https://example.com/asltv/lista.json",
  "urlmirror": "https://mirror.example.com/asltv/lista.json",
  "epgUrl": "https://example.com/epg/",
  "msginfo": "Mensaje informativo opcional",
  "bannerImage": "https://example.com/images/banner.jpg",
  "appUpdate": {
    "url": "https://example.com/asltv/ASLTV.apk",
    "version": "1.0.0",
    "description": "Notas de la actualización"
  },
  "groups": [
    {
      "name": "Grupo de ejemplo",
      "image": "https://example.com/images/grupo.png",
      "stations": [
        {
          "name": "Canal AceStream de ejemplo",
          "image": "https://example.com/images/canal-ace.png",
          "url": "acestream://xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx",
          "lite": true,
          "epgfile": "epg_ejemplo.xml.gz",
          "epgId": "Canal.Ejemplo",
          "epghora": 1
        },
        {
          "name": "Canal HLS de ejemplo",
          "image": "https://example.com/images/canal-hls.png",
          "url": "http://iptvejemplo.com/fichero.m3u8",
          "lite": false
        },
        {
          "name": "Radio de ejemplo",
          "url": "http://radioejemplo.com/stream.mp3",
          "audiovideo": true
        }
      ]
    }
  ],
  "youtubeRadios": [
    {
      "id": "youtube_ejemplo",
      "name": "Radio de YouTube de ejemplo",
      "type": "youtube_live",
      "channelUrl": "https://www.youtube.com/@canal_ficticio_asltv",
      "enabled": true,
      "audioOnly": true,
      "image": "https://example.com/images/youtube.png"
    }
  ],
  "apks": [
    {
      "name": "Aplicación complementaria de ejemplo",
      "url": "https://example.com/apps/ejemplo.apk",
      "armv": 8,
      "version": "1.0.0",
      "description": "Aplicación opcional para el reproductor",
      "image": "https://example.com/images/apk.png"
    }
  ]
}
```

**Campos de primer nivel**

| Campo | Obligatorio | Descripción |
|---|---|---|
| `name` | Sí | Nombre de la lista. Es el nombre que verás en Parámetros. |
| `author` | No | Autor o propietario de la lista. |
| `url` | Sí | URL pública de este mismo JSON. La app la usa para refrescar la lista. |
| `urlmirror` | No | URL alternativa que se prueba si falla la principal. |
| `epgUrl` | No | URL base donde están los archivos XMLTV. Si falta, no se carga EPG. |
| `msginfo` | No | Mensaje que se muestra al abrir la app. |
| `bannerImage` | No | Imagen de banner opcional para la pantalla principal. |
| `appUpdate` | No | Información para ofrecer una actualización del APK de ASLTV. |
| `groups` | Sí | Lista de grupos o categorías. Cada grupo contiene sus canales. |
| `youtubeRadios` | No | Fuentes de audio de directos de YouTube. |
| `apks` | No | APKs complementarios que se pueden instalar desde la pantalla Aplicaciones. |

**Grupos y canales**

| Campo | Obligatorio | Descripción |
|---|---|---|
| `groups[].name` | Sí | Nombre del grupo o categoría. |
| `groups[].image` | No | Logo del grupo. |
| `groups[].stations` | Sí | Lista de canales del grupo. |
| `stations[].name` | Sí | Nombre del canal. Si se repite dentro del grupo, se trata como un mirror. |
| `stations[].image` | No | Logo del canal. |
| `stations[].url` | Sí | Enlace del canal: `acestream://<40 hex>`, `http(s)://` (HLS `.m3u8`, DASH `.mpd`, TS, MP3/AAC, MP4/MKV) o `rtsp://`. |
| `stations[].lite` | No | `true` marca el canal como básico. El modo Básico solo muestra estos canales. Por defecto: `false`. |
| `stations[].audiovideo` | No | `true` marca la estación como fuente de audio externa para el selector de audio (por ejemplo, una radio). Por defecto: `false`. |
| `stations[].epgId` | No | Identificador del canal dentro del XMLTV. |
| `stations[].epgfile` | No | Nombre del archivo XMLTV dentro de `epgUrl`. Puede ser `.xml` o `.xml.gz`. |
| `stations[].epghora` | No | Desplazamiento en horas de la EPG. Puede ser negativo. Por defecto: `0`. |

**Fuentes de YouTube (`youtubeRadios`)**

| Campo | Obligatorio | Descripción |
|---|---|---|
| `id` | Recomendado | Identificador estable de la fuente. Se usa para recordar su retardo. Si falta, se usa `channelUrl`. |
| `name` | Sí | Nombre que aparecerá en el selector de audio. |
| `channelUrl` | Sí | URL permanente del canal de YouTube. También se acepta el alias `url`. |
| `type` | No | Si existe, debe ser `youtube_live` o `youtube`. |
| `enabled` | No | `false` desactiva la fuente. Por defecto: `true`. |
| `audioOnly` | No | `false` hace que la fuente no se añada como radio. Por defecto: `true`. |
| `image` | No | Imagen opcional de la fuente. |

Las URL temporales de los directos de YouTube nunca se guardan en el JSON ni en la base de datos: se resuelven en memoria cuando abres el selector de audio. Solo se añaden los canales que están realmente en directo.

**APKs complementarios (`apks`)**

| Campo | Obligatorio | Descripción |
|---|---|---|
| `name` | Sí | Nombre de la aplicación. |
| `url` | Sí | URL de descarga del APK. |
| `armv` | No | `8` para `arm64-v8a`, `7` para `armeabi-v7a`. Si falta, se considera universal. |
| `version` | No | Versión del APK. |
| `description` | No | Descripción breve. |
| `image` | No | Imagen opcional. |

**Actualización de la app (`appUpdate`)**

| Campo | Obligatorio | Descripción |
|---|---|---|
| `url` | Sí | URL de descarga del APK nuevo. |
| `version` | Sí | Versión en formato `X.Y.Z`. Si es mayor que la instalada, se ofrece la actualización. |
| `description` | No | Notas de la versión. |

**Audio, retardo y EPG**

- Las estaciones con `audiovideo: true` aparecen en el selector de audio del reproductor como fuentes externas. Puedes sincronizarlas con un canal de vídeo y ajustar el retardo de **-40 a 180 segundos**.
- El retardo y la radio elegida se guardan **localmente por canal**; no se escriben en el JSON.
- Los directos de YouTube se comprueban cuando abres el selector de audio, no al abrir el canal.
- La EPG se construye con `epgUrl` + `epgfile`; `epgId` debe coincidir con el `channel` del XMLTV y `epghora` ajusta el desplazamiento horario.

### Sistemas y compilación

- **Sistema:** Android 8.0 (API 26) o superior. `targetSdk 36`, `compileSdk 35`.
- **Arquitecturas:** `arm64-v8a`, `armeabi-v7a` y `x86_64`.
- **Dispositivos:** Android TV, Google TV, móvil y tablet.
- **Stack:** Kotlin, Jetpack Compose y Compose for TV, Media3/ExoPlayer, Hilt, Room, DataStore, WorkManager, OkHttp/Retrofit/Gson, Coil, NewPipe Extractor, Outpace (Rust) y wireproxy (Go).
- **Build:** Gradle Kotlin DSL, JDK 17 y Android SDK 35. Comandos habituales: `./gradlew assembleDebug` y `./gradlew assembleRelease`.
- La firma de release no se incluye en el repositorio: hay que configurar un keystore propio.

### Licencia y avisos

ASLTV se distribuye bajo **GNU Affero General Public License v3.0 o posterior** (`AGPL-3.0-or-later`). El texto completo está en [`LICENSE`](LICENSE) y los avisos de componentes de terceros en [`NOTICE.md`](NOTICE.md).

ASLTV no está afiliado a AceStream, Outpace, Cloudflare WARP, YouTube ni NewPipe. Estos servicios y componentes tienen sus propias condiciones y licencias.

---

## English

### What is ASLTV?

ASLTV is a player for **Android TV, Google TV and Android devices** that organises content into customisable JSON lists. The app does not ship any channels or lists: you add one or more lists, and ASLTV downloads them, stores them locally and presents them grouped by category.

It can play **HLS, DASH, TS, MP4/MKV, MP3/AAC and RTSP**, plus **AceStream** links through the bundled internal engine. It can also sync **external radio streams or YouTube live audio** with the video, with a per-channel adjustable delay.

### Main features

- **Multiple JSON lists:** add, activate, delete and refresh as many lists as you want. Each list can have a main URL and a mirror.
- **Automatic refresh:** when the app starts and, unless forced, every 6 hours.
- **TV and mobile UI:** remote-friendly navigation, dark theme and a layout designed for Android TV and touch screens.
- **Full or basic mode:** basic mode only shows channels marked with `lite: true`.
- **Built-in player:** Media3/ExoPlayer for HLS, DASH, TS, MP4/MKV, MP3/AAC and RTSP; it can also open video, HLS or DASH links from other apps.
- **AceStream without external installs:** bundled **Outpace** engine for `arm64-v8a`, `armeabi-v7a` and `x86_64`. No root, Termux or external app required. If a compatible engine is already running on `127.0.0.1:6878`, ASLTV uses it.
- **Auxiliary audio:** M3U/MP3 radios and YouTube live audio in the audio selector, with a **-40 to 180 second** delay and per-channel memory.
- **XMLTV EPG:** current and next programme in the sidebar, with support for `.xml` and `.xml.gz` files.
- **Selective WARP tunnel:** only the engine's control traffic goes through WARP; peers, video, trackers and the rest of the traffic stay direct. It is not a `VpnService`.
- **App updates:** the JSON can advertise a new version and the APK to download.
- **Companion APKs:** an **Applications** screen to install optional APKs defined in the JSON, filtered by architecture.
- **Manual content:** paste an AceStream ID/link or an IPTV URL to play it without adding it to the list.
- **Customisation:** group and channel logos, banner, info message and list author.
- **Mirrors:** if several entries in the same group share a name, they are treated as alternative sources and the app lets you choose one.

### Requirements and installation

- **Android 8.0 (API 26) or newer.**
- **Android TV / Google TV** as well as **phones and tablets**.
- The APK is universal and includes binaries for **`arm64-v8a`**, **`armeabi-v7a`** and **`x86_64`**. There is no 32-bit `x86`, iOS, desktop or web build.
- Download the APK from [Releases](https://github.com/xescEOL/ASLTV/releases) and install it. You must allow installation from unknown sources.
- On Android TV, the app appears in the TV launcher; it can also be opened from a phone.

### App configuration

1. Open **Settings**.
2. Under **Channel lists**, tap **Add a new list** and paste the JSON URL. If it has no `http://` or `https://`, `https://` is assumed.
3. Select the active list. You can keep several lists and switch the active one at any time.
4. Choose **Full** or **Basic**. Basic mode only shows channels with `lite: true`.
5. Tap **Refresh list** to update it manually. The app also refreshes it on startup and, unless forced, every 6 hours.
6. **AceStream engine:** from Settings you can start or stop the internal engine, check for an external engine and view its logs.
7. **Selective WARP tunnel:** enable or stop it, choose whether it starts automatically when the app opens, renew the keys and view the logs.
8. **Manual content:** paste an AceStream ID/link or an IPTV URL to play it directly.
9. **Applications:** install the companion APKs defined in the JSON.

### JSON configuration

The JSON can be hosted on any public HTTP/HTTPS server (a web server, GitHub Raw, etc.). The app downloads it and keeps a local copy. The file must be **UTF-8** and the JSON must be valid.

> JSON does not allow comments. That is why every field is explained in the tables after the example.

**Complete example with fictitious data:** all names, domains and identifiers are made up; the `x` characters in the AceStream ID are a placeholder.

```json
{
  "name": "Lista de ejemplo",
  "author": "tu-nombre",
  "url": "https://example.com/asltv/lista.json",
  "urlmirror": "https://mirror.example.com/asltv/lista.json",
  "epgUrl": "https://example.com/epg/",
  "msginfo": "Optional information message",
  "bannerImage": "https://example.com/images/banner.jpg",
  "appUpdate": {
    "url": "https://example.com/asltv/ASLTV.apk",
    "version": "1.0.0",
    "description": "Update notes"
  },
  "groups": [
    {
      "name": "Grupo de ejemplo",
      "image": "https://example.com/images/grupo.png",
      "stations": [
        {
          "name": "Canal AceStream de ejemplo",
          "image": "https://example.com/images/canal-ace.png",
          "url": "acestream://xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx",
          "lite": true,
          "epgfile": "epg_ejemplo.xml.gz",
          "epgId": "Canal.Ejemplo",
          "epghora": 1
        },
        {
          "name": "Canal HLS de ejemplo",
          "image": "https://example.com/images/canal-hls.png",
          "url": "http://iptvejemplo.com/fichero.m3u8",
          "lite": false
        },
        {
          "name": "Radio de ejemplo",
          "url": "http://radioejemplo.com/stream.mp3",
          "audiovideo": true
        }
      ]
    }
  ],
  "youtubeRadios": [
    {
      "id": "youtube_ejemplo",
      "name": "Radio de YouTube de ejemplo",
      "type": "youtube_live",
      "channelUrl": "https://www.youtube.com/@canal_ficticio_asltv",
      "enabled": true,
      "audioOnly": true,
      "image": "https://example.com/images/youtube.png"
    }
  ],
  "apks": [
    {
      "name": "Aplicación complementaria de ejemplo",
      "url": "https://example.com/apps/ejemplo.apk",
      "armv": 8,
      "version": "1.0.0",
      "description": "Optional companion app for the player",
      "image": "https://example.com/images/apk.png"
    }
  ]
}
```

**Top-level fields**

| Field | Required | Description |
|---|---|---|
| `name` | Yes | List name. This is the name shown in Settings. |
| `author` | No | List author or owner. |
| `url` | Yes | Public URL of this same JSON. The app uses it to refresh the list. |
| `urlmirror` | No | Alternative URL tried if the main one fails. |
| `epgUrl` | No | Base URL containing the XMLTV files. If omitted, EPG is not loaded. |
| `msginfo` | No | Message shown when the app starts. |
| `bannerImage` | No | Optional banner image for the main screen. |
| `appUpdate` | No | Information used to offer an ASLTV APK update. |
| `groups` | Yes | List of groups or categories. Each group contains its channels. |
| `youtubeRadios` | No | YouTube live audio sources. |
| `apks` | No | Companion APKs that can be installed from the Applications screen. |

**Groups and channels**

| Field | Required | Description |
|---|---|---|
| `groups[].name` | Yes | Group or category name. |
| `groups[].image` | No | Group logo. |
| `groups[].stations` | Yes | List of channels in the group. |
| `stations[].name` | Yes | Channel name. If it repeats within the group, it is treated as a mirror. |
| `stations[].image` | No | Channel logo. |
| `stations[].url` | Yes | Channel link: `acestream://<40 hex>`, `http(s)://` (HLS `.m3u8`, DASH `.mpd`, TS, MP3/AAC, MP4/MKV) or `rtsp://`. |
| `stations[].lite` | No | `true` marks the channel as basic. Basic mode only shows these channels. Default: `false`. |
| `stations[].audiovideo` | No | `true` marks the station as an external audio source for the audio selector (for example, a radio). Default: `false`. |
| `stations[].epgId` | No | Channel identifier inside the XMLTV file. |
| `stations[].epgfile` | No | XMLTV file name inside `epgUrl`. It can be `.xml` or `.xml.gz`. |
| `stations[].epghora` | No | EPG time offset in hours. It can be negative. Default: `0`. |

**YouTube sources (`youtubeRadios`)**

| Field | Required | Description |
|---|---|---|
| `id` | Recommended | Stable source identifier. Used to remember its delay. If omitted, `channelUrl` is used. |
| `name` | Yes | Name shown in the audio selector. |
| `channelUrl` | Yes | Permanent YouTube channel URL. The `url` alias is also accepted. |
| `type` | No | If present, it must be `youtube_live` or `youtube`. |
| `enabled` | No | `false` disables the source. Default: `true`. |
| `audioOnly` | No | `false` prevents the source from being added as a radio. Default: `true`. |
| `image` | No | Optional source image. |

Temporary YouTube live URLs are never stored in the JSON or the database: they are resolved in memory when you open the audio selector. Only channels that are actually live are added.

**Companion APKs (`apks`)**

| Field | Required | Description |
|---|---|---|
| `name` | Yes | Application name. |
| `url` | Yes | APK download URL. |
| `armv` | No | `8` for `arm64-v8a`, `7` for `armeabi-v7a`. If omitted, it is treated as universal. |
| `version` | No | APK version. |
| `description` | No | Short description. |
| `image` | No | Optional image. |

**App update (`appUpdate`)**

| Field | Required | Description |
|---|---|---|
| `url` | Yes | Download URL of the new APK. |
| `version` | Yes | Version in `X.Y.Z` format. If it is newer than the installed one, the update is offered. |
| `description` | No | Release notes. |

**Audio, delay and EPG**

- Stations with `audiovideo: true` appear in the player's audio selector as external sources. You can sync them with a video channel and adjust the delay from **-40 to 180 seconds**.
- The delay and the chosen radio are stored **locally per channel**; they are not written to the JSON.
- YouTube live streams are checked when you open the audio selector, not when the channel opens.
- EPG is built from `epgUrl` + `epgfile`; `epgId` must match the XMLTV `channel`, and `epghora` adjusts the time offset.

### Platforms and build

- **OS:** Android 8.0 (API 26) or newer. `targetSdk 36`, `compileSdk 35`.
- **Architectures:** `arm64-v8a`, `armeabi-v7a` and `x86_64`.
- **Devices:** Android TV, Google TV, phones and tablets.
- **Stack:** Kotlin, Jetpack Compose and Compose for TV, Media3/ExoPlayer, Hilt, Room, DataStore, WorkManager, OkHttp/Retrofit/Gson, Coil, NewPipe Extractor, Outpace (Rust) and wireproxy (Go).
- **Build:** Gradle Kotlin DSL, JDK 17 and Android SDK 35. Typical commands: `./gradlew assembleDebug` and `./gradlew assembleRelease`.
- Release signing is not included in the repository: you must configure your own keystore.

### Licence and notices

ASLTV is distributed under the **GNU Affero General Public License v3.0 or later** (`AGPL-3.0-or-later`). The full text is in [`LICENSE`](LICENSE), and third-party notices are in [`NOTICE.md`](NOTICE.md).

ASLTV is not affiliated with AceStream, Outpace, Cloudflare WARP, YouTube or NewPipe. Those services and components have their own terms and licences.
