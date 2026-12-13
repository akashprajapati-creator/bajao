#!/bin/sh
# Must run on this Mac: updates only install when signed with the same debug key as the app on the phone.
set -e
cd "$(dirname "$0")/.."
export JAVA_HOME=/usr/local/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
./gradlew :app:assembleRelease -q
VERSION=$(python3 -c 'import json; print(json.load(open("app/build/outputs/apk/release/output-metadata.json"))["elements"][0]["versionName"])')
APK="build/Bajao-$VERSION.apk"
mkdir -p build
cp app/build/outputs/apk/release/app-release.apk "$APK"
gh release create "v$VERSION" "$APK" --repo akashprajapati-creator/bajao --title "Bajao $VERSION" --notes "${1:-New version}"
echo "Released $VERSION"
