#!/bin/bash
# Publie l'APK de la version inscrite dans android/app/build.gradle.kts, une fois le code envoyé sur main.
# L'application signale cette version à sa prochaine ouverture. Depuis Git Bash : outils/publier-apk.sh "Les nouveautés"
set -euo pipefail
cd "$(dirname "$0")/.."
depot=masktell/Sentinelle

version=v$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' android/app/build.gradle.kts)
[ -z "$(git status --porcelain)" ] || { echo "Des changements ne sont pas enregistrés." >&2; exit 1; }
git fetch -q origin
[ "$(git rev-parse HEAD)" = "$(git rev-parse origin/main)" ] || { echo "Le code n'est pas celui de main sur GitHub." >&2; exit 1; }
if gh release view "$version" -R "$depot" >/dev/null 2>&1; then
  echo "$version est déjà publiée : augmentez versionCode et versionName." >&2; exit 1
fi

outils/compiler.sh

travail=$(mktemp -d)
trap 'rm -rf "$travail"' EXIT
cp android/app/build/sentinelle.apk "$travail/sentinelle.apk"
unzip -q "$travail/sentinelle.apk" -d "$travail/contenu"
# Dossier personnel du PC, adresse mail de Git, clés d'API, lien pCloud : rien de cela ne doit y être.
utilisateur=$(basename "$HOME")
{
  printf '%s\n' "Users/$utilisateur" "Users\\$utilisateur" "sk-ant-"
  git config user.email
} > "$travail/interdits"
if grep -raqF -f "$travail/interdits" "$travail/contenu" ||
  grep -raqE 'AIza[A-Za-z0-9_-]{30}|pu[bp]link[^"]{0,12}code=[A-Za-z0-9_-]{8,}' "$travail/contenu"; then
  echo "PUBLICATION BLOQUÉE : une donnée personnelle est dans l'APK." >&2
  exit 1
fi

gh release create "$version" "$travail/sentinelle.apk" -R "$depot" --target "$(git rev-parse HEAD)" \
  --title "Version ${version#v}" --notes "${1:-Nouvelle version.}"
