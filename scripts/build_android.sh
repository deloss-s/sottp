#!/bin/sh
# Builds installers/sottp-<version>-Android.apk, one file for 32-bit and 64-bit TVs.
#   scripts/build_android.sh             build
#   scripts/build_android.sh --new-key   make the signing key first (once, ever)
set -eu
cd "$(dirname "$0")/.."

export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17}"
export ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}"
export LANG=en_US.UTF-8 LC_ALL=en_US.UTF-8 CI=true

name=sottp
version=$(sed -n 's/^appVersion=//p' gradle.properties)
built=app/build/outputs/apk/release/app-release.apk

# The key makes an update an update: Android refuses a version signed with
# another one. It is made once and must be kept.
if [ ! -f keystore.properties ]; then
  if [ "${1:-}" != --new-key ]; then
    cat >&2 <<'TEXT'
There is no signing key. Copy yours to release.jks and keystore.properties.
If there has never been one, make it with

  scripts/build_android.sh --new-key

A TV with sottp signed with another key will not take the update.
TEXT
    exit 1
  fi
  if [ -e release.jks ]; then
    echo "release.jks is there, but keystore.properties is missing" >&2
    exit 1
  fi
  umask 077
  KEY_PASSWORD=$(openssl rand -hex 24)
  export KEY_PASSWORD
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore release.jks -storetype PKCS12 \
    -storepass:env KEY_PASSWORD -alias "$name" -keyalg RSA -keysize 4096 \
    -validity 36500 -dname "CN=$name" 2> /dev/null
  printf 'storeFile=release.jks\nkeyAlias=%s\npassword=%s\n' "$name" "$KEY_PASSWORD" \
    > keystore.properties
  unset KEY_PASSWORD
  umask 022
  echo "Made a new key: release.jks and keystore.properties."
  echo "Keep a copy of both outside this folder."
fi

./gradlew --console=plain -q :app:assembleRelease

tools=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
"$tools/apksigner" verify --print-certs "$built" | grep -q "CN=$name" || {
  echo "The APK is not signed with the release key" >&2
  exit 1
}
abis=$("$tools/aapt2" dump badging "$built" | grep '^native-code')
for abi in armeabi-v7a arm64-v8a; do
  case $abis in
    *"'$abi'"*) ;;
    *) echo "The APK has no $abi libraries" >&2; exit 1 ;;
  esac
done

mkdir -p installers
apk="installers/$name-$version-Android.apk"
cp "$built" "$apk.new"
rm -f installers/"$name"-*-Android.apk
mv "$apk.new" "$apk"
echo "$apk"
