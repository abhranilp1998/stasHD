#!/usr/bin/env bash
set -euo pipefail

# Only the ephemeral GitHub runner may clean SDK package/download state.
[[ "${GITHUB_ACTIONS:-}" == true ]] || { echo 'This installer is for GitHub Actions only.' >&2; exit 1; }
sdk_root="$(realpath "${ANDROID_HOME:?Android SDK is required}")"
runner_home="$(realpath "${HOME:?Runner home is required}")"
[[ "$sdk_root" != / && -d "$sdk_root/cmdline-tools" && "$runner_home" != / ]] || exit 1
image="$sdk_root/system-images/android-35/google_apis/x86_64"
cache="$(realpath -m "$runner_home/.android/cache")"
[[ "$cache" == "$runner_home/"* ]] || exit 1

for attempt in 1 2 3; do
  echo "Installing Android test image (attempt $attempt/3)"
  df -h "$sdk_root"
  if sdkmanager --install 'emulator' 'system-images;android-35;google_apis;x86_64' &&
      [[ -x "$sdk_root/emulator/emulator" && -s "$image/system.img" && -s "$image/ramdisk.img" ]]; then
    exit 0
  fi
  if [[ "$attempt" == 3 ]]; then
    echo 'Android test SDK installation failed; no device tests were run.' >&2
    exit 1
  fi
  # Fixed package paths under the verified SDK, plus the verified runner's download cache.
  # Do not touch AVDs, user data, platform SDKs, or signing material.
  rm -rf -- "$image" "$sdk_root/emulator" "$sdk_root/.temp" "$cache"
  sleep 5
done
