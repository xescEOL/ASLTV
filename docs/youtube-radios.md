# Ràdios de YouTube a ASLTV

## Configuració al JSON

Les fonts de YouTube es configuren en una llista opcional dins de l'arrel del JSON,
al mateix nivell que `groups` i `apks`:

```json
{
  "name": "ListaASLTV",
  "url": "https://example.com/xesc_asltv.json",
  "groups": [],
  "youtubeRadios": [
    {
      "id": "youtube_esport",
      "name": "Canal esportiu",
      "type": "youtube_live",
      "channelUrl": "https://www.youtube.com/@SoyMotor",
      "enabled": true,
      "audioOnly": true,
      "image": "https://example.com/logo.png"
    }
  ]
}
```

Camps:

| Camp | Obligatori | Descripció |
|---|---|---|
| `id` | Recomanat | Identificador estable. S'usa per guardar el delay d'aquesta font. Si falta, s'usa `channelUrl`. |
| `name` | Sí | Nom que apareixerà al selector d'àudio. |
| `channelUrl` | Sí | URL permanent del canal. També s'accepta l'àlies `url`. |
| `enabled` | No | Si falta, es considera `true`. Amb `false` no es comprova. |
| `audioOnly` | No | Si falta, es considera `true`. Amb `false` no s'afegeix com a ràdio. |
| `type` | No | Si existeix, ha de ser `youtube_live` (o `youtube`). |
| `image` | No | Imatge opcional per a la font. |

**No s'ha de configurar cap delay al JSON.** El retard es guarda dins de l'aplicació,
per font, quan l'usuari el canvia al selector d'àudio. El camp `delaySeconds` no
s'utilitza.

Les URL temporals dels directes (`manifest.googlevideo.com`, etc.) no es guarden mai
al JSON ni a la base de dades. Es resolen en memòria quan cal.

## Quan es comprova

1. L'aplicació arrenca i carrega el JSON sense consultar YouTube.
2. En entrar a un canal de vídeo no es consulta YouTube.
3. Quan l'usuari obre el selector d'àudio, es consulten en segon pla tots els
   canals `youtubeRadios` habilitats.
4. Només s'afegeixen els que estan realment en directe (`LIVE_STREAM` i
   disponibilitat `AVAILABLE`). Els vídeos, VOD i emissions programades no apareixen.
5. En tornar a obrir el selector es fa una comprovació nova.
6. Si un canal falla, els altres i les ràdios M3U/MP3 continuen funcionant.
7. Si l'usuari tanca el selector abans que acabi, la comprovació es cancel·la.

La comprovació té un màxim de 3 consultes simultànies i un timeout per canal.
També es pot veure l'estat «Comprovant directes de YouTube...» al selector.

## Dades tècniques

- **Extractor:** [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor)
  `v0.27.1`, mitjançant la pestanya `/streams` del canal. Es descarten els elements
  que no tenen `StreamType.LIVE_STREAM`.
- **Àudio:** per als directes, NewPipe retorna un manifest HLS. ASLTV en llegeix el
  manifest mestres i selecciona la playlist d'àudio de la variant de més qualitat
  (`#EXT-X-MEDIA:TYPE=AUDIO`). Així no es descarrega vídeo.
- **Reproductor:** s'utilitza el reproductor auxiliar d'àudio que ja existia per a
  les ràdios externes. El reproductor principal continua reproduint el vídeo sense
  so, exactament com amb les ràdios actuals.
- **Delay de l'àudio (positiu):** s'aplica amb el mateix mecanisme que les ràdios:
  es pausa l'àudio els segons triats i després es reprèn. Per treure'l, l'àudio es
  reprodueix a 2x fins a arribar al zero.
- **Delay del vídeo (negatiu):** el reproductor principal es pausa els segons triats
  i després es reprèn. Per treure'l, el vídeo es reprodueix a 2x. Funciona amb
  qualsevol tipus de vídeo que reprodueixi ExoPlayer (HLS, DASH, TS, progressiu).
- **Velocitat de directe:** la configuració de directe fixa la velocitat a `1.0`
  perquè ExoPlayer no recuperi sol el *live edge* i es mengi el retard.
- **Caducitat:** si el flux falla o l'URL temporal caduca, es torna a resoldre el
  directe i es reintenta un màxim de 2 vegades. Si el directe ha acabat, s'informa
  i es restaura l'àudio del vídeo principal.
- **Logs:** cerca `YouTubeRepository` i `PlayerViewModel` a logcat. També hi ha els
  logs de NewPipe amb el prefix `NewPipe/`.

## Limitacions

- YouTube pot canviar la seva API o bloquejar peticions. NewPipe Extractor s'ha
  d'actualitzar si això passa.
- Si un canal té diversos directes simultanis, s'escull el primer que apareix a la
  pestanya de directes.
- El delay positiu (àudio) arriba fins a 180 s. El delay negatiu (vídeo) arriba
  fins a -25 s.
- En HLS, el vídeo només pot anar 25 s enrere si la finestra DVR del canal ho
  permet. Amb finestres molt curtes el retard es pot perdre en reconnectar; en
  TS/progressiu depèn del buffer local.
- Els valors de delay no es guarden al JSON: viuen a DataStore, associats al canal
  (i, per a YouTube, també a la font).
- La detecció i la reproducció requereixen connexió a Internet i accés a YouTube.

## Llicència

NewPipe Extractor és **GPLv3**. Abans de distribuir ASLTV amb aquesta dependència,
cal complir les obligacions de la GPLv3 (entre altres, posar el codi font a
disposició dels usuaris). Si ASLTV es distribueix públicament, cal revisar aquest
punt amb qui correspongui.

## Proves

Tests unitaris (no fan xarxa):

```powershell
.\gradlew.bat :app:testDebugUnitTest
```

Prova manual de xarxa i reproducció real en un dispositiu o emulador:

```powershell
.\gradlew.bat :app:connectedDebugAndroidTest `
  -Pandroid.testInstrumentationRunnerArguments.youtubeSmoke=true `
  -Pandroid.testInstrumentationRunnerArguments.class=com.xesc.asltv.YouTubePlaybackSmokeTest
```

La prova utilitza `@LofiGirl` (canal 24/7) i, si no està en directe, `@SoyMotor`.
