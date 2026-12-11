#!/usr/bin/env bash
set -euo pipefail

if [[ $# -ne 2 ]]; then
  echo "Usage: $0 <minecraft-version> <plugin-jar>" >&2
  exit 2
fi

minecraft_version=$1
plugin_jar=$2

if [[ ! -f $plugin_jar ]]; then
  echo "Plugin JAR not found: $plugin_jar" >&2
  exit 2
fi

server_dir=$(mktemp -d)
server_pid=""

cleanup() {
  if [[ -n $server_pid ]] && kill -0 "$server_pid" 2>/dev/null; then
    kill "$server_pid" 2>/dev/null || true
    wait "$server_pid" 2>/dev/null || true
  fi
  rm -rf -- "$server_dir"
}
trap cleanup EXIT

builds_url="https://fill.papermc.io/v3/projects/paper/versions/${minecraft_version}/builds"
build_metadata=$(curl --fail --silent --show-error --location "$builds_url")
download_url=$(jq -r '([.[] | select(.channel == "STABLE")][0] // .[0]).downloads["server:default"].url' <<< "$build_metadata")
expected_sha256=$(jq -r '([.[] | select(.channel == "STABLE")][0] // .[0]).downloads["server:default"].checksums.sha256' <<< "$build_metadata")

if [[ $download_url == "null" || $expected_sha256 == "null" ]]; then
  echo "No Paper build found for Minecraft ${minecraft_version}" >&2
  exit 1
fi

curl --fail --silent --show-error --location "$download_url" --output "$server_dir/paper.jar"
printf '%s  %s\n' "$expected_sha256" "$server_dir/paper.jar" | sha256sum --check --status

mkdir "$server_dir/plugins"
cp "$plugin_jar" "$server_dir/plugins/MineFi.jar"
printf 'eula=true\n' > "$server_dir/eula.txt"
printf 'online-mode=false\nserver-ip=127.0.0.1\nserver-port=25566\nspawn-protection=0\n' > "$server_dir/server.properties"
mkfifo "$server_dir/console"

exec 3<> "$server_dir/console"
(
  cd "$server_dir"
  java -Xms512M -Xmx1G -jar paper.jar --nogui < console > server.log 2>&1
) &
server_pid=$!

for _ in $(seq 1 300); do
  if grep -Fq "[MineFi] MineFi enabled" "$server_dir/server.log"; then
    printf 'stop\n' >&3
    wait "$server_pid" || true
    server_pid=""
    echo "MineFi loaded successfully on Paper ${minecraft_version}"
    exit 0
  fi

  if ! kill -0 "$server_pid" 2>/dev/null; then
    echo "Paper ${minecraft_version} stopped before MineFi loaded" >&2
    cat "$server_dir/server.log" >&2
    exit 1
  fi

  sleep 1
done

echo "Timed out waiting for MineFi on Paper ${minecraft_version}" >&2
cat "$server_dir/server.log" >&2
exit 1
