#!/bin/bash
# Build the release APK. Requires JDK 17 and the Android SDK
# (platform 34, build-tools 35) with sdk.dir set in local.properties
# or ANDROID_HOME exported. See README for details.
set -e
cd "$(dirname "$0")"
if [ -x ./gradlew ]; then
  GRADLE=./gradlew
elif command -v gradle >/dev/null 2>&1; then
  GRADLE=gradle
else
  echo "Gradle not found. Install Gradle 8.9+ or open the project in Android Studio." >&2
  exit 1
fi
"$GRADLE" assembleRelease --console=plain "$@"
cp app/build/outputs/apk/release/app-release.apk duanju-player.apk
ls -lh duanju-player.apk
