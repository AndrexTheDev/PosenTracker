#!/usr/bin/env bash
# Erzeugt den Upload-Keystore fuer Play-Console-Releases von PosenTracker.
#
# WICHTIG:
# - Der Keystore wird NUR lokal erzeugt und darf NIEMALS ins Git-Repo gelangen
#   (*.jks ist bereits gitignored - trotzdem vor jedem Commit `git status` pruefen).
# - Backupe die Datei verschluesselt an einem sicheren Ort (Passwort-Manager /
#   offline). Ohne Upload-Key kannst du keine Updates mehr signieren und musst
#   dich an Google wenden (Konto-Verifizierung + Key-Zuruecksetzung dauert).
# Voraussetzungen: JDK 17 (keytool im PATH).
#
# Aufruf (interaktiv, Passwoerter werden abgefragt):
#   ./scripts/create-upload-keystore.sh [zielname.jks]
# Anpassbar per Env: KEY_ALIAS (Default: upload), KEY_VALIDITY_DAYS (Default: 10000)

set -euo pipefail

KEYSTORE="${1:-upload-keystore.jks}"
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

echo "Erzeuge Upload-Keystore: $KEYSTORE (Alias: $ALIAS, Gueltigkeit: $VALIDITY Tage)"
keytool -genkeypair \
  -keystore "$KEYSTORE" \
  -storetype PKCS12 \
  -alias "$ALIAS" \
  -keyalg RSA -keysize 2048 \
  -validity "$VALIDITY" \
  -dname "CN=PosenTracker Upload, O=PosenTracker, C=DE"

echo
echo "Fingerprint (fuer Play Console / Backup-Notizen):"
keytool -list -v -keystore "$KEYSTORE" -alias "$ALIAS" | grep -E "SHA256:|Alias|Gueltig bis" || true

cat <<EOF

Naechste Schritte:
1. Keystore JETZT verschluesselt backupen (z. B. Passwort-Manager, offline-USB).
2. Fuer GitHub-Actions-Signing als Secrets hinterlegen:
     base64 -w0 "$KEYSTORE" | gh secret set ANDROID_KEYSTORE_BASE64
     gh secret set ANDROID_KEYSTORE_PASSWORD   # Store-Passwort eingeben
     gh secret set ANDROID_KEY_ALIAS           # Wert: $ALIAS
     gh secret set ANDROID_KEY_PASSWORD        # Key-Passwort eingeben
   (Ohne diese Secrets baut die CI unsignierte Release-Artefakte.)
3. Lokal signieren: ANDROID_KEYSTORE_PATH=\$PWD/$KEYSTORE ANDROID_KEYSTORE_PASSWORD=... \\
     ANDROID_KEY_ALIAS=$ALIAS ANDROID_KEY_PASSWORD=... ./gradlew bundleRelease
4. In der Play Console Play App Signing akzeptieren (Google verwahrt den
   finalen App-Signing-Key; der Upload-Key signiert nur die hochgeladenen Bundles).
EOF
