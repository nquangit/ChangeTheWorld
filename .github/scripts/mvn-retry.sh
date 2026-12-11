#!/usr/bin/env bash
# Runs Maven, retrying only when Maven Central rate-limits or drops a download (HTTP 429/5xx).
# Real build or test failures fail at once. Usage: mvn-retry.sh <maven args...>
set -uo pipefail
attempts=4
for ((i = 1; i <= attempts; i++)); do
  mvn "$@" 2>&1 | tee mvn.log
  status=${PIPESTATUS[0]}
  [ "$status" -eq 0 ] && exit 0
  if ! grep -qE 'status code: (429|5[0-9][0-9])|Too Many Requests|Could not transfer artifact' mvn.log; then
    exit "$status"
  fi
  [ "$i" -eq "$attempts" ] && break
  wait=$((i * 45))
  echo "::warning::Maven Central download failed (rate limit or server error); retry $i/$((attempts - 1)) in ${wait}s"
  sleep "$wait"
done
echo "::error::Maven downloads still failing after $attempts attempts"
exit 1
