#!/data/data/com.termux/files/usr/bin/bash
# Publishes OttoDex Beta 1.0.0. Nothing becomes public until you type SI.
set -e
cd ~/dex
command -v openssl >/dev/null || pkg install -y openssl-tool

echo "== 1/4 Llave de firma"
KEYDIR=~/ottodex-key
if [ ! -f $KEYDIR/ottodex.p12 ]; then
  mkdir -p $KEYDIR
  openssl rand -hex 16 > $KEYDIR/password.txt
  openssl req -x509 -newkey rsa:4096 -days 10000 -nodes -subj /CN=OttoDex \
    -keyout $KEYDIR/key.pem -out $KEYDIR/cert.pem 2>/dev/null
  openssl pkcs12 -export -name ottodex -inkey $KEYDIR/key.pem -in $KEYDIR/cert.pem \
    -out $KEYDIR/ottodex.p12 -passout file:$KEYDIR/password.txt
  rm $KEYDIR/key.pem $KEYDIR/cert.pem
fi
mkdir -p ~/storage/downloads/OttoDex-llave
cp $KEYDIR/ottodex.p12 $KEYDIR/password.txt ~/storage/downloads/OttoDex-llave/
base64 -w0 $KEYDIR/ottodex.p12 | gh secret set OTTODEX_KEYSTORE
tr -d '\n' < $KEYDIR/password.txt | gh secret set OTTODEX_PASSWORD

echo "== 2/4 Guardando cambios"
# The original project's automations would fail or publish things on their own.
find .github/workflows -type f ! -name ottodex-release.yml -delete
rm -f .github/dependabot.yml
git add -A
git diff --cached --quiet || git commit -q -m "OttoDex Beta 1.0.0"
git push -q

echo "== 3/4 Compilando (tarda varios minutos)"
gh workflow run ottodex-release.yml
sleep 15
ID=$(gh run list --workflow=ottodex-release.yml -L1 --json databaseId -q '.[0].databaseId')
if ! gh run watch "$ID" --exit-status; then
  gh run view "$ID" --log | grep -E "e: |error:|What went wrong|R8" > ~/storage/downloads/error.txt || true
  echo "Fallo. No se publico nada. Adjunta Descargas/error.txt en el chat."
  exit 1
fi
OUT=~/storage/downloads/OttoDex-1.0.0-beta
mkdir -p $OUT
rm -f $OUT/*.apk
gh run download "$ID" -n ottodex-release -D $OUT
mv $OUT/app-github-release.apk $OUT/OttoDex-1.0.0-beta.apk

echo "== 4/4 Publicar"
echo "Instala y prueba Descargas/OttoDex-1.0.0-beta/OttoDex-1.0.0-beta.apk"
read -r -p "Escribe SI para hacer publico el codigo y el APK: " OK
if [ "$OK" != "SI" ]; then echo "No se publico. Ejecuta este script otra vez cuando quieras."; exit 0; fi
gh repo edit --visibility public --accept-visibility-change-consequences
gh release create v1.0.0-beta $OUT/OttoDex-1.0.0-beta.apk --prerelease --title "OttoDex Beta V1.0.0" \
  --notes "First beta. Modified version of Dextop by NarYuki (GPL-3.0). Uninstall the original Dextop first. ARM64, Android 13+."
echo "Publicado: https://github.com/mequesoy-bot/dextop-mod/releases"
