# Casa: kiosco de Home Assistant para tablets Android 4 x86

App de pantalla completa con el motor de Firefox 55.0.2 embebido (última versión compatible con Android 4.0).

**APK: [release/Casa-x86.apk](release/Casa-x86.apk)** (Intel x86 de 32 bits, Android 4.0.3 o superior)

- Abre `http://192.168.1.89:5050/casa` (AppDaemon / HADashboard). Si no responde, busca el panel o Home Assistant en la red actual, incluidos los hotspots de iPhone (172.20.10.x) y Android (192.168.43.x u otra).
- No se bloquea ni se suspende. Tras 2 minutos sin uso queda en negro; se enciende al tocarla, moverla o pasar la mano.
- Menú: 5 toques en la esquina superior izquierda.

Estado: instala y abre en Android 4.4 emulado; falta confirmar la carga de Home Assistant.

## Código

- `firefox55/`: esta versión. `build.sh` descarga el APK oficial de Firefox 55.0.2, le integra `src/` y lo firma.
  Necesita apktool, el SDK de Android, JDK 17 o superior y una clave propia `kiosk.jks` en la raíz.
  La página y el tiempo se cambian en `Kiosk.java` (`BASE`, `PATH`, `SCREEN_SECONDS`).
- `app/`: variante para Android 5 o superior con GeckoView 144.

Versión modificada, no oficial y sin relación con Mozilla. Firefox es software libre bajo la licencia MPL 2.0:
el código original está en https://archive.mozilla.org/pub/mobile/releases/55.0.2/ y https://hg.mozilla.org.
