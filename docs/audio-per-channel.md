# Memòria d'àudio per canal

ASLTV recorda l'última ràdio i el delay que has configurat per a cada canal
del **reproductor intern**.

## Funcionament

1. Reprodueixes un canal intern (IPTV/HLS/MP3).
2. Obre el selector d'àudio i tries una ràdio externa o una de YouTube.
3. Ajustes el delay amb el control habitual, de **-15 a 180 segons**:
   - **0**: sense retard.
   - **1 a 180**: s'endarrereix l'àudio auxiliar (ràdio o YouTube).
   - **-1 a -15**: s'endarrereix el vídeo del canal.
4. ASLTV guarda per a aquell canal:
   - la ràdio triada,
   - l'URL o l'identificador de la font,
   - el delay.
5. Quan tornes a obrir el mateix canal, apareix un diàleg:

```text
A: Àudio del canal
B: RAC1 · 23s
```

- **A** deixa l'àudio original del canal. La preferència no s'esborra.
- **B** aplica la ràdio guardada i el seu delay.

Els valors negatius funcionen pausant el reproductor principal; els positius,
pausant el reproductor auxiliar. Per recuperar el retard, el reproductor
corresponent es posa a 2x fins a arribar al zero. En canviar de signe, primer
s'elimina tot el retard anterior i després s'aplica el nou.

Si tries una altra ràdio, se substitueix la preferència anterior. Si canvies el
delay mentre la ràdio és activa, també s'actualitza la preferència.

## On es guarda

Tot es guarda localment amb **DataStore**, sota la clau
`channel_audio_profiles`. No es guarda res al JSON ni a la base de dades de
canals.

La clau del canal és el nom sense banderes ni diferències de majúscules. Així,
diversos mirrors del mateix canal comparteixen la preferència. Si no hi ha nom,
s'usa la URL.

## YouTube

Si la ràdio guardada és de YouTube, la comprovació del directe no es fa en
obrir el canal. Només es fa si tries l'opció **B**. Si el directe ja no està
actiu, es mostra un error i es manté l'àudio original del canal.

## Abast

Aquesta memòria s'aplica només als canals que reprodueix ASLTV internament:

- canals IPTV/HLS/MP3,
- AceStream reproduït internament mitjançant un proxy HTTP local.

El retard de vídeo negatiu funciona amb qualsevol font que passi pel reproductor
intern (HLS, DASH, TS o progressiu). En HLS depèn de la finestra DVR del canal.

**No s'aplica als AceStream que s'obren amb una app externa**, perquè ASLTV no
controla aquell reproductor ni pot barrejar-hi la ràdio o aplicar-hi el delay.

## Limitacions

- No hi ha encara un botó per esborrar la preferència des de la interfície; es
  pot substituir seleccionant una altra ràdio.
- Si la ràdio guardada ja no existeix a la llista, l'opció B mostra un error i
  no canvia l'àudio.
- Si el directe de YouTube guardat ja no està actiu, l'opció B mostra un error.
- El diàleg encara no s'ha provat visualment en una TV real; sí que compilen i
  passen els tests de clau, serialització i persistència del model.
