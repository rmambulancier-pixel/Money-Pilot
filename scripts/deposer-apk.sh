#!/usr/bin/env bash
# Dépose l'APK compilé ici dans un brouillon de Release, invisible du public. Ne lance PAS la signature : elle consomme une minute
# GitHub Actions et attend l'accord explicite de Mickaël. Usage : scripts/deposer-apk.sh, après ./gradlew assembleRelease
set -euo pipefail
cd "$(dirname "$0")/.."
depot=rmambulancier-pixel/Money-Pilot
apk=app/build/outputs/apk/release/app-release-unsigned.apk
stop() { echo "Arrêt : $1" >&2; exit 1; }

[ -f "$apk" ] || stop "aucun APK non signé. Lancer ./gradlew assembleRelease."
[ -z "$(git status --porcelain)" ] || stop "modifications non commitées : l'APK ne correspondrait à aucun commit."
[ "$(stat -c %Y "$apk")" -ge "$(git log -1 --format=%ct)" ] || stop "APK plus ancien que le dernier commit : recompiler."
branche=$(git rev-parse --abbrev-ref HEAD)
commit=$(git rev-parse HEAD)
[ "$(git ls-remote origin "refs/heads/$branche" | cut -f1)" = "$commit" ] || stop "branche $branche non poussée."
tag=v$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts | head -1)
[ -z "$(git ls-remote origin "refs/tags/$tag")" ] || stop "$tag est déjà publié."
[ -z "$(gh api "repos/$depot/releases?per_page=100" --jq ".[] | select(.tag_name==\"$tag\") | .id")" ] || stop "une Release ou un brouillon $tag existe déjà."

somme=$(sha256sum "$apk" | cut -d' ' -f1)
id=$(gh api -X POST "repos/$depot/releases" -f tag_name="$tag" -f target_commitish="$commit" -f name="MoneyPilot ${tag#v}" \
  -f body="APK non signé, en attente de signature." -F draft=true --jq .id)
gh api -X POST -H "Content-Type: application/vnd.android.package-archive" --input "$apk" \
  "https://uploads.github.com/repos/$depot/releases/$id/assets?name=non-signe.apk" --jq '"Déposé : \(.name), \(.size) octets"'
cat <<FIN
Brouillon $id, $tag, commit ${commit:0:7}, SHA-256 $somme
Après accord explicite :
gh api -X POST repos/$depot/actions/workflows/build-apk.yml/dispatches -f ref=$branche -f 'inputs[tag]=$tag' -f 'inputs[sha256]=$somme'
FIN
