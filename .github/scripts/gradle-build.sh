#!/usr/bin/env bash
set -euo pipefail

for attempt in 1 2 3; do
  if ./gradlew --no-daemon --max-workers=2 clean test shadowJar && .github/scripts/check-jar-contents.sh; then
    exit 0
  fi

  if [[ $attempt -eq 3 ]]; then
    echo "Gradle build failed after ${attempt} attempts" >&2
    exit 1
  fi

  delay=$((attempt * 30))
  echo "Gradle build failed; retrying in ${delay} seconds" >&2
  sleep "$delay"
done
