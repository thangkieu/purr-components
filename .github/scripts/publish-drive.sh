#!/usr/bin/env bash
# Adds the Drive library's version to the "maven" branch and tags it, unless it is there already.
set -euo pipefail
cd "$(dirname "$0")/../.."

version=$(sed -n 's/^version = "\(.*\)"$/\1/p' drive/build.gradle.kts)
[ -n "$version" ] || { echo "No version in drive/build.gradle.kts"; exit 1; }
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

if [ -d "$out/uk/purrspective/drive/$version" ]; then
  echo "::notice::Drive library $version is already published. Raise the version in drive/build.gradle.kts to publish changes."
  exit 0
fi

(cd drive && ./gradlew publishAllPublicationsToFolderRepository -Ppurr.folder="$out")
cat > "$out/README.md" <<TEXT
Built files of the Purr libraries. The code and how to use it are on [main](../../tree/main).
TEXT
git -C "$out" add -A
git -C "$out" -c user.name="github-actions[bot]" -c user.email="41898282+github-actions[bot]@users.noreply.github.com" \
  commit -qm "Drive library $version"
git tag "drive-v$version"
git -C "$out" push --atomic origin maven "drive-v$version"
