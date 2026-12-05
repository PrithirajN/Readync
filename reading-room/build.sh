#!/bin/sh
set -e
cd /home/claude/library3d
npx esbuild src/main.js --bundle --minify --format=iife --target=es2020 --outfile=dist/library.js --log-level=warning
cp src/index.html dist/index.html
mkdir -p dist/fonts && cp -n dev/fonts/* dist/fonts/ 2>/dev/null || true
cp dev/data.json dist/data.json; mkdir -p dist/covers; cp -n dev/covers/* dist/covers/ 2>/dev/null || true
ls -la dist/library.js | awk '{print $5}'
