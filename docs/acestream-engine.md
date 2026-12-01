# Motor AceStream integrat

ASLTV inclou el motor [Outpace](https://github.com/outpace-stream/outpace-engine)
en els binaris `arm64-v8a`, `armeabi-v7a` i `x86_64`. No cal instal·lar cap
aplicació externa, ni root, ni Termux.

## Funcionament

1. En obrir un canal `acestream://<id>`, ASLTV comprova si ja hi ha un motor
   extern en marxa a `127.0.0.1:6878` (IPv4 i IPv6).
2. Si el motor extern respon a `/healthz` o a
   `/server/api?method=get_version`, s'utilitza aquest i **no s'inicia** el
   motor intern.
3. Si no hi ha cap motor extern, s'inicia el motor intern en un port lliure de
   la zona `6878-6889` (normalment `6878`) i s'espera que respongui `/healthz`.
4. La reproducció es fa amb el reproductor intern d'ASLTV:
   - motor intern: `http://127.0.0.1:<port>/streams/ace/cid:<id>`
   - motor extern Outpace: la mateixa ruta nativa
   - motor extern compatible AceStream: `/ace/getstream?id=<id>`

El motor intern escolta només a `127.0.0.1`. El port de peers propi és el
`8621` d'Outpace; si un altre motor el té ocupat, el motor intern no pot
acceptar connexions entrants però la reproducció sortint continua funcionant.

## Cicle de vida

- El motor intern s'executa en un servei en primer pla amb notificació.
- S'atura en prémer **Aturar** a Configuració o després de 5 minuts sense cap
  stream actiu.
- El motor extern no s'atura mai des d'ASLTV: no és propietat de l'aplicació.
- En sortir de l'aplicació, el servei i el procés fill s'aturen.
- Per acostar-se a l'arrencada d'AceServe, el motor intern fa servir un
  prebuffer de **12 s** i el reproductor principal comença amb **15 s** de
  buffer, mantenint fins a 60 s després d'arrencar.

## Perfil d'estabilitat

Els valors per defecte d'Outpace estan pensats per a un servidor. ASLTV els
ajusta per a una TV sense augmentar el temps d'arrencada:

- **Prebuffer:** 12 s, una mica més de marge que els 10 s inicials i més a prop del delay d'AceServe.
- **Buffer per espectador:** 1024 missatges (~16 MB, uns 25 s a 5 Mbps). El
  valor per defecte és 256 (~4 MB, uns 6 s): si el reproductor de la TV triga
  uns segons a llegir, el motor descarta mitja i apareix un tall.
- **Upstreams actius:** 8 (per defecte 4), perquè un peer lent no bloquegi el
  tros que cal.
- **Connexions en paral·lel:** 16 (per defecte 12), per trobar i recuperar
  peers més de pressa sense la tempesta de 32 connexions que saturava la TV.
- **Timeout de connexió:** 1,5 s en lloc de 3 s. Amb molts peers morts, els
  intents de 3 s bloquejaven les connexions bones; ara s'alliberen abans.
- **Port mapping:** UPnP/NAT-PMP activat, perquè el router obri el port de
  peers i entrin connexions directes.
- **Descriptors de fallback:** 256 (per defecte 64), perquè els canals ja
  reproduïts puguin arrencar si el catàleg no respon.
- **Wake lock i Wi-Fi lock:** el servei manté la CPU desperta i el Wi-Fi en
  alt rendiment mentre el motor és en marxa. Sense això, l'estalvi d'energia
  de la TV pot fer que el motor deixi de rebre dades uns segons.

Això no garanteix el mateix comportament que el motor oficial d'AceServe: la
selecció i la recuperació de peers són codi d'Outpace. Sí que elimina els
talls causats pel buffer curt del client i per l'estalvi d'energia del
dispositiu.

### Correccions de peers, planificador i catàleg

La versió 1.4.0 d'Outpace tenia un problema conegut ([issue #601]):
en canals amb molts peers, el pool s'omplia de peers que anaven endarrerits
respecte del directe. El cursor seguia el seu ritme, el coixí d'arrencada
s'esgotava i el canal es tallava al cap de pocs minuts. La correcció
([PR #605]) substitueix aquests peers per d'altres de més frescos quan el
pool és ple.

ASLTV 1.6.1 inclou un build propi sobre el commit `6d0b8b98`, que ja porta
la correcció #605, els ajustos #607/#608/#609 i la memòria de caiguda del
catàleg amb consultes esglaonades (#611). A sobre s'han aplicat:

- **#626**: si l'únic upstream conegut s'encalla, es torna a cercar peers
  a la DHT en lloc d'esperar només el seu reintent.
- **#629**: el catàleg continua provant altres hosts si el primer respon
  amb un descriptor autenticat però no usable.
- **#634**: abans de substituir un upstream actiu, se'n sondeja un altre
  i només es fa el canvi si el candidat és més fresc i cobreix el cursor.
- **#635**: menys allocacions al planificador del pool.

Els timeouts del catàleg es mantenen als valors d'Outpace. Gràcies a
#611, els hosts es consulten esglaonats i la caiguda es recorda: en una
xarxa on el catàleg està bloquejat, la primera arrencada en fred espera
uns 6 s i les següents amb descriptor desat arrenquen sense esperar. El
detall és a `docs/outpace-1.6.0.md`.

A més, la 1.6.1 pot enviar només el control seleccionat (catàleg, APIs,
registre i descriptors) pel túnel WARP selectiu (`OUTPACE_CATALOG_PROXY` +
`OUTPACE_CONTROL_ROUTES`), sense enviar-hi el vídeo ni els peers. Vegeu
[`warp-tunnel.md`](warp-tunnel.md).

[issue #601]: https://github.com/outpace-stream/outpace-engine/issues/601
[PR #605]: https://github.com/outpace-stream/outpace-engine/pull/605

## Configuració

A **Configuració > Motor AceStream** es pot veure:

- si hi ha un motor extern detectat i la seva adreça,
- si el motor intern està aturat, iniciant-se o en marxa,
- el port i la versió del motor intern,
- un botó per iniciar/aturar el motor intern,
- un botó per tornar a comprovar el motor extern,
- un popup de llicències i codi font.

Cada 30 segons, mentre hi ha un canal actiu, els logs mostren una línia com:

```text
Canal 0123456789ab: phase=playing stalled=false idle=120ms peers=6 bitrate=4800 kbps reconnects=0 stale=0 gaps=0 bad=0
```

Si `stalled=true` i `idle_ms` puja, el motor no està rebent mitja i el problema és
del swarm o de la xarxa. Si `stalled=false` i `idle_ms` és baix, el motor sí que
envia dades i cal mirar el reproductor o la xarxa local de la TV. Els comptadors
`stale`, `gaps` i `bad` indiquen quantes vegades el motor ha hagut de reconstruir
el pool, saltar-se un tros o rebutjar un peer.

## Llicències

El motor és **AGPL-3.0-or-later**. ASLTV també es distribueix sota
**AGPL-3.0-or-later**. Els textos complets i les URL de codi font són a:

- `LICENSE`
- `NOTICE.md`
- `app/src/main/assets/licenses/agpl-3.0.txt`
- el popup **Configuració > Motor AceStream > Llicències**

Abans de publicar una APK, la URL `ASLTV_SOURCE_URL` de `LicenseInfo.kt` ha de
ser la URL pública real del codi font d'aquella versió.

## Límits

- Només contingut públic i no xifrat; els streams premium no són compatibles.
- L'arrencada en fred pot trigar 20-60 segons.
- Algunes xarxes bloquegen P2P o el port de peers.
- En Android 10+ el binari s'executa amb el linker del sistema; alguns
  fabricants poden bloquejar aquesta execució.
- L'APK inclou els tres binaris, així que augmenta de mida.
