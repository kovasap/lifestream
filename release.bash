#!/bin/bash
set -euo pipefail

cd "$(dirname "$0")"

# Build production ClojureScript bundle
npx shadow-cljs release app

# Assemble static release directory for kovasap/website Hugo staticDir
# (Serves at both /lifestream.html and /lifestream/ without overwriting root /index.html)
rm -rf release
mkdir -p release/lifestream/js release/lifestream/css

cp -r public/css/* release/lifestream/css/
cp public/config.js release/lifestream/config.js
cp public/js/main.js release/lifestream/js/main.js
cp public/index.html release/lifestream/index.html

# Create top-level release/lifestream.html with /lifestream/ asset paths (matching reddit-tree)
cp public/index.html release/lifestream.html
sed -i 's|href="css/styles.css"|href="/lifestream/css/styles.css"|g' release/lifestream.html
sed -i 's|src="config.js"|src="/lifestream/config.js"|g' release/lifestream.html
sed -i 's|src="js/main.js"|src="/lifestream/js/main.js"|g' release/lifestream.html

if [[ "${1:-}" == "--build-only" ]]; then
  echo "Built release/ successfully (skipped jj commit/push)."
  exit 0
fi

if [[ -z "$(jj --no-pager diff --summary -- release)" ]]; then
  echo "No changes in release/ to commit."
else
  jj commit -m "new release" release
  jj bookmark set main -r @-
fi
jj git push --bookmark main
