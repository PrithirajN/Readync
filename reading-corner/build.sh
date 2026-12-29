#!/bin/sh
# Builds the reading corner page into the pro app's assets (app/src/private/corner/assets/corner).
# Needs: npm install (three, esbuild). For a browser preview: dist/ with dev/data.json and fonts.
set -e
cd "$(dirname "$0")"
OUT=../app/src/private/corner/assets/corner
npx esbuild src/main.js --bundle --minify --format=iife --target=es2020 --outfile=$OUT/corner.js --log-level=warning
cp src/index.html $OUT/index.html
mkdir -p dist/fonts && cp $OUT/corner.js $OUT/index.html dist/ && cp dev/data.json dist/
for f in book_youngserif inter caveat riso_literata riso_literata_italic book_garamond book_garamond_italic book_tektur riso_bodoni; do cp ../app/src/main/res/font/$f.ttf dist/fonts/; done
ls -la $OUT/corner.js | awk '{print $5}'
