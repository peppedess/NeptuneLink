# NeptuneLink

Elegoo Neptune 3 Pro in Wi-Fi con una **Seeed XIAO ESP32-S3** collegata alla porta USB-C della stampante, più un'app Android per gestirla.

```
firmware/NeptuneLink/   firmware della XIAO (Arduino, core esp32 3.3.x)
app/                    app Android (Kotlin, Compose, Material 3 Expressive)
installer/              pagina "Installa" (ESP Web Tools) pubblicata su GitHub Pages
.github/workflows/      una build = firmware + APK + Release + pagina Installa
```

## Prima volta

1. **GitHub → Settings → Pages → Source: GitHub Actions** (una volta sola).
2. Ogni push su `main` crea la Release `v1.0.N` con l'APK e il firmware, e aggiorna la pagina Installa:
   `https://peppedess.github.io/NeptuneLink/`
3. Dal PC (Chrome/Edge) apri la pagina Installa, collega la XIAO e premi **Installa**.
4. Installa l'APK sul telefono → **Configura una XIAO nuova** → Wi-Fi di casa.
5. Collega la XIAO alla USB-C della stampante e accendila.

## App

- Trova la stampante da sola (mDNS `_neptunelink._tcp`)
- **Condividi → NeptuneLink** da qualsiasi app (File, Drive, Telegram…) per caricare un G-code e stamparlo
- Live Update con avanzamento, tempo rimanente e temperature (Android 16+), con Pausa/Annulla
- Avviso di fine stampa anche con l'app chiusa (controllo ogni 15 min)
- Riquadro nelle Impostazioni rapide
- Preriscaldo PLA/PETG, comandi, console, arresto di emergenza
- **Aggiorna firmware** con un tocco (scarica dalla Release e lo manda alla XIAO via Wi-Fi)

## Dal PC

OrcaSlicer / PrusaSlicer → stampante fisica → host **OctoPrint**, indirizzo `neptune.local`, API key qualsiasi.

## Alimentazione della XIAO

La porta USB della stampante di solito non alimenta la XIAO. Se il LED resta spento con la stampante accesa,
alimentala dal pin **5V + GND** con un alimentatore USB 5 V.
