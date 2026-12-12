#!/usr/bin/env bash
set -euo pipefail

mapfile -t artifacts < <(find build/libs -maxdepth 1 -name 'MineFi-*.jar' -print)
if [[ ${#artifacts[@]} -ne 1 ]]; then
  echo "Expected one MineFi release JAR, found ${#artifacts[@]}" >&2
  exit 1
fi

contents=$(jar tf "${artifacts[0]}")
for prefix in \
  org/bukkit/ \
  io/papermc/ \
  com/destroystokyo/ \
  net/md_5/bungee/ \
  net/milkbowl/vault/ \
  com/google/gson/ \
  okhttp3/ \
  okio/ \
  org/sqlite/
do
  if grep -q "^${prefix}" <<< "$contents"; then
    echo "Release JAR unexpectedly contains ${prefix} classes" >&2
    exit 1
  fi
done

echo "Release JAR contains no server, Vault, Gson, OkHttp, Okio, or SQLite classes"
