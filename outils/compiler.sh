#!/bin/bash
# Lance les tests de l'application et compile l'APK. À lancer depuis Git Bash : outils/compiler.sh [dossier des captures]
# Les outils Android refusent les accents du chemin : la compilation se fait dans une copie, hors du projet.
set -euo pipefail
cd "$(dirname "$0")/.."
copie="$HOME/.compilation/sentinelle"
export JAVA_HOME="${JAVA_HOME_21:-/c/Program Files/Eclipse Adoptium/jdk-21.0.13.10002-hotspot}"
[ -n "${1:-}" ] && export CAPTURES="$1"
mkdir -p "$copie/app"
for element in gradle gradlew build.gradle.kts settings.gradle.kts gradle.properties app/build.gradle.kts app/src; do
  rm -rf "${copie:?}/$element"
  cp -r "android/$element" "$copie/$element"
done
[ -f "$copie/local.properties" ] || printf 'sdk.dir=%s\n' "$(cygpath -m "$LOCALAPPDATA/Android/Sdk")" > "$copie/local.properties"
(cd "$copie" && ./gradlew testDebugUnitTest assembleRelease --console=plain -q)
mkdir -p android/app/build && cp "$copie/app/build/outputs/apk/release/app-release.apk" android/app/build/sentinelle.apk
echo "APK : android/app/build/sentinelle.apk"
