#!/usr/bin/env bash
# Self-contained build script (not the official Gradle wrapper): downloads JDK 17, Gradle and Android SDK once.
set -e
cd "$(dirname "$0")"
TOOLS="$HOME/.mira-build"
SDK="$TOOLS/sdk"
mkdir -p "$TOOLS"

if [ ! -x "$TOOLS/jdk/bin/java" ]; then
  echo "Downloading JDK 17..."
  curl -fL -o "$TOOLS/jdk.tar.gz" "https://api.adoptium.net/v3/binary/latest/17/ga/linux/x64/jdk/hotspot/normal/eclipse"
  mkdir -p "$TOOLS/jdk"
  tar -xzf "$TOOLS/jdk.tar.gz" -C "$TOOLS/jdk" --strip-components=1
fi
export JAVA_HOME="$TOOLS/jdk"

if [ ! -x "$TOOLS/gradle-8.10.2/bin/gradle" ]; then
  echo "Downloading Gradle..."
  curl -fL -o "$TOOLS/gradle.zip" "https://services.gradle.org/distributions/gradle-8.10.2-bin.zip"
  unzip -q -o "$TOOLS/gradle.zip" -d "$TOOLS"
fi

SDKM="$SDK/cmdline-tools/latest/bin/sdkmanager"
if [ ! -x "$SDKM" ]; then
  echo "Downloading Android tools..."
  curl -fL -o "$TOOLS/cmd.zip" "https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip"
  mkdir -p "$SDK/cmdline-tools"
  rm -rf "$SDK/cmdline-tools/latest" "$SDK/cmdline-tools/cmdline-tools"
  unzip -q -o "$TOOLS/cmd.zip" -d "$SDK/cmdline-tools"
  mv "$SDK/cmdline-tools/cmdline-tools" "$SDK/cmdline-tools/latest"
fi
yes | "$SDKM" --licenses >/dev/null || true
"$SDKM" "platform-tools" "platforms;android-35" "build-tools;34.0.0" >/dev/null

export ANDROID_HOME="$SDK"
exec "$TOOLS/gradle-8.10.2/bin/gradle" --no-daemon "$@"
