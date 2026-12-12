#!/usr/bin/env bash
# Prepares the CI runner container (Ubuntu 24.04, run as root inside it):
# the user `runner`, the Android SDK, gh and the GitHub Actions runner,
# unregistered. docs/ci-runner.md says how to register it afterwards.
# Safe to run again.
set -euo pipefail
export DEBIAN_FRONTEND=noninteractive

apt-get update -qq
# libicu74: the runner (.NET) needs it, and its own installer does not find
# it on 24.04.
apt-get install -y -qq curl ca-certificates git jq unzip zip openjdk-21-jdk-headless \
  unattended-upgrades locales libicu74 >/dev/null
locale-gen en_US.UTF-8 >/dev/null

# gh, from GitHub's own package repository: the release job publishes with it.
if ! command -v gh >/dev/null; then
  curl -fsSL https://cli.github.com/packages/githubcli-archive-keyring.gpg \
    -o /usr/share/keyrings/githubcli-archive-keyring.gpg
  echo "deb [arch=amd64 signed-by=/usr/share/keyrings/githubcli-archive-keyring.gpg] https://cli.github.com/packages stable main" \
    > /etc/apt/sources.list.d/github-cli.list
  apt-get update -qq && apt-get install -y -qq gh >/dev/null
fi

id runner >/dev/null 2>&1 || useradd --create-home --shell /bin/bash runner
home=/home/runner

# The Android SDK, owned by the runner, so the Android Gradle plugin can
# fetch the build tools and platforms a build asks for by itself.
sdk=/opt/android-sdk
if [ ! -x "$sdk/cmdline-tools/latest/bin/sdkmanager" ]; then
  # https://developer.android.com/studio#command-line-tools-only
  tools_url=$(curl -fsSL https://dl.google.com/android/repository/repository2-3.xml |
    grep -oE 'commandlinetools-linux-[0-9]+_latest\.zip' | sort -V | tail -1)
  tmp=$(mktemp -d)
  curl -fsSL "https://dl.google.com/android/repository/$tools_url" -o "$tmp/tools.zip"
  mkdir -p "$sdk/cmdline-tools"
  unzip -q "$tmp/tools.zip" -d "$tmp"
  rm -rf "$sdk/cmdline-tools/latest"
  mv "$tmp/cmdline-tools" "$sdk/cmdline-tools/latest"
  rm -rf "$tmp"
fi
chown -R runner:runner "$sdk"
# sdkmanager now hands over to the Android CLI (`android sdk`), whose
# package names use slashes and a minor version: platforms/android-37.0.
compile_sdk=${COMPILE_SDK:-37}
sudo -u runner bash -c "cd /tmp && $sdk/cmdline-tools/latest/bin/android --no-metrics --sdk=$sdk \
  sdk install platform-tools platforms/android-$compile_sdk.0 >/dev/null"

# The Actions runner, checked against the checksum in its release notes.
if [ ! -x "$home/actions-runner/config.sh" ]; then
  release=$(curl -fsSL https://api.github.com/repos/actions/runner/releases/latest)
  version=$(jq -r .tag_name <<<"$release" | sed 's/^v//')
  file="actions-runner-linux-x64-$version.tar.gz"
  sum=$(jq -r .body <<<"$release" | grep -oE "<!-- BEGIN SHA linux-x64 -->[0-9a-f]{64}" | grep -oE '[0-9a-f]{64}')
  test -n "$sum"
  mkdir -p "$home/actions-runner"
  curl -fsSL "https://github.com/actions/runner/releases/download/v$version/$file" -o "/tmp/$file"
  echo "$sum  /tmp/$file" | sha256sum -c --quiet
  tar -xzf "/tmp/$file" -C "$home/actions-runner"
  rm "/tmp/$file"
  "$home/actions-runner/bin/installdependencies.sh" >/dev/null
fi
# What GitHub's images set and the build expects.
cat > "$home/actions-runner/.env" <<ENV
ANDROID_HOME=$sdk
ANDROID_SDK_ROOT=$sdk
LANG=en_US.UTF-8
ENV
chown -R runner:runner "$home"
echo "ready: runner unpacked in $home/actions-runner (not registered), SDK in $sdk"
