# Outpace amb les correccions de peers endarrerits (#601)

> Aquest document descriu el motor de la **1.5.2**. Per a la 1.6.0, que
> parteix d'una base més nova, afegeix #626/#629/#634/#635 i el proxy de
> catàleg selectiu, vegeu [`outpace-1.6.0.md`](outpace-1.6.0.md).

ASLTV 1.5.2 inclou un binari d'Outpace compilat del commit
`39f2d68e3bcb60b7d708abbda587a8a7b8c73c30` de `main`
(30/11/2026). Incorpora:

- **#605**: quan el pool d'upstreams és ple, substitueix els peers que
  s'han quedat enrere respecte del cursor i del cap corroborat per peers
  més frescos. Això evita que el cursor segueixi un peer lent, que el
  coixí d'arrencada es buidi i que el canal es talli al cap de pocs minuts.
- **#608**: una peça descarregada que no es pot publicar (per exemple, amb
  capçaleres de peça inconsistents) ja no es torna a demanar en cada tick
  de retransmissió. Això treu moltes línies `re-requesting ...` i estalvia
  amplada de banda en canals amb molt de moviment.
- **#609**: ajustos al reemplaçament de #605. Quan el swarm no té res més
  fresc, espacia els reemplaçaments (640/960 s en lloc de cada 320 s), no
  dona el slot a un candidat pitjor que el peer expulsat i limita el cap
  que poden inflar hosts col·lusionats.
- **#607**: `/streams/{id}/status` inclou un objecte `lag` amb
  `head_pieces` i `head_ms`, per veure quant s'ha quedat enrere el pool.
- **#591**: anuncia les peces noves als peers del pool (reciprocitat).
- **#599**: no torna a demanar peces ja completes per davant del cursor.
- **#604**: el cap corroborat compta un vot per host, no per socket.

## Canvi local d'ASLTV

A més, ASLTV aplica aquest ajustament al codi d'Outpace:

```diff
-const CATALOG_HOST_TIMEOUT: Duration = Duration::from_secs(4);
+const CATALOG_HOST_TIMEOUT: Duration = Duration::from_millis(1500);
-const CATALOG_LOOKUP_DEADLINE: Duration = Duration::from_secs(16);
+const CATALOG_LOOKUP_DEADLINE: Duration = Duration::from_secs(7);
```

Motiu: en xarxes on els hosts del catàleg AceStream estan bloquejats, cada
arrencada en fred esperava fins a ~16 s abans de provar el descriptor
desat o el fallback BEP-9. Amb 1,5 s per host, la comprovació falla molt
abans i el descriptor desat es pot fer servir abans.

El timeout no desactiva el catàleg: si un host respon dins del termini,
es continua utilitzant la resposta fresca.

També s'ha ajustat el pressupost de connexió d'un peer:

```diff
-const CONNECT_TIMEOUT: Duration = Duration::from_secs(3);
+const CONNECT_TIMEOUT: Duration = Duration::from_millis(1500);
```

El pressupost de 3 s cobreix TCP + handshake BitTorrent + intercanvi de
finestra. Amb molts peers morts o lents, cada intent podia ocupar 3 s
sencers i endarrerir un peer sa (issue #253). Amb 1,5 s s'alliberen els
slots abans; els peers molt lents es descarten, però hi ha 16 intents en
paral·lel i el motor torna a provar candidats.

## Compilació

```text
Rust 1.100.1
NDK 27.0.11718014 (API 21)
perfils release, sense LTO (binaris posteriorment strip)
targets: aarch64-linux-android, armv7-linux-androideabi, x86_64-linux-android
```

## Codi font

- Commit base:
  https://github.com/outpace-stream/outpace-engine/tree/39f2d68e3bcb60b7d708abbda587a8a7b8c73c30
- Llicència: AGPL-3.0-or-later.
- Els binaris inclosos a l'APK són build d'aquest commit amb l'ajustament
  de timeout indicat més amunt.
