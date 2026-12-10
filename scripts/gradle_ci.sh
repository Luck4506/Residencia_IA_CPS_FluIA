#!/usr/bin/env bash
# Repete somente falhas de resolução/download; testes e compilação continuam bloqueantes.
set -uo pipefail
log_dir="${RUNNER_TEMP:-${TMPDIR:-/tmp}}/fluia-gradle-logs"
mkdir -p "$log_dir"
for attempt in 1 2; do
  log_file="$log_dir/attempt-$attempt.log"
  "${GRADLE_EXECUTABLE:-./gradlew}" "$@" --stacktrace --info 2>&1 | tee "$log_file"
  result=${PIPESTATUS[0]}
  if [ "$result" -eq 0 ]; then exit 0; fi
  if [ "$attempt" -eq 2 ] || ! grep -Eq \
    "could not resolve plugin artifact|Could not resolve all (files|artifacts|dependencies)|Could not (GET|HEAD)|Could not download|Remote host terminated the handshake|Connection timed out|Read timed out" "$log_file"; then
    exit "$result"
  fi
  echo 'Falha de resolução de dependências; nova tentativa única em 15 segundos.'
  sleep "${FLUIA_GRADLE_RETRY_DELAY_SECONDS:-15}"
done
