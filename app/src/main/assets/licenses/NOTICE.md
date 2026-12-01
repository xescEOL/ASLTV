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
  un peer) i **#635** (estalvi d'allocacions).
- Versió mostrada per ASLTV: **1.4.0+fix634.1**
- Llicència: **AGPL-3.0-or-later**
- Codi font:
  https://github.com/outpace-stream/outpace-engine/tree/6d0b8b982a6c7ecd9740d6f50d76f4797bb57c80
- Els binaris `outpace-arm64-v8a`, `outpace-armeabi-v7a` i `outpace-x86_64`
  són un build d'aquesta base amb les correccions descrites a
  `docs/outpace-1.5.3.md`. El pedaç complet és a
  `docs/engine/asltv-1.5.3.patch`.
- Les sumes SHA-256 dels binaris inclosos es verifiquen a `EngineAssets.kt`.

## Altres components

- **NewPipe Extractor**: GPL-3.0. Codi font:
  https://github.com/TeamNewPipe/NewPipeExtractor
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
