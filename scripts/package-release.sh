#!/usr/bin/env bash
# Collects the two signed APKs and writes version.json (stable) and version-debug.json.
# Needs VERSION_NAME, VERSION_CODE and GITHUB_REPOSITORY. Release notes come from the
# annotated tag message, or the commit subject for a plain tag.
set -euo pipefail
tag="$1"
mkdir -p dist
if [[ "$(git cat-file -t "refs/tags/$tag" 2>/dev/null)" == "tag" ]]; then
  git tag -l --format='%(contents)' "$tag" > notes.txt
else
  git log -1 --format=%s > notes.txt
fi

package() {
  local apk="$1" name="$2" json="$3"
  cp "$apk" "dist/$name"
  jq -n \
    --argjson versionCode "$VERSION_CODE" \
    --arg versionName "$VERSION_NAME" \
    --arg apkUrl "https://github.com/$GITHUB_REPOSITORY/releases/download/$tag/$name" \
    --arg sha256 "$(sha256sum "dist/$name" | cut -d' ' -f1)" \
    --rawfile notes notes.txt \
    '{versionCode: $versionCode, versionName: $versionName, apkUrl: $apkUrl,
      sha256: $sha256, notes: $notes, minSdk: 30}' > "dist/$json"
}

package app/build/outputs/apk/release/app-release.apk FlipCam.apk version.json
package app/build/outputs/apk/debug/app-debug.apk FlipCam-debug.apk version-debug.json
