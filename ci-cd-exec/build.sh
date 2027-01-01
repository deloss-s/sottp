#!/usr/bin/env bash
# Builds the APK on this Mac and puts it into installers/. Nothing is pushed.
#   ci-cd-exec/build.sh              build
#   ci-cd-exec/build.sh --new-key    make the signing key first (once, ever)
# 1. Installs the tools that are missing.
# 2. Deletes the build that is there, whatever it is.
# 3. Builds a new one from main as it is in this folder.
# 4. Cleans up. What makes the next build fast stays: downloaded packages and compiled libraries.
#
# push.sh reads this file too, for the settings and the functions.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
export PATH="/opt/homebrew/bin:$PATH"
# Without a UTF-8 locale makensis crashes. With CI set, nothing asks Finder to arrange the window of
# the .dmg, which can keep a build waiting forever.
export LANG=en_US.UTF-8 LC_ALL=en_US.UTF-8 CI=true

# ---- this project ----
platforms="android"
version_file=gradle.properties
version=$(sed -n 's/^appVersion=//p' "$version_file")
installer() { echo "sottp-$version-Android.apk"; }
# Not in the app.
not_in_app=(':!*.md' ':!docs' ':!scripts')

tools() {
  android_sdk "platforms;android-37.0" "build-tools;37.0.0"
  signing_key
}

clean() { remove app/build; }

build_android() {
  local built=app/build/outputs/apk/release/app-release.apk build_tools abis abi
  ./gradlew --console=plain -q :app:assembleRelease
  build_tools=$(newest "$ANDROID_HOME/build-tools")
  "$build_tools/apksigner" verify --print-certs "$built" | grep "CN=sottp" >/dev/null ||
    fail "The APK is not signed with the release key"
  # One file for 32-bit and 64-bit TVs.
  abis=$("$build_tools/aapt2" dump badging "$built" | grep '^native-code')
  for abi in armeabi-v7a arm64-v8a; do
    case $abis in *"'$abi'"*) ;; *) fail "The APK has no $abi libraries" ;; esac
  done
  publish "$built" android
}

new_key() {
  [ ! -e release.jks ] && [ ! -e keystore.properties ] || fail "There is a key already: release.jks or keystore.properties"
  android_sdk
  umask 077
  KEY_PASSWORD=$(openssl rand -hex 24)
  export KEY_PASSWORD
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore release.jks -storetype PKCS12 \
    -storepass:env KEY_PASSWORD -alias sottp -keyalg RSA -keysize 4096 \
    -validity 36500 -dname "CN=sottp" 2>/dev/null
  printf 'storeFile=release.jks\nkeyAlias=sottp\npassword=%s\n' "$KEY_PASSWORD" >keystore.properties
  unset KEY_PASSWORD
  umask 022
  echo "Made a new key: release.jks and keystore.properties."
  echo "Keep a copy of both outside this folder."
}

# ---- the same in every project with installers ----
fail() { echo "$1" >&2; exit 1; }
say() { printf '\n== %s\n' "$1"; }

[ -n "$version" ] || fail "This project has no version"

# For every installer: the commit it was built from.
state="$(git rev-parse --absolute-git-dir)/ci-cd-exec"
mkdir -p "$state"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

# <program> <Homebrew package>, and so on: installs the packages whose program is not there.
brew_tools() {
  xcode-select -p >/dev/null 2>&1 || {
    xcode-select --install || true
    fail "Command Line Tools are missing: finish the installation that has just opened, then run this again"
  }
  command -v brew >/dev/null || fail "Install Homebrew first: https://brew.sh"
  local packages=""
  while [ $# -gt 0 ]; do
    command -v "$1" >/dev/null 2>&1 || packages="$packages $2"
    shift 2
  done
  [ -n "$packages" ] || return 0
  say "Installing$packages"
  # shellcheck disable=SC2086
  brew install $packages
}

# JDK 17 and the parts of the Android SDK, given as sdkmanager names them. Where it asks to accept a
# license, that is yours to answer.
android_sdk() {
  brew_tools /opt/homebrew/opt/openjdk@17/bin/java openjdk@17
  export JAVA_HOME=/opt/homebrew/opt/openjdk@17
  export ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}"
  local manager="$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" part folder
  [ -x "$manager" ] || brew install --cask android-commandlinetools
  for part in "$@"; do
    folder="$ANDROID_HOME/$(printf '%s' "$part" | tr ';' '/')"
    [ -d "$folder" ] || "$manager" "$part"
  done
}
newest() { ls -d "$1"/* | sort -V | tail -1; }

# The key makes an update an update: Android refuses a version signed with another one. It is made
# once and must be kept.
signing_key() {
  [ -f keystore.properties ] && [ -f release.jks ] && return 0
  fail "There is no signing key. Copy yours to release.jks and keystore.properties.
If there has never been one, make it with  ci-cd-exec/build.sh --new-key
A TV with sottp signed with another key will not take the update."
}

# Gradle may still be writing there for a moment after a build.
remove() { rm -rf "$@" 2>/dev/null || { sleep 3; rm -rf "$@"; } || echo "Not everything could be deleted: $*" >&2; }

# Puts a finished file into installers/.
publish() { # <built file> <platform>
  local to
  to=$(installer "$2")
  mkdir -p installers
  cp "$1" "installers/$to.part"
  mv "installers/$to.part" "installers/$to"
  echo "$built_from" >"$state/$to"
}

extension() {
  case $1 in macos) echo dmg ;; windows) echo exe ;; android) echo apk ;; esac
}

build() { # [platform]...
  local platform
  [ $# -gt 0 ] || set -- $platforms
  for platform in "$@"; do
    case " $platforms " in *" $platform "*) ;; *) fail "Unknown platform: $platform. There are: $platforms" ;; esac
  done
  built_from=$(git rev-parse HEAD)
  if [ -n "$(git status --porcelain)" ]; then
    echo "Also in this build: changes that are not committed yet"
    built_from=uncommitted
  fi
  tools "$@"

  say "Deleting the old build"
  for platform in "$@"; do
    find installers -maxdepth 1 -type f -name "*.$(extension "$platform")" -print -delete 2>/dev/null || true
  done
  # Also when the build fails or is stopped.
  trap 'rm -rf "$work"; clean' EXIT
  clean
  for platform in "$@"; do
    say "Building $(installer "$platform")"
    "build_$platform"
  done
}

# push.sh needs only what is above.
[ "${BASH_SOURCE[0]}" = "$0" ] || return 0

[ "$(git branch --show-current)" = main ] || fail "Switch to main first"
if [ "${1-}" = --new-key ]; then new_key; shift; fi
build "$@"
say "Done: $version"
ls -lh installers
