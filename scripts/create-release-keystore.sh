#!/usr/bin/env bash
# Erzeugt den Release-Keystore fuer signierte APK-Verteilung von PosenTracker
# (Sideload / GitHub Releases - KEIN Play Store).
#
# WICHTIG:
# - Der Keystore wird NUR lokal erzeugt und darf NIEMALS ins Git-Repo gelangen
#   (*.jks ist bereits gitignored - trotzdem vor jedem Commit `git status` pruefen).
# - Backupe die Datei verschluesselt an einem sicheren Ort (Passwort-Manager /
#   offline). Ohne diesen Key kannst du keine Updates mehr signieren:
#   Android installiert eine neue Version nur ueber eine bereits installierte
#   App, wenn die Signatur identisch ist - sonst muss die App geloescht und
#   neu installiert werden (alle lokalen Daten gehen verloren).
# Voraussetzungen: JDK 17 (keytool im PATH).
#
# Aufruf (interaktiv, Passwoerter werden abgefragt):
#   ./scripts/create-release-keystore.sh [zielname.jks]
# Anpassbar per Env: KEY_ALIAS (Default: upload), KEY_VALIDITY_DAYS (Default: 10000)

set -euo pipefail

KEYSTORE="${1:-release-keystore.jks}"
ALIAS="${KEY_ALIAS:-upload}"
VALIDITY="${KEY_VALIDITY_DAYS:-10000}"

if ! command -v keytool >/dev/null 2>&1; then
  echo "FEHLER: 'keytool' nicht gefunden. Bitte JDK 17 installieren (z. B. Temurin)." >&2
  exit 1
fi

# Sicherstellen, dass der Keystore nicht versehentlich committet wird.
if git rev-parse --is-inside-work-tree >/dev/null 2>&1; then
  if ! git check-ignore -q "$KEYSTORE"; then
    echo "WARNUNG: '$KEYSTORE' ist NICHT gitignored - bitte abbrechen und .gitignore pruefen!" >&2
    exit 1
  fi
fi

if [ -e "$KEYSTORE" ] && [ "${FORCE:-0}" != "1" ]; then
  echo "FEHLER: '$KEYSTORE' existiert bereits. Mit FORCE=1 ueberschreiben." >&2
  exit 1
fi

echo "Erzeuge Release-Keystore: $KEYSTORE (Alias: $ALIAS, Gueltigkeit: $VALIDITY Tage)"
keytool -genkeypair \
  -keystore "$KEYSTORE" \
  -storetype PKCS12 \
  -alias "$ALIAS" \
  -keyalg RSA -keysize 2048 \
  -validity "$VALIDITY" \
  -dname "CN=PosenTracker Release, O=PosenTracker, C=DE"

echo
echo "Fingerprint (fuer Backup-Notizen):"
keytool -list -v -keystore "$KEYSTORE" -alias "$ALIAS" | grep -E "SHA256:|Alias|Gueltig bis" || true

cat <<EOF

Naechste Schritte:
1. Keystore JETZT verschluesselt backupen (z. B. Passwort-Manager, offline-USB).
2. Fuer GitHub-Actions-Signing als Secrets hinterlegen:
     base64 -w0 "$KEYSTORE" | gh secret set ANDROID_KEYSTORE_BASE64
     gh secret set ANDROID_KEYSTORE_PASSWORD   # Store-Passwort eingeben
     gh secret set ANDROID_KEY_ALIAS           # Wert: $ALIAS
     gh secret set ANDROID_KEY_PASSWORD        # Key-Passwort eingeben
   (Ohne diese Secrets baut die CI unsignierte Release-APKs,
    die sich nicht installieren lassen.)
3. Lokal signieren: ANDROID_KEYSTORE_PATH=\$PWD/$KEYSTORE ANDROID_KEYSTORE_PASSWORD=... \\
     ANDROID_KEY_ALIAS=$ALIAS ANDROID_KEY_PASSWORD=... ./gradlew assembleRelease
4. Fuer JEDES Update denselben Keystore verwenden - Android erlaubt
   Updates nur bei identischer Signatur, sonst muss die App neu
   installiert werden (Datenverlust!).
5. Vertrieb: APK per GitHub Release (Tag v* loest
   .github/workflows/release.yml aus) oder manuell uebertragen -
   siehe docs/RELEASE.md.
EOF
