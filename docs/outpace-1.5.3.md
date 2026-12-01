# Outpace 1.5.3: motor intern

> Aquest document descriu el motor de la **1.5.3**. Per a la 1.6.0, que
> afegeix el proxy de catàleg selectiu, vegeu
> [`outpace-1.6.0.md`](outpace-1.6.0.md).

ASLTV 1.5.3 inclou **Outpace 1.4.0+fix634.1**, un build propi sobre el
commit `6d0b8b982a6c7ecd9740d6f50d76f4797bb57c80` de `main`
(30/11/2026). Aquesta base ja porta les correccions #605, #607, #608,
#609 i #611.

## Correccions afegides

- **#626** (`9bb2119`): si l'únic upstream conegut s'encalla i entra en
  cooldown, es dispara una redescoberta a la DHT en lloc d'esperar només
  el reintent del mateix peer. Pensat per a swarms pobres on un sol
  upstream pot deixar el canal sense avançar.
- **#629** (`6667cd9`, `e42808f`): el catàleg continua provant altres
  hosts si un respon amb un descriptor autenticat però malmès o d'un
  altre swarm, en lloc de quedar-se amb el primer resultat no usable.
- **#634** (`96808ae`, `7743519`, `fec62e2`): abans de substituir un
  upstream actiu, se'n sondeja un altre pel mateix pressupost de
  connexions. El canvi només es fa si el candidat és més fresc, cobreix
  el cursor i està desbloquejat; si no, l'upstream actual es manté. Això
  evita el temps per sota de capacitat que provocaven les substitucions
  massa agressives.
- **#635** (`b267ff3`): deixa de construir el conjunt d'adreces actives
  en torns de planificació que no calculen cap reintent. És una millora
  petita de CPU i allocacions.

Aquestes correccions són les úniques que s'han afegit a la base. No s'ha
incorporat la resta de `main` (resolvers oberts, bundles, BEP-44 i noms
`key:`) perquè són funcions que ASLTV no utilitza i que només afegirien
superfície de codi.

## Timeouts

No s'ha retallat cap timeout respecte d'Outpace. Amb les consultes
esglaonades de #611, els quatre hosts del catàleg comencen en
0/0,75/1,5/2,25 s i, si tots estan bloquejats, fallen als ~6,25 s. A
partir d'aquí la caiguda es recorda i els canals amb descriptor desat
arranquen sense esperar. Mantenir els 4 s per host i els 16 s totals
preserva la classificació de respostes lentes (per exemple, un host que
triga 3 s a retornar un error del catàleg) i evita descartar peers
vàlids en xarxes mòbils lentes.

## Compilació

```text
Rust 1.100.1
NDK 27.0.11718014 (API 21)
perfils release, sense LTO (binaris posteriorment strip)
targets: aarch64-linux-android, armv7-linux-androideabi, x86_64-linux-android
```

## Codi font

- Base:
  https://github.com/outpace-stream/outpace-engine/tree/6d0b8b982a6c7ecd9740d6f50d76f4797bb57c80
- Pedaç complet (correccions #626/#629/#634/#635):
  [`docs/engine/asltv-1.5.3.patch`](engine/asltv-1.5.3.patch)
- Llicència: AGPL-3.0-or-later.

## Binaris

| ABI | SHA-256 |
|---|---|
| arm64-v8a | `ec6075b30868531fb2ba2f6cf237bfecf275294387ef35fba86ac83b42059016` |
| armeabi-v7a | `beb34295339e69bdd5db951b6863ffabf34dadc4333235024aa801b54567ab3c` |
| x86_64 | `65e39e40bbba4fad6e3c88633eeab4a25b765aca311a58e1def935590865ec42` |

Les sumes es verifiquen després d'extreure els binaris de l'APK
(`EngineAssets.kt`).
