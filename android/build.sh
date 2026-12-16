#!/usr/bin/env bash
# Build the Varg wallpaper APK without Gradle: aapt2 + javac + d8 + apksigner.
set -euo pipefail
cd "$(dirname "$0")"
SDK=$HOME/Android/Sdk; BT=$SDK/build-tools/36.0.0; JAR=$SDK/platforms/android-36/android.jar
export JAVA_HOME=$(mise where java@temurin-21.0.13.1+2.0.LTS); export PATH=$JAVA_HOME/bin:$PATH
rm -rf build; mkdir -p build/classes build/dex
mkdir -p build/res && cp -r res/drawable res/values res/xml res/layout res/drawable-nodpi build/res/
$BT/aapt2 compile --dir build/res -o build/res.zip
$BT/aapt2 link -o build/base.apk -I $JAR --manifest AndroidManifest.xml -A assets -0 mp4 -0 png build/res.zip
javac --release 17 -nowarn -classpath $JAR -d build/classes $(find src -name '*.java')
$BT/d8 --release --min-api 34 --lib $JAR --output build/dex $(find build/classes -name '*.class')
cp build/base.apk build/unsigned.apk
(cd build/dex && zip -q ../unsigned.apk classes.dex)
$BT/zipalign -f -p 4 build/unsigned.apk build/aligned.apk
[ -f varg.keystore ] || keytool -genkeypair -keystore varg.keystore -storepass varg-local -alias varg \
  -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Varg" >/dev/null 2>&1
$BT/apksigner sign --ks varg.keystore --ks-pass pass:varg-local --out varg.apk build/aligned.apk
echo "built $(du -h varg.apk | cut -f1) varg.apk"
