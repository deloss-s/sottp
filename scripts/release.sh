#!/bin/sh
# Builds the APK and publishes it as release v<version> on the git server
# (origin) and on GitHub (origin-gh, needs gh signed in). It is the only release
# there: older ones are deleted after the new one is complete, their tags stay.
#   scripts/release.sh            the notes are those of the commit that set the version
#   scripts/release.sh "Notes"    other notes
set -eu
cd "$(dirname "$0")/.."

name=sottp
version=$(sed -n 's/^appVersion=//p' gradle.properties)
tag="v$version"
file="installers/$name-$version-Android.apk"

fail() { echo "$1" >&2; exit 1; }

remote=$(git remote get-url origin 2>/dev/null) || fail "There is no remote origin"
gh_remote=$(git remote get-url origin-gh 2>/dev/null) || fail "There is no remote origin-gh"
server=$(printf '%s' "$remote" | sed -E 's#^https://([^/]+)/.*#\1#')
repo=$(printf '%s' "$remote" | sed -E 's#^https://[^/]+/##; s#\.git$##')
gh_repo=$(printf '%s' "$gh_remote" | sed -E 's#^https://github\.com/##; s#\.git$##')

# The git server's API, with the login git uses for it.
api() {
  method=$1 path=$2
  shift 2
  creds=$(printf 'protocol=https\nhost=%s\n\n' "$server" | git credential fill)
  user=$(printf '%s\n' "$creds" | sed -n 's/^username=//p')
  pass=$(printf '%s\n' "$creds" | sed -n 's/^password=//p')
  # On stdin, so that the password is not in the process list.
  printf 'user = "%s:%s"\n' "$user" "$pass" |
    curl -sS --fail-with-body -K - -X "$method" "https://$server/api/v1/repos/$repo$path" "$@"
}

[ "$(git branch --show-current)" = main ] || fail "Switch to main first"
[ -z "$(git status --porcelain)" ] || fail "Commit the changes first"
head=$(git rev-parse HEAD)
for r in origin origin-gh; do
  git fetch -q "$r" main
  [ "$head" = "$(git rev-parse "$r/main")" ] || fail "Push main to $r first"
done
gh auth status >/dev/null 2>&1 || fail "Sign in to GitHub first: gh auth login"
if commit=$(git rev-parse -q --verify "refs/tags/$tag^{commit}"); then
  [ "$commit" = "$head" ] || fail "$tag is already another commit. Raise appVersion in gradle.properties"
fi

scripts/build_android.sh
size=$(stat -f %z "$file")
notes=${1:-$(git log -1 --format=%B -G '^appVersion=' -- gradle.properties | sed '/^Co-Authored-By/d')}
git tag "$tag" 2>/dev/null || true
git push -q origin "refs/tags/$tag"
git push -q origin-gh "refs/tags/$tag"

if ! id=$(api GET "/releases/tags/$tag" 2>/dev/null | jq -er .id); then
  body=$(jq -n --arg tag "$tag" --arg notes "$notes" '{tag_name: $tag, name: $tag, body: $notes}')
  id=$(api POST /releases -H 'Content-Type: application/json' -d "$body" | jq -er .id)
fi
asset=$(basename "$file")
for old in $(api GET "/releases/$id/assets" | jq -r --arg n "$asset" '.[] | select(.name == $n) | .id'); do
  api DELETE "/releases/$id/assets/$old" >/dev/null
done
uploaded=$(api POST "/releases/$id/assets?name=$asset" -F "attachment=@$file" | jq -er .size)
[ "$uploaded" = "$size" ] || fail "The git server got only $uploaded of $size bytes"

if gh release view "$tag" -R "$gh_repo" >/dev/null 2>&1; then
  gh release upload "$tag" "$file" -R "$gh_repo" --clobber
else
  printf '%s\n' "$notes" |
    gh release create "$tag" "$file" -R "$gh_repo" --verify-tag --title "$tag" --notes-file - >/dev/null
fi
uploaded=$(gh release view "$tag" -R "$gh_repo" --json assets -q ".assets[] | select(.name == \"$asset\") | .size")
[ "$uploaded" = "$size" ] || fail "GitHub got only $uploaded of $size bytes"

# Only now, when both have the new one: there is always something to download.
for old in $(api GET "/releases?limit=50" | jq -r --arg tag "$tag" '.[] | select(.tag_name != $tag) | .id'); do
  api DELETE "/releases/$old" >/dev/null
  echo "Deleted the older release $old"
done
for old in $(gh release list -R "$gh_repo" --limit 50 --json tagName -q ".[] | select(.tagName != \"$tag\") | .tagName"); do
  gh release delete "$old" -R "$gh_repo" --yes
  echo "Deleted the older GitHub release $old"
done
echo "https://$server/$repo/releases/tag/$tag"
echo "https://github.com/$gh_repo/releases/tag/$tag"
