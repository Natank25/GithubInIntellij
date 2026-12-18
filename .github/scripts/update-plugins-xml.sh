#!/usr/bin/env bash
# Prints the updatePlugins.xml of a custom plugin repository for one plugin ZIP: the plugin's id, name, version and
# since-build / until-build come from the plugin.xml inside the ZIP, the download URL is given.
# The IDE reads it from Settings > Plugins > Manage Plugin Repositories and offers newer versions as updates.
#
# Usage: update-plugins-xml.sh <plugin.zip> <download URL of the ZIP>
set -euo pipefail

zip="$1"
url="$2"

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

# The plugin's own jar is the one with META-INF/plugin.xml among the ZIP's lib/*.jar.
unzip -q "$zip" '*/lib/*.jar' -d "$work"
manifest=""
for jar in "$work"/*/lib/*.jar; do
  if unzip -l "$jar" META-INF/plugin.xml > /dev/null 2>&1; then
    manifest=$(unzip -p "$jar" META-INF/plugin.xml)
    break
  fi
done
if [[ -z "$manifest" ]]; then
  echo "No META-INF/plugin.xml in $zip" >&2
  exit 1
fi

# The first <tag>…</tag> of the manifest (the plugin's own; dependencies and extensions come after).
element() { sed -n "s:.*<$1>\([^<]*\)</$1>.*:\1:p" <<< "$manifest" | head -n 1; }
attribute() { sed -n "s:.*<idea-version[^>]*$1=\"\([^\"]*\)\".*:\1:p" <<< "$manifest" | head -n 1; }

id=$(element id)
name=$(element name)
version=$(element version)
since=$(attribute since-build)
until=$(attribute until-build)

if [[ -z "$id" || -z "$version" || -z "$since" ]]; then
  echo "The plugin.xml in $zip lacks its id, version or since-build" >&2
  exit 1
fi

echo '<?xml version="1.0" encoding="UTF-8"?>'
echo '<plugins>'
echo "  <plugin id=\"$id\" url=\"$url\" version=\"$version\">"
echo "    <name>$name</name>"
if [[ -n "$until" ]]; then
  echo "    <idea-version since-build=\"$since\" until-build=\"$until\"/>"
else
  echo "    <idea-version since-build=\"$since\"/>"
fi
echo '  </plugin>'
echo '</plugins>'
