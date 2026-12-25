#!/data/data/com.termux/files/usr/bin/bash
# Builds OttoDex Beta 1.0.3 and publishes it only after you type SI.
set -e
cd ~/dex
git add -A
git diff --cached --quiet || git commit -q -m "OttoDex Beta 1.0.3: name and icons"
git push -q
gh workflow run ottodex-release.yml
sleep 15
ID=$(gh run list --workflow=ottodex-release.yml -L1 --json databaseId -q '.[0].databaseId')
if ! gh run watch "$ID" --exit-status; then
  gh run view "$ID" --log | grep -E "e: |error:|What went wrong|R8" > ~/storage/downloads/error.txt || true
  echo "Fallo. No se publico nada. Adjunta Descargas/error.txt en el chat."
  exit 1
fi
OUT=~/storage/downloads/OttoDex-1.0.3-beta
mkdir -p $OUT
rm -f $OUT/*.apk
gh run download "$ID" -n ottodex-release -D $OUT
mv $OUT/app-github-release.apk $OUT/OttoDex-1.0.3-beta.apk
echo "Instala y prueba Descargas/OttoDex-1.0.3-beta/OttoDex-1.0.3-beta.apk"
read -r -p "Escribe SI para publicarlo: " OK
OK=$(printf '%s' "$OK" | tr -cd 'a-zA-Z' | tr 'a-z' 'A-Z')
[ "$OK" = "SI" ] || { echo "No se publico."; exit 0; }
gh release create v1.0.3-beta $OUT/OttoDex-1.0.3-beta.apk -R mequesoy-bot/dextop-mod --prerelease \
  --title "OttoDex Beta V1.0.3" --notes "New name and icon everywhere, vector loading animation."
