#!/usr/bin/env bash
# Download the android-all jars Robolectric 4.14.1 needs for SDK 34 and 35.
# Tests then read them from a local directory and do not use the network.
set -euo pipefail

dest=${1:?usage: fetch-robolectric.sh <jar-directory>}
mkdir -p "$dest"

m2="${HOME}/.m2/repository/org/robolectric/android-all-instrumented"
# Robolectric 4.14.1 loads these for the SDKs this app tests.
versions=(
  "14-robolectric-10818077-i7"
  "15-robolectric-12650502-i7"
)
bases=(
  "https://repo1.maven.org/maven2/org/robolectric/android-all-instrumented"
  "https://maven-central.storage-download.googleapis.com/maven2/org/robolectric/android-all-instrumented"
)

fetch_one() {
  local version=$1
  local name="android-all-instrumented-${version}.jar"
  local cached="${m2}/${version}/${name}"
  local flat="${dest}/${name}"
  local attempt url tmp

  if [ -f "$flat" ] && [ -s "$flat" ]; then
    echo "already have $name"
    return 0
  fi
  if [ -f "$cached" ] && [ -s "$cached" ]; then
    cp "$cached" "$flat"
    echo "copied $name from the local Maven cache"
    return 0
  fi

  mkdir -p "${m2}/${version}"
  tmp="${cached}.part"
  for attempt in 1 2 3 4 5; do
    for url in "${bases[@]}"; do
      echo "fetch $name attempt $attempt from $url"
      if curl -fsSL --retry 0 --connect-timeout 20 --max-time 180 \
          -o "$tmp" "${url}/${version}/${name}"; then
        if [ -s "$tmp" ]; then
          mv "$tmp" "$cached"
          cp "$cached" "$flat"
          echo "saved $name"
          return 0
        fi
      fi
      rm -f "$tmp"
    done
    echo "fetch $name failed on attempt $attempt" >&2
    sleep $((attempt * 2))
  done
  echo "could not fetch $name after 5 attempts" >&2
  return 1
}

for version in "${versions[@]}"; do
  fetch_one "$version"
done

for version in "${versions[@]}"; do
  name="android-all-instrumented-${version}.jar"
  if [ ! -s "${dest}/${name}" ]; then
    echo "missing ${dest}/${name}" >&2
    exit 1
  fi
done
