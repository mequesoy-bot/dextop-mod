#!/data/data/com.termux/files/usr/bin/bash
# Builds OttoDex Beta 1.0.1 and publishes it only after you type SI.
set -e
cd ~/dex
git add -A
git diff --cached --quiet || git commit -q -m "OttoDex Beta 1.0.1: new logo and splash"
git push -q
gh workflow run ottodex-release.yml
sleep 15
ID=$(gh run list --workflow=ottodex-release.yml -L1 --json databaseId -q '.[0].databaseId')
if ! gh run watch "$ID" --exit-status; then
  gh run view "$ID" --log | grep -E "e: |error:|What went wrong|R8" > ~/storage/downloads/error.txt || true
  echo "Fallo. No se publico nada. Adjunta Descargas/error.txt en el chat."
  exit 1
fi
OUT=~/storage/downloads/OttoDex-1.0.1-beta
mkdir -p $OUT
rm -f $OUT/*.apk
gh run download "$ID" -n ottodex-release -D $OUT
mv $OUT/app-github-release.apk $OUT/OttoDex-1.0.1-beta.apk
echo "Instala y prueba Descargas/OttoDex-1.0.1-beta/OttoDex-1.0.1-beta.apk"
read -r -p "Escribe SI para publicarlo: " OK
[ "$OK" = "SI" ] || { echo "No se publico."; exit 0; }
gh release create v1.0.1-beta $OUT/OttoDex-1.0.1-beta.apk -R mequesoy-bot/dextop-mod --prerelease \
  --title "OttoDex Beta V1.0.1" --notes "New logo and start-up animation."
