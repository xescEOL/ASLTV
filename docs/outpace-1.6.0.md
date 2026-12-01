# Outpace 1.6.0: motor intern amb proxy de control selectiu

ASLTV 1.6.0 inclou **Outpace 1.4.0+fix634.3**, un build propi sobre el
commit `6d0b8b982a6c7ecd9740d6f50d76f4797bb57c80` de `main`
(30/11/2026).

La base ja porta les correccions **#605**, **#607**, **#608**, **#609** i
**#611**. A sobre s'han aplicat:

- **#626** (`9bb2119`): redescoberta quan l'únic upstream conegut
  s'encalla.
- **#629** (`6667cd9`, `e42808f`): failover del catàleg després d'una
  resposta no usable.
- **#634** (`96808ae`, `7743519`, `fec62e2`): sonda abans de substituir
  un upstream actiu.
- **#635** (`b267ff3`): menys allocacions al planificador.

## Pedaç local: proxy de control

ASLTV afegeix dues variables d'entorn:

- `OUTPACE_CATALOG_PROXY`: SOCKS5 local de wireproxy.
- `OUTPACE_CONTROL_ROUTES`: fitxer de dominis/IPs/CIDRs que poden usar
  aquest proxy.

Els peers, els trackers, el DHT, les metadades BEP-9 i els segments de
vídeo continuen directes.

```diff
+static CATALOG_PROXY: OnceLock<ProxyEndpoint> = OnceLock::new();
+
+pub fn install_catalog(endpoint: ProxyEndpoint) { ... }
+
+pub(crate) async fn connect_catalog(...) {
+    if let Some(proxy) = catalog_proxy() {
+        // Només si el destí és a la llista de control.
+        if control_routes::allows_ip(/* ... */) {
+            match proxy.connect(catalog_target(endpoint), HANDSHAKE_TIMEOUT).await {
+                Ok(stream) => return Ok(stream),
+                Err(error) => { /* log i camí directe */ }
+            }
+        }
+    }
+    // camí directe o OUTPACE_PROXY general, sense canvis
+}
+```

`connect_host` (emprada per `engine_http` i `catalog_register`) i
`http_fetch::open_control` (descriptor/playlist inicial i search) fan la
mateixa comprovació. Si el proxy local no respon, cauen al camí directe.

### Allowlist dinàmica de control

`OUTPACE_CONTROL_ROUTES` apunta a `filesDir/warp/control-routes.txt`, que
genera l'app a partir de la plantilla JSON i del feed de
`hayahora.futbol`. Outpace en fa la comprovació de domini/IP/CIDR i només
envia pel proxy els destins que hi apareixen. El fitxer es recarrega quan
canvia el `mtime`.

Passen per aquest proxy:

- el catàleg (`connect_catalog`),
- les crides HTTP d'`engine_http` (search/APIs),
- el registre de broadcast,
- el descriptor/playlist inicial de `stream_info_from_transport_url` i
  `transport_bytes_from_url`.

Els segments HLS/VOD, els peers TCP, els trackers UDP, el DHT i les
metadades BEP-9 continuen directes.

El pedaç complet és a
[`docs/engine/asltv-1.6.0.patch`](engine/asltv-1.6.0.patch) (inclou també
les correccions d'Outpace).

## Binaris

| ABI | SHA-256 |
|---|---|
| arm64-v8a | `bf6ec8d002a769f9374f0c1886ce41fa7b6ec8d8819535757a6ab83ffd4218ad` |
| armeabi-v7a | `c06c4dbd6cba6e8e5a2ece37894323bd61a6e8f61ce12e4f5274654173632a75` |
| x86_64 | `93317ab0d8155f976e149a213a5bba689afdfbd583c87f1466f89fa7e8b9ab01` |

## Codi font

- Base:
  https://github.com/outpace-stream/outpace-engine/tree/6d0b8b982a6c7ecd9740d6f50d76f4797bb57c80
- Pedaç:
  [`docs/engine/asltv-1.6.0.patch`](engine/asltv-1.6.0.patch)
- Llicència: AGPL-3.0-or-later.

El túnel WARP selectiu es documenta a [`warp-tunnel.md`](warp-tunnel.md).
