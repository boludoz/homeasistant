# Casa: kiosco de Home Assistant para tablets Android x86

App de pantalla completa con GeckoView 144 (motor de Firefox), la última versión publicada para x86 de 32 bits.
Requiere Android 8 o superior.

- Busca Home Assistant en la red local (última dirección, mDNS y escaneo de puertos) y abre `/casa`.
- Tras 60 segundos sin uso deja la pantalla en negro; se enciende al pasar la mano o tocarla.
- Menú: 5 toques en la esquina superior izquierda.

La página y el tiempo se cambian en `app/build.gradle` (`HA_PATH`, `SCREEN_SECONDS`).

APK listo para instalar: [release/Casa-x86.apk](release/Casa-x86.apk)

Compilar: `./gradlew assembleRelease` (JDK 17 o superior y SDK de Android 37).

Estado: el buscador está probado en PC; la app todavía no se probó en un dispositivo Android.
