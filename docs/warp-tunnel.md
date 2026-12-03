# Túnel WARP selectiu

ASLTV 1.6.2 incorpora un túnel **WARP/WireGuard selectiu** per al motor
intern. No és una `VpnService` i no crea la icona de VPN d'Android: és un
`wireproxy` local que només rep el trànsit de control d'Outpace.

## Per què no és un full tunnel

El túnel no envia mai el vídeo, els peers, els trackers ni la resta de
trànsit del dispositiu. L'arquitectura és:

```text
Outpace --(tot el control: catàleg/APIs/registre/descriptors)--> SOCKS5 local --> wireproxy --> WARP
Outpace --(peers/trackers/DHT/vídeo)------------------------------------------> xarxa directa
Altres apps del dispositiu ---------------------------------------------------> xarxa directa
```

`wireproxy` no porta `TunnelDomains`: tot el que arriba al seu SOCKS5 es
dial a través de WireGuard. Outpace envia **tot el control** pel proxy i no
consulta cap llista de destins; els peers, els trackers, el DHT i els
segments de vídeo no passen pel proxy.

## Components

- **wireproxy** (`windtf/wireproxy`, ISC): client WireGuard d'espai d'usuari
  que exposa un SOCKS5. S'executa com un procés fill de l'app, igual que
  Outpace.
- **Outpace** amb el pedaç `OUTPACE_CATALOG_PROXY`: el catàleg, les
  APIs/search, el registre de broadcast i el descriptor/playlist inicial
  fan servir el SOCKS5 local. Els segments HLS/VOD, els peers, els trackers
  UDP, el DHT i les metadades BEP-9 queden intactes. Si el proxy no respon,
  aquests camins de control cauen al camí directe.
- **WARP**: registre automàtic amb el contracte del client Android de
  Cloudflare (API `v0a5641`). No és una API oficial ni estable.

## Funcionament

- En obrir l'app, si l'arrencada automàtica està activada i no hi ha cap
  VPN externa activa, s'inicia wireproxy. No es fa cap comprovació en
  reproduir un canal.
- El commutador **Iniciar automàticament en obrir l'app** decideix només si
  el túnel s'encén sol la propera vegada que s'obre ASLTV. No arrenca ni
  atura el túnel de la sessió actual.
- Els botons **Activar túnel** / **Aturar túnel** controlen només la sessió
  actual. Pots aturar-lo ara i deixar l'arrencada automàtica activada, o
  engegar-lo manualment amb l'arrencada automàtica desactivada. Aturar el
  túnel atura wireproxy; si el motor no té cap canal actiu, es reinicia per
  treure el proxy antic. Si hi ha un canal, continua directe i es reinicia
  quan quedi lliure.
- Quan WARP passa a **Running** i el motor intern ja estava en marxa sense
  el proxy actual, el servei consulta `/streams`. Si no hi ha cap canal
  actiu, reinicia el motor perquè agafi `OUTPACE_CATALOG_PROXY` des del
  primer moment. Si hi ha un canal, no el talla: queda en estat **WARP
  pendent** i es reinicia quan el canal acaba. El mateix criteri s'aplica si
  WARP es reinicia i canvia de port o de credencials.
- **Configuració → Motor AceStream** mostra el camí de control real:
  **túnel WARP selectiu**, **connexió directa**, **WARP pendent** o **motor
  extern**. No es dedueix només de l'estat de WARP: el motor fixa el proxy
  quan arrenca el procés.
- Si la primera arrencada falla perquè el televisor encara no té xarxa,
  ASLTV ho reintenta mentre la pantalla de canals és visible. No ho fa si
  l'usuari ha aturat el túnel manualment.
- Si `ConnectivityManager` detecta una VPN externa en arrencar, ASLTV no
  inicia el túnel intern per no interferir-hi.
- El botó **Comprovar** fa un `CONNECT` SOCKS5 real a
  `api.acestream.me:80` a través de wireproxy.
- **Renovar** esborra el compte WARP local i en registra un de nou.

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
