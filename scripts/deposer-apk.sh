#!/usr/bin/env bash
# Dépose l'APK compilé ici sur une branche de transport, que GitHub supprime après signature. Ne lance PAS la signature : elle consomme une minute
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

# Une classe créée par son nom et privée de constructeur ne se voit que sur le téléphone : contrôlée ici, avant toute minute GitHub.
export ANDROID_HOME=${ANDROID_HOME:-$(sed -n 's/^sdk\.dir=//p' local.properties 2>/dev/null)}
scripts/verifier-apk.py "$apk"

somme=$(sha256sum "$apk" | cut -d' ' -f1)
# Commit sans parent : la branche ne porte que l'APK et le commit d'origine, sans toucher aux fichiers de travail.
b_apk=$(git hash-object -w "$apk")
b_commit=$(printf '%s\n' "$commit" | git hash-object -w --stdin)
arbre=$(printf '100644 blob %s\tcommit\n100644 blob %s\tnon-signe.apk\n' "$b_commit" "$b_apk" | git mktree)
depose=$(git commit-tree "$arbre" -m "APK non signé $tag, à signer")
git push -q --force origin "$depose:refs/heads/claude/apk-$tag"
cat <<FIN
Déposé sur claude/apk-$tag : commit ${commit:0:7}, SHA-256 $somme
Après accord explicite :
gh api -X POST repos/$depot/actions/workflows/build-apk.yml/dispatches -f ref=$branche -f 'inputs[tag]=$tag' -f 'inputs[sha256]=$somme'
FIN
