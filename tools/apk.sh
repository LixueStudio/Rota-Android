#!/bin/bash
# Builds the APK with the SDK's own tools and Android Studio's Kotlin compiler: no downloads, ~20 s.
#   bash tools/apk.sh debug      -> build/rota-debug.apk   (com.rota.browser.debug, inspectable)
#   ROTA_ID=com.rota.browser.prova bash tools/apk.sh release   -> the same, installable next to the real one
#   bash tools/apk.sh release    -> build/rota-release.apk (needs keystore.properties)
# (Opening the folder in Android Studio works too; Gradle then downloads what it needs.)
set -e
cd "$(dirname "$0")/.."
KIND="${1:-debug}"
W() { cygpath -m "$1"; }
SDK="$(W "$LOCALAPPDATA")/Android/Sdk"
BT="$SDK/build-tools/36.0.0"
AJ="$SDK/platforms/android-36/android.jar"
export JAVA_HOME="${JAVA_HOME:-/c/Program Files/Android/Android Studio/jbr}"
JAVA="$JAVA_HOME/bin/java"
K="/c/Program Files/Android/Android Studio/plugins/Kotlin/kotlinc"
O="build/$KIND"
mkdir -p "$O/gen/com/rota/browser" "$O/dex"
VC=$(sed -n "s/.*versionCode = \([0-9]*\).*/\1/p" app/build.gradle)
VN=$(sed -n "s/.*versionName = '\(.*\)'.*/\1/p" app/build.gradle)
if [ "$KIND" = debug ]; then ID=com.rota.browser.debug; DBG=true; EXTRA="--debug-mode"; else ID=${ROTA_ID:-com.rota.browser}; DBG=false; EXTRA=""; fi

sed 's/<manifest /<manifest package="com.rota.browser" /; s/${applicationId}/'$ID'/g' app/src/main/AndroidManifest.xml > "$O/AndroidManifest.xml"
"$BT/aapt2" compile --dir app/src/main/res -o "$O/res.zip"
"$BT/aapt2" link -I "$AJ" --manifest "$O/AndroidManifest.xml" --rename-manifest-package $ID --min-sdk-version 26 --target-sdk-version 36 \
  --version-code $VC --version-name "$VN" -A app/src/main/assets --java "$O/gen" --proguard "$O/aapt.pro" --auto-add-overlay $EXTRA -o "$O/base.apk" "$O/res.zip"
cat > "$O/gen/com/rota/browser/BuildConfig.java" <<J
package com.rota.browser;
public final class BuildConfig { public static final boolean DEBUG = Boolean.parseBoolean("$DBG"); public static final String VERSION_NAME = "$VN"; public static final int VERSION_CODE = $VC; }
J
"$JAVA" -Xmx1500m -cp "$(W "$K/lib/kotlin-compiler.jar")" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -nowarn -no-reflect -jvm-target 17 -kotlin-home "$(W "$K")" \
  -cp "$AJ" -d "$O/kt.jar" app/src/main/java "$O/gen"
mkdir -p "$O/jc"
"$JAVA_HOME/bin/javac" -nowarn -source 17 -target 17 -cp "$AJ" -d "$O/jc" "$O"/gen/com/rota/browser/*.java 2>/dev/null
"$JAVA_HOME/bin/jar" cf "$O/java.jar" -C "$O/jc" .
STD="$(W "$K/lib/kotlin-stdlib.jar")"
if [ "$KIND" = debug ]; then
  "$JAVA" -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --debug --min-api 26 --lib "$AJ" --output "$O/dex" "$O/kt.jar" "$O/java.jar" "$STD" > "$O/dex.log" 2>&1 || { grep -i "error" "$O/dex.log" | head -20; exit 1; }
else
  cat > "$O/rota.pro" <<'P'
-keepattributes SourceFile,LineNumberTable
-dontwarn **
P
  "$JAVA" -cp "$BT/lib/d8.jar" com.android.tools.r8.R8 --release --min-api 26 --lib "$AJ" --pg-conf "$O/aapt.pro" --pg-conf "$O/rota.pro" --pg-conf app/rota.pro --pg-map-output "$O/mapping.txt" --output "$O/dex" "$O/kt.jar" "$O/java.jar" "$STD" > "$O/dex.log" 2>&1 || { grep -i "error" "$O/dex.log" | head -20; exit 1; }
fi
cp "$O/base.apk" "$O/un.apk"
"$JAVA_HOME/bin/jar" uf "$O/un.apk" -C "$O/dex" classes.dex
"$BT/zipalign" -f -p 4 "$O/un.apk" "$O/al.apk"
if [ "$KIND" = debug ]; then
  "$JAVA" -jar "$BT/lib/apksigner.jar" sign --ks "$(W "$HOME/.android/debug.keystore")" --ks-pass pass:android --out build/rota-debug.apk "$O/al.apk"
else
  P() { sed -n "s/^$1=//p" keystore.properties | tr -d '\r'; }
  export ROTA_KS="$(P storePassword)"
  "$JAVA" -jar "$BT/lib/apksigner.jar" sign --ks "$(P storeFile)" --ks-key-alias "$(P keyAlias)" --ks-pass env:ROTA_KS --out build/rota-release.apk "$O/al.apk"
fi
ls -la "build/rota-$KIND.apk"
