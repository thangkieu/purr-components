#!/usr/bin/env bash
# Adds a library's version to the "maven" branch and tags it, unless it is there already.
# Usage: publish.sh covers
set -euo pipefail
cd "$(dirname "$0")/../.."
library=${1:?Which library?}

version=$(sed -n 's/^version = "\(.*\)"$/\1/p' "$library/build.gradle.kts")
[ -n "$version" ] || { echo "No version in $library/build.gradle.kts"; exit 1; }
out=$(mktemp -d)/maven

if git ls-remote --exit-code --heads origin maven > /dev/null; then
  git fetch --depth 1 origin maven
  git worktree add --detach "$out" FETCH_HEAD
  git -C "$out" checkout -B maven
else
  git worktree add --detach "$out"
  git -C "$out" checkout --orphan maven
  git -C "$out" rm -rfq .
fi

if [ -d "$out/uk/purrspective/$library/$version" ]; then
  echo "::notice::$library $version is already published. Raise the version in $library/build.gradle.kts to publish changes."
  exit 0
fi

# Drive is a build of its own. The other libraries are modules of the main one.
if [ -f "$library/gradlew" ]; then
  (cd "$library" && ./gradlew publishAllPublicationsToFolderRepository -Ppurr.folder="$out")
else
  ./gradlew ":$library:publishAllPublicationsToFolderRepository" -Ppurr.folder="$out"
fi
cat > "$out/README.md" <<TEXT
Built files of the Purr libraries. The code and how to use it are on [main](../../tree/main).
TEXT
git -C "$out" add -A
git -C "$out" -c user.name="github-actions[bot]" -c user.email="41898282+github-actions[bot]@users.noreply.github.com" \
  commit -qm "${library^} library $version"
git tag "$library-v$version"
git -C "$out" push --atomic origin maven "$library-v$version"
