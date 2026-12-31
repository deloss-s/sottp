#!/bin/sh
# Builds the APK and publishes it as release v<version> on both git servers:
# Forgejo (origin, with the login git uses for it) and GitHub (origin-gh, needs
# gh signed in). It is the only release there: older ones are deleted after the
# new one is complete, their tags stay.
#   scripts/release.sh            the notes are those of the commit that set the version
#   scripts/release.sh "Notes"    other notes
#   BUILT=1 scripts/release.sh    publish the APK that is already in installers/
set -eu
cd "$(dirname "$0")/.."

name=sottp
version=$(sed -n 's/^appVersion=//p' gradle.properties)
tag="v$version"
file="installers/$name-$version-Android.apk"
asset=$(basename "$file")

fail() { echo "$1" >&2; exit 1; }

# The connection to GitHub drops a lot.
try() {
  for pause in 2 4 8 16; do
    "$@" && return 0
    sleep "$pause"
  done
  "$@"
}

remote=$(git remote get-url origin 2>/dev/null) || fail "There is no remote origin"
server=$(printf '%s' "$remote" | sed -E 's#^https://([^/]+)/.*#\1#')
repo=$(printf '%s' "$remote" | sed -E 's#^https://[^/]+/##; s#\.git$##')
gh_remote=$(git remote get-url origin-gh 2>/dev/null) || fail "There is no remote origin-gh"
gh_repo=$(printf '%s' "$gh_remote" | sed -E 's#^https://github\.com/##; s#\.git$##')

# Forgejo's API. The login goes to curl on stdin, so that it is not in the process list.
api() {
  method=$1 path=$2
  shift 2
  creds=$(printf 'protocol=https\nhost=%s\n\n' "$server" | git credential fill)
  user=$(printf '%s\n' "$creds" | sed -n 's/^username=//p')
  pass=$(printf '%s\n' "$creds" | sed -n 's/^password=//p')
  printf 'user = "%s:%s"\n' "$user" "$pass" |
    curl -sS --fail-with-body --connect-timeout 10 -K - -X "$method" "https://$server/api/v1/repos/$repo$path" "$@"
}

[ "$(git branch --show-current)" = main ] || fail "Switch to main first"
[ -z "$(git status --porcelain)" ] || fail "Commit the changes first"
head=$(git rev-parse HEAD)
for at in origin origin-gh; do
  pushed=$(try git ls-remote "$(git remote get-url $at)" refs/heads/main | cut -f1)
  [ "$head" = "$pushed" ] || fail "Push main to $at first"
done
gh auth status >/dev/null 2>&1 || fail "Sign in to GitHub first: gh auth login"
if commit=$(git rev-parse -q --verify "refs/tags/$tag^{commit}"); then
  if [ -n "${BUILT:-}" ]; then
    git merge-base --is-ancestor "$commit" "$head" || fail "$tag is not on main"
  else
    [ "$commit" = "$head" ] || fail "$tag is already another commit. Raise appVersion in gradle.properties"
  fi
fi

if [ -n "${BUILT:-}" ]; then
  [ -f "$file" ] || fail "There is no $file"
else
  scripts/build_android.sh
fi
size=$(stat -f %z "$file")
digest="sha256:$(shasum -a 256 "$file" | cut -d' ' -f1)"
notes=${1:-$(git log -1 --format=%B -G '^appVersion=' -- gradle.properties | sed '/^Co-Authored-By/d')}
git tag "$tag" 2>/dev/null || true

forgejo() {
  try git push -q "$remote" "refs/tags/$tag"
  if ! id=$(api GET "/releases/tags/$tag" 2>/dev/null | jq -er .id); then
    body=$(jq -n --arg tag "$tag" --arg notes "$notes" '{tag_name: $tag, name: $tag, body: $notes}')
    id=$(api POST /releases -H 'Content-Type: application/json' -d "$body" | jq -er .id)
  fi
  for old in $(api GET "/releases/$id/assets" | jq -r --arg n "$asset" '.[] | select(.name == $n) | .id'); do
    api DELETE "/releases/$id/assets/$old" >/dev/null
  done
  api POST "/releases/$id/assets?name=$asset" -F "attachment=@$file" >/dev/null
  uploaded=$(api GET "/releases/$id/assets" | jq -r --arg n "$asset" '.[] | select(.name == $n) | .size')
  [ "$uploaded" = "$size" ] || fail "Forgejo got only $uploaded of $size bytes"
  # Only now, when the new one is complete: there is always something to download.
  for old in $(api GET "/releases?limit=50" | jq -r --arg tag "$tag" '.[] | select(.tag_name != $tag) | .id'); do
    api DELETE "/releases/$old" >/dev/null
  done
  echo "https://$server/$repo/releases/tag/$tag"
}

on_github() { gh release view "$tag" -R "$gh_repo" --json assets -q ".assets[] | select(.name == \"$asset\") | .digest"; }

github() {
  try git push -q "$gh_remote" "refs/tags/$tag"
  if ! gh release view "$tag" -R "$gh_repo" >/dev/null 2>&1; then
    # A draft until the file is there.
    try gh release create "$tag" -R "$gh_repo" --draft --verify-tag --title "$tag" --notes "$notes" >/dev/null
  fi
  if [ "$(try on_github)" != "$digest" ]; then
    try gh release upload "$tag" "$file" -R "$gh_repo" --clobber
    [ "$(try on_github)" = "$digest" ] || fail "The file on GitHub is not the same"
  fi
  try gh release edit "$tag" -R "$gh_repo" --draft=false --latest >/dev/null
  for old in $(try gh release list -R "$gh_repo" --limit 50 --json tagName -q ".[] | select(.tagName != \"$tag\") | .tagName"); do
    try gh release delete "$old" -R "$gh_repo" --yes
  done
  echo "https://github.com/$gh_repo/releases/tag/$tag"
}

forgejo
github
