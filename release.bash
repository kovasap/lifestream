#!/bin/bash
set -euo pipefail

cd "$(dirname "$0")"

# Assemble static release directory for kovasap/website Hugo staticDir
# (Serves at both /lifestream.html and /lifestream/ without overwriting root /index.html
#  and without clobbering public/js/ while `shadow-cljs watch app` is running.)
rm -rf release
mkdir -p release/lifestream/js release/lifestream/css

# Build production ClojureScript bundle directly into release/lifestream/js
npx shadow-cljs release app --config-merge '{:output-dir "release/lifestream/js"}'
rm -f release/lifestream/js/manifest.edn

cp -r public/css/* release/lifestream/css/
cp public/config.js release/lifestream/config.js
cp public/favicon.svg release/lifestream/favicon.svg
cp public/index.html release/lifestream/index.html

# Create top-level release/lifestream.html with /lifestream/ asset paths (matching reddit-tree)
cp public/index.html release/lifestream.html
sed -i 's|href="favicon.svg"|href="/lifestream/favicon.svg"|g' release/lifestream.html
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
