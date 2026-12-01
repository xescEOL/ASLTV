# Avisos de llicència i codi font

ASLTV es distribueix sota la **GNU Affero General Public License, versió 3 o
posterior** (`AGPL-3.0-or-later`). El text complet és al fitxer `LICENSE`.

## Motor AceStream inclòs

- Projecte: **Outpace Engine**
- Base: commit `6d0b8b982a6c7ecd9740d6f50d76f4797bb57c80` de `main`
  (30/11/2026), que inclou les correccions **#605**, **#607**, **#608**,
  **#609** i **#611**.
- Correccions afegides: **#626** (redescoberta amb un sol upstream),
  **#629** (failover del catàleg), **#634** (sonda abans de substituir
  un peer), **#635** (estalvi d'allocacions) i els pedaços locals
  `OUTPACE_CATALOG_PROXY` / `OUTPACE_CONTROL_ROUTES` (només el control
  seleccionat passa pel túnel).
- Versió mostrada per ASLTV: **1.4.0+fix634.3**
- Llicència: **AGPL-3.0-or-later**
- Codi font:
  https://github.com/outpace-stream/outpace-engine/tree/6d0b8b982a6c7ecd9740d6f50d76f4797bb57c80
- Els binaris `outpace-arm64-v8a`, `outpace-armeabi-v7a` i `outpace-x86_64`
  són un build d'aquesta base amb les correccions descrites a
  `docs/outpace-1.6.0.md`. El pedaç complet és a
  `docs/engine/asltv-1.6.0.patch`.
- Les sumes SHA-256 dels binaris inclosos es verifiquen a `EngineAssets.kt`.

## Túnel WARP selectiu

- **wireproxy** (`windtf/wireproxy`), llicència **ISC**. Codi font:
  https://github.com/windtf/wireproxy/tree/e00074911d2e8b23bac6b74703fa1a2b522cff2b
- S'executa com a procés local i només rep el trànsit de control
  seleccionat per Outpace; els peers, el vídeo i la resta del trànsit van
  directes.
- **Cloudflare WARP** és un servei de tercers. ASLTV no hi està afiliat;
  el registre automàtic utilitza el contracte del client Android de
  Cloudflare i pot deixar de funcionar si el servei canvia.
- Detalls a `docs/warp-tunnel.md`. La llicència de wireproxy és a
  `app/src/main/assets/licenses/wireproxy-LICENSE.txt`.

## Altres components

- **NewPipe Extractor**: GPL-3.0. Codi font:
  https://github.com/TeamNewPipe/NewPipeExtractor
- **Bouncy Castle**: llicència Bouncy Castle (estil MIT), per a X25519.
- **AndroidX / Media3 / ExoPlayer / Hilt / OkHttp / Gson / Coil**: Apache-2.0.
- Les llicències completes dels components i les seves versions s'inclouen a
  l'APK i a la pantalla **Configuració > Motor AceStream > Llicències**.

## Codi font d'ASLTV

El codi font complet d'ASLTV corresponent a aquesta versió s'ha de publicar a:

```
https://github.com/xesc/asltv
```

Si aquesta URL no és la definitiva, cal actualitzar-la a `LicenseInfo.kt` i a
aquest fitxer abans de distribuir l'APK.

## Nota

Aquest fitxer és un resum pràctic, no assessorament legal. Abans de distribuir
comercialment l'aplicació o de preinstal·lar-la en dispositius, cal revisar les
obligacions de l'AGPLv3 amb un professional.
