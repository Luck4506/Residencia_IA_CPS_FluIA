#!/bin/sh
set -eu

estado="${1:?Informe o mesmo diretório --estado usado no servidor.}"
adb_bin="${ADB:-${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb}"
test -s "$estado/bridge.key"
porta=8766
pacote=com.fluia.fluiagent.local
case "${2:-}" in
    --teste-monitor) porta=18766; pacote=com.fluia.fluiagent.local.monitorcheck ;;
    "") ;;
    *) exit 2 ;;
esac
"$adb_bin" reverse "tcp:$porta" "tcp:$porta"
"$adb_bin" shell -T run-as "$pacote" sh -c \
    "'umask 077; mkdir -p no_backup && cat > no_backup/fluia-local-key'" < "$estado/bridge.key"
