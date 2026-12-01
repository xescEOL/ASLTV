# Túnel WARP selectiu

ASLTV 1.6.1 incorpora un túnel **WARP/WireGuard selectiu** per al motor
intern. No és una `VpnService` i no crea la icona de VPN d'Android: és un
`wireproxy` local que només rep el trànsit de control d'Outpace.

## Per què no és un full tunnel

El túnel no envia mai el vídeo, els peers, els trackers ni la resta de
trànsit del dispositiu. L'arquitectura és:

```text
Outpace --(control: catàleg/APIs/descriptors)--> SOCKS5 127.0.0.1:<port> --> wireproxy --> Cloudflare WARP
Outpace --(peers/trackers/DHT/vídeo)--------------------------------------> xarxa directa
Altres apps del dispositiu ----------------------------------------------> xarxa directa
```

`wireproxy` no porta `TunnelDomains`: tot el que arriba al seu SOCKS5 es
dial a través de WireGuard. La decisió de què hi arriba la fa Outpace amb
la llista dinàmica `OUTPACE_CONTROL_ROUTES`; els peers, els trackers, el
DHT i els segments de vídeo no consulten aquesta llista i continuen
directes.

## Components

- **wireproxy** (`windtf/wireproxy`, ISC): client WireGuard d'espai d'usuari
  que exposa un SOCKS5. S'executa com un procés fill de l'app, igual que
  Outpace.
- **Outpace** amb el pedaç `OUTPACE_CATALOG_PROXY` i
  `OUTPACE_CONTROL_ROUTES`: el catàleg, les APIs/search, el registre de
  broadcast i el descriptor/playlist inicial poden fer servir el SOCKS5
  local. Els segments HLS/VOD, els peers, els trackers UDP, el DHT i les
  metadades BEP-9 queden intactes. Si el proxy no respon, aquests camins de
  control cauen al camí directe.
- **WARP**: registre automàtic amb el contracte del client Android de
  Cloudflare (API `v0a5641`). No és una API oficial ni estable.

## Funcionament

- En obrir l'app, si el túnel està habilitat i no hi ha cap VPN externa
  activa, s'inicia wireproxy. No es fa cap comprovació en reproduir un
  canal.
- El commutador **Iniciar automàticament en obrir l'app** decideix només si
  el túnel s'encén sol la propera vegada que s'obre ASLTV. No arrenca ni
  atura el túnel de la sessió actual.
- Els botons **Activar túnel** / **Aturar túnel** controlen només la sessió
  actual. Pots aturar-lo ara i deixar l'arrencada automàtica activada, o
  engegar-lo manualment amb l'arrencada automàtica desactivada. Aturar el
  túnel buida `control-routes.txt`, de manera que un motor que ja estigués
  en marxa deixa de fer servir el proxy sense reiniciar-se.
- Si `ConnectivityManager` detecta una VPN externa en arrencar, ASLTV no
  inicia el túnel intern per no interferir-hi.
- El botó **Comprovar** fa un `CONNECT` SOCKS5 real a
  `api.acestream.me:80` a través de wireproxy.
- **Renovar** esborra el compte WARP local i en registra un de nou.

## Dominis i feed dinàmic

La plantilla base és `app/src/main/assets/warp/domains.json`, amb el format:

```json
{"resolver": {"api.acestream.me": ["auto"]}}
```

Inclou també les IPs dels hosts de catàleg incorporats d'Outpace
(`5.252.161.191` i `77.120.105.88`), perquè el catàleg es pugui tunnelar
encara que el motor faci servir una IP literal.

A més, l'app porta **hardcoded** el feed:

```text
https://hayahora.futbol/estado/blocked-any.txt
```

La URL no s'edita des de la interfície. Si cal canviar-la, es modifica
`WarpFeedDefaults.URLS` i es publica una versió nova. La interfície només
mostra l'estat, el nombre de regles, l'última actualització i un botó per
refrescar.

### Cache i refresc

- Es consulta en iniciar el túnel i cada **10 minuts** mentre el túnel és
  actiu. Amb el túnel aturat no es fan consultes periòdiques.
- Es guarda a `filesDir/warp/feed-cache.json`, amb ETag/Last-Modified i
  l'última llista no buida.
- Si el feed falla, va lent o no hi ha xarxa, s'usa la cache; si no n'hi ha,
  només la plantilla base.
- Un `200` amb cos buit **no esborra** l'última cache no buida.
- En canviar el feed, es reescriu `filesDir/warp/control-routes.txt` i
  Outpace recarrega el fitxer per `mtime`; no cal reiniciar el motor.

### Domains, IPs i CIDRs

El feed es neteja i es classifica línia a línia:

- dominis (amb subdominis),
- IPv4/IPv6 individuals,
- rangs CIDR.

S'accepten línies amb `http://`, `https://`, `||`, `*.` i `^` (format
AdBlock), i s'ignoren comentaris `#` i `//`. Es descarten sempre xarxes
locals i especials (`10/8`, `172.16/12`, `192.168/16`, loopback,
link-local, multicast, `*.local`). Els CIDR no s'expandeixen a regex:
Outpace fa la comprovació de pertinença amb la llista de control. Això
permet qualsevol mida de CIDR sense omplir la configuració de wireproxy.

## Seguretat i privacitat

- El SOCKS5 s'escolta només a `127.0.0.1`, en un port lliure escollit per
  l'app, i demana usuari/contrasenya aleatoris; una altra app del
  dispositiu no el pot fer servir sense conèixer les credencials.
- La clau privada WARP es guarda a l'emmagatzematge privat de l'app i no
  s'escriu mai als logs.
- WARP veu el trànsit de control (DNS i HTTP) que hi passa. No veu el
  vídeo ni els peers, perquè no hi passen.
- WARP és un servei de Cloudflare; el registre automàtic pot deixar de
  funcionar si Cloudflare canvia el contracte. L'ús per evadir bloquejos
  pot estar subjecte als termes del proveïdor i de Cloudflare.

## Compilació de wireproxy

```text
Go 1.27.4
commit e00074911d2e8b23bac6b74703fa1a2b522cff2b de windtf/wireproxy
GOOS=android
GOARCH=arm64 / arm (GOARM=7) / amd64
CGO_ENABLED=1, CC=<clang del NDK>
go build -buildmode=pie -trimpath -ldflags="-s -w" ./cmd/wireproxy
```

Android 10 o superior només executa binaris PIE des del directori privat
de l'app; per això es compila amb `-buildmode=pie` i s'invoca amb
`/system/bin/linker64` (o `linker` a 32 bits). El codi de wireproxy es
peda a `cmd/wireproxy/main.go` perquè no faci servir Landlock a Android:
el seccomp del sistema mata el procés amb `SIGSYS` en aquestes crides. El
pedaç és a
[`docs/engine/wireproxy-android-1.6.0.patch`](engine/wireproxy-android-1.6.0.patch).

Els binaris es guarden a `app/src/main/assets/warp/`. Les seves sumes
SHA-256 es verifiquen a `WarpAssets.kt` abans d'executar-los.

## Llicències

- wireproxy: ISC. Text a `assets/licenses/wireproxy-LICENSE.txt`.
- Bouncy Castle: llicència Bouncy Castle (estil MIT), per a X25519.
- Cloudflare WARP: servei de tercers; ASLTV no hi està afiliat.
