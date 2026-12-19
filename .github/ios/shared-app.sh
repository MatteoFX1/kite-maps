#!/bin/bash
# Builds Kite's shared app (android/shared, the same code as on Android) for the iPhone project:
#   Frameworks/KiteShared.xcframework        the app itself
#   Frameworks/res/compose-resources         its fonts, pictures and the map's texts
# Usage: .github/ios/shared-app.sh release   (iPhone only, optimised: for Kite.ipa and TestFlight)
#        .github/ios/shared-app.sh sim       (simulator only, quicker: for screenshots)
set -euo pipefail
cd "$(dirname "$0")/../.."
ROOT=$PWD
rm -rf Frameworks && mkdir -p Frameworks
cd android
if [ "${1:-release}" = "sim" ]; then
  ./gradlew --no-daemon -PnoAndroid :shared:linkDebugFrameworkIosSimulatorArm64
  xcodebuild -create-xcframework \
    -framework shared/build/bin/iosSimulatorArm64/debugFramework/KiteShared.framework \
    -output "$ROOT/Frameworks/KiteShared.xcframework"
  PLATFORM=iphonesimulator
else
  # Only the real iPhone's half is built. Before, the simulator's half was built too (optimised,
  # about 20 minutes) and then never used: Kite.ipa and TestFlight only ever hold the iPhone half.
  # The optimised link is the build's biggest job: at the usual 4 GB it ran out of memory on GitHub's
  # Mac runners (29354e7). 5 GB leaves the runner about 2 GB for everything else.
  ./gradlew --no-daemon -PnoAndroid "-Dorg.gradle.jvmargs=-Xmx5g -Dfile.encoding=UTF-8" :shared:linkReleaseFrameworkIosArm64
  OUT=$PWD/shared/build/bin/iosArm64/releaseFramework
  # The crash-report symbols go along when the build made them (TestFlight shows readable crashes).
  SYMS=(); [ -d "$OUT/KiteShared.framework.dSYM" ] && SYMS=(-debug-symbols "$OUT/KiteShared.framework.dSYM")
  xcodebuild -create-xcframework \
    -framework "$OUT/KiteShared.framework" ${SYMS[@]+"${SYMS[@]}"} \
    -output "$ROOT/Frameworks/KiteShared.xcframework"
  PLATFORM=iphoneos
fi
PLATFORM_NAME=$PLATFORM ARCHS=arm64 BUILT_PRODUCTS_DIR="$ROOT/Frameworks" UNLOCALIZED_RESOURCES_FOLDER_PATH=res \
  ./gradlew --no-daemon -PnoAndroid :shared:syncComposeResourcesForIos
ls "$ROOT/Frameworks" "$ROOT/Frameworks/res/compose-resources/composeResources"
# The Kotlin compiler's helper keeps running (and holding gigabytes) for hours after the build;
# on the Mac runners that starves the iPhone simulator used for the screenshots. Stop it.
pkill -f KotlinCompileDaemon || true
