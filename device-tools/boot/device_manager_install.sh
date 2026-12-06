#!/system/bin/sh

apk=$1
version=$2
package=io.github.hxyspace.zte.devicetools

case "$version" in
    ''|*[!0-9]*) exit 1 ;;
esac
[ -r "$apk" ] || exit 1

installed=$(cmd package list packages --user 0 --show-versioncode "$package") || exit 1
current=$(printf '%s\n' "$installed" | awk -v prefix="package:$package" '
    $1 == prefix && $2 ~ /^versionCode:[0-9]+$/ { sub(/^versionCode:/, "", $2); print $2 }
')
if [ -n "$current" ] && [ "$current" -ge "$version" ]; then
    exit 0
fi

size=$(stat -c %s "$apk") || exit 1
# Package Manager checks replacement signatures and rejects downgrades.
if cmd package install --user 0 -r -S "$size" < "$apk" >/dev/null 2>&1; then
    log -t DeviceManagerInstall "Device Manager installed for user 0"
else
    log -t DeviceManagerInstall "Device Manager install did not complete"
    exit 1
fi
