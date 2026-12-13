#!/usr/bin/env bash
# Fails the build if the APK can reach the network, read shared storage, is debuggable, or allows backup.
set -euo pipefail
APK="$1"
AAPT2="$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)/aapt2"

echo "== Permissions in $APK"
PERMS="$("$AAPT2" dump permissions "$APK")"
echo "$PERMS"

FORBIDDEN=(
  android.permission.INTERNET
  android.permission.ACCESS_NETWORK_STATE
  android.permission.ACCESS_WIFI_STATE
  android.permission.CHANGE_NETWORK_STATE
  android.permission.READ_EXTERNAL_STORAGE
  android.permission.WRITE_EXTERNAL_STORAGE
  android.permission.MANAGE_EXTERNAL_STORAGE
  android.permission.READ_MEDIA_IMAGES
  android.permission.READ_MEDIA_VISUAL_USER_SELECTED
  android.permission.READ_CONTACTS
  android.permission.ACCESS_FINE_LOCATION
  android.permission.ACCESS_COARSE_LOCATION
  android.permission.CAMERA
  android.permission.RECORD_AUDIO
  com.google.android.gms.permission.AD_ID
)
fail=0
for p in "${FORBIDDEN[@]}"; do
  if grep -q "'$p'" <<<"$PERMS"; then
    echo "::error::Forbidden permission in APK: $p"
    fail=1
  fi
done

echo "== Manifest flags"
MANIFEST="$("$AAPT2" dump xmltree --file AndroidManifest.xml "$APK")"
if grep -Eq 'android:debuggable\([^)]*\)=(true|-1)' <<<"$MANIFEST"; then
  echo "::error::APK is debuggable"; fail=1
fi
if ! grep -Eq 'android:allowBackup\([^)]*\)=false' <<<"$MANIFEST"; then
  echo "::error::allowBackup is not false"; fail=1
fi
if grep -Eq 'android:usesCleartextTraffic\([^)]*\)=(true|-1)' <<<"$MANIFEST"; then
  echo "::error::Cleartext traffic allowed"; fail=1
fi
grep -E 'allowBackup|debuggable|dataExtractionRules|fullBackupContent' <<<"$MANIFEST" || true

if [ "$fail" -ne 0 ]; then exit 1; fi
echo "APK audit passed: no network, no shared-storage access, not debuggable, no backups."
