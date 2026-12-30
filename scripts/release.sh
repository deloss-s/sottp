#!/bin/sh
# Builds the APK and publishes it on GitHub (origin-gh, needs gh signed in) as
# release v<version>. It is the only release there: older ones are deleted
# after the new one is complete, their tags stay.
#   scripts/release.sh            the notes are those of the commit that set the version
#   scripts/release.sh "Notes"    other notes
set -eu
cd "$(dirname "$0")/.."

name=sottp
version=$(sed -n 's/^appVersion=//p' gradle.properties)
tag="v$version"
file="installers/$name-$version-Android.apk"

fail() { echo "$1" >&2; exit 1; }

gh_remote=$(git remote get-url origin-gh 2>/dev/null) || fail "There is no remote origin-gh"
gh_repo=$(printf '%s' "$gh_remote" | sed -E 's#^https://github\.com/##; s#\.git$##')

[ "$(git branch --show-current)" = main ] || fail "Switch to main first"
[ -z "$(git status --porcelain)" ] || fail "Commit the changes first"
head=$(git rev-parse HEAD)
git fetch -q origin-gh main
[ "$head" = "$(git rev-parse origin-gh/main)" ] || fail "Push main to origin-gh first"
gh auth status >/dev/null 2>&1 || fail "Sign in to GitHub first: gh auth login"
if commit=$(git rev-parse -q --verify "refs/tags/$tag^{commit}"); then
  [ "$commit" = "$head" ] || fail "$tag is already another commit. Raise appVersion in gradle.properties"
fi

scripts/build_android.sh
size=$(stat -f %z "$file")
notes=${1:-$(git log -1 --format=%B -G '^appVersion=' -- gradle.properties | sed '/^Co-Authored-By/d')}
git tag "$tag" 2>/dev/null || true
git push -q origin-gh "refs/tags/$tag"

asset=$(basename "$file")
if gh release view "$tag" -R "$gh_repo" >/dev/null 2>&1; then
  gh release upload "$tag" "$file" -R "$gh_repo" --clobber
else
  printf '%s\n' "$notes" |
    gh release create "$tag" "$file" -R "$gh_repo" --verify-tag --title "$tag" --notes-file - >/dev/null
fi
uploaded=$(gh release view "$tag" -R "$gh_repo" --json assets -q ".assets[] | select(.name == \"$asset\") | .size")
[ "$uploaded" = "$size" ] || fail "GitHub got only $uploaded of $size bytes"

# Only now, when the new one is complete: there is always something to download.
for old in $(gh release list -R "$gh_repo" --limit 50 --json tagName -q ".[] | select(.tagName != \"$tag\") | .tagName"); do
  gh release delete "$old" -R "$gh_repo" --yes
  echo "Deleted the older GitHub release $old"
done
echo "https://github.com/$gh_repo/releases/tag/$tag"
