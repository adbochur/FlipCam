#!/usr/bin/env bash
# Turns a tag (vMAJOR.MINOR.PATCH) into VERSION_NAME and VERSION_CODE, and refuses a code
# that is not higher than the latest published release.
set -euo pipefail
tag="$1"
if [[ ! "$tag" =~ ^v([0-9]{1,3})\.([0-9]{1,3})\.([0-9]{1,3})$ ]]; then
  echo "Tag '$tag' must look like v1.2.3" >&2
  exit 1
fi
code=$((10#${BASH_REMATCH[1]} * 1000000 + 10#${BASH_REMATCH[2]} * 1000 + 10#${BASH_REMATCH[3]}))
if ((code <= 1)); then
  echo "Version must be at least v0.0.2" >&2
  exit 1
fi

if [[ -n "${GH_TOKEN:-}" ]]; then
  # An error here must stop the release; "no releases yet" is an empty list, not an error.
  latest=$(gh release list --limit 100 --json tagName,isLatest --jq '.[] | select(.isLatest) | .tagName')
  if [[ -n "$latest" ]]; then
    previous=$(gh release download "$latest" --pattern version.json --output - | jq -r .versionCode)
    if ((code <= previous)); then
      echo "versionCode $code is not higher than $previous (release $latest)" >&2
      exit 1
    fi
  fi
fi
echo "VERSION_NAME=${tag#v}"
echo "VERSION_CODE=$code"
