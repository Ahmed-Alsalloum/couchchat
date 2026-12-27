#!/usr/bin/env bash
# Builds a signed release and publishes it on GitHub; installed apps pick it up as an update.
# Usage: add a "## <version>" section to CHANGELOG.md, then run scripts/release.sh
# (the release notes are built from that section by scripts/release-notes.sh).
set -euo pipefail
cd "$(dirname "$0")/.."

version=$(sed -n 's/^val appVersionName = "\(.*\)"/\1/p' app/build.gradle.kts)
tag="v$version"

if git rev-parse "$tag" >/dev/null 2>&1; then
  echo "Tag $tag already exists. Bump appVersionName/appVersionCode in app/build.gradle.kts first." >&2
  exit 1
fi
[ -f keystore.properties ] || { echo "keystore.properties missing: releases must be signed with the release key." >&2; exit 1; }
notes=$(scripts/release-notes.sh "$version")   # fails early if CHANGELOG.md has no section for it

build_log=$(mktemp); trap 'rm -f "$build_log"' EXIT
./gradlew lintRelease dist | tee "$build_log"
apk="dist/CouchChat-$version.apk"
cp "$apk" dist/CouchChat.apk   # fixed name -> stable .../releases/latest/download/CouchChat.apk link

git tag -a "$tag" -m "CouchChat $version"
git push origin "$tag"
gh release create "$tag" --repo Ahmed-Alsalloum/couchchat "$apk" dist/CouchChat.apk --title "CouchChat $version" --notes "$notes"
echo "Published $tag"

# The short link for Downloader (ahmed-alsalloum.github.io/couchchat/tv.apk): the same file on GitHub Pages,
# in a branch that only ever holds the newest one.
site=$(mktemp -d)
cp dist/CouchChat.apk "$site/tv.apk"
cp scripts/site.html "$site/index.html"
touch "$site/.nojekyll"
git -C "$site" init -q -b gh-pages
git -C "$site" config user.name "$(git config user.name)"
git -C "$site" config user.email "$(git config user.email)"
git -C "$site" config core.autocrlf false
git -C "$site" add -A
git -C "$site" commit -qm "CouchChat $version"
git -C "$site" push -qf "$(git remote get-url origin)" gh-pages
rm -rf "$site"
