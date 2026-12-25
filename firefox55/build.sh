#!/bin/bash
# Uso: APKTOOL=/ruta/apktool.jar ANDROID_HOME=/ruta/sdk firefox55/build.sh   → release/Casa-x86.apk
set -euo pipefail
cd "$(dirname "$0")"; OUT=build; BT=$ANDROID_HOME/build-tools/37.0.0
JAR=$ANDROID_HOME/platforms/android-37.0/android.jar
rm -rf $OUT/src $OUT/cls $OUT/dex; mkdir -p $OUT/cls $OUT/dex ../release
FF=$OUT/fennec.apk
[ -f $FF ] || curl -fL -o $FF https://archive.mozilla.org/pub/mobile/releases/55.0.2/android-x86/multi/fennec-55.0.2.multi.android-i386.apk
java -jar "$APKTOOL" d -f -o $OUT/src $FF
python3 patch.py $OUT/src icon.png
javac -nowarn --release 8 -cp $JAR -d $OUT/cls src/com/casa/kiosk/*.java
$BT/d8 --release --min-api 15 --lib $JAR --output $OUT/dex $(find $OUT/cls -name '*.class')
# apktool convierte el dex en smali para poder unirlo en un solo classes.dex (Android 4 no admite varios)
(cd $OUT/dex && zip -q k.zip classes.dex && java -jar "$APKTOOL" d -f -o k k.zip)
cp -r $OUT/dex/k/smali/* $OUT/src/smali/
java -jar "$APKTOOL" b -o $OUT/u.apk $OUT/src
$BT/zipalign -f 4 $OUT/u.apk $OUT/a.apk
$BT/apksigner sign --ks ../kiosk.jks --ks-pass pass:casakiosk --min-sdk-version 15 --out ../release/Casa-x86.apk $OUT/a.apk
rm -f ../release/*.idsig; ls -l ../release
