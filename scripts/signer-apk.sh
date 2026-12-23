#!/usr/bin/env bash
# Contrôle puis signe un APK compilé hors de GitHub. Ne signe rien si un seul contrôle échoue.
# Usage : signer-apk.sh <apk non signé> <sha-256 attendu> <version> <versionCode> <apk signé>
# Environnement : KS (magasin de clés), KS_PASS, KEY_ALIAS, KEY_PASS, CERT (SHA-256 du certificat, en minuscules sans « : »).
set -euo pipefail
apk=$1 attendu=$2 version=$3 code=$4 sortie=$5
stop() { echo "::error::$1"; exit 1; }

outils=$(find "$ANDROID_HOME/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -1)
[ -x "$outils/apksigner" ] || stop "Outils Android introuvables."

[[ "$attendu" =~ ^[0-9a-f]{64}$ ]] || stop "SHA-256 attendu : 64 caractères hexadécimaux en minuscules."
recu=$(sha256sum "$apk" | cut -d' ' -f1)
[ "$recu" = "$attendu" ] || stop "Fichier différent de celui annoncé (SHA-256 $recu)."

# Lu en entier avant tout tri : un grep qui s'arrête tôt couperait aapt2 et ferait échouer le script.
infos=$("$outils/aapt2" dump badging "$apk")
[[ "$infos" == "package: name='app.moneypilot' versionCode='$code' versionName='$version' "* ]] || stop "Paquet ou version inattendus : ${infos%%$'\n'*}"
[[ "$infos" != *application-debuggable* ]] || stop "APK de débogage refusé."
if "$outils/apksigner" verify "$apk" > /dev/null 2>&1; then stop "APK déjà signé."; fi
"$outils/zipalign" -c -P 16 4 "$apk" > /dev/null || stop "APK mal aligné."

"$outils/apksigner" sign --ks "$KS" --ks-key-alias "$KEY_ALIAS" --ks-pass env:KS_PASS --key-pass env:KEY_PASS \
  --v4-signing-enabled false --out "$sortie" "$apk"

certs=$("$outils/apksigner" verify --print-certs "$sortie")
empreintes=$(grep -o 'certificate SHA-256 digest: [0-9a-f]*' <<< "$certs" | sed 's/.*: //' | sort -u)
if [ "$empreintes" != "$CERT" ]; then rm -f "$sortie"; stop "Certificat inattendu : $empreintes"; fi
echo "APK signé, certificat vérifié."
