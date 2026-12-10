#!/bin/sh
set -eu

estado="${1:?Informe o mesmo diretório --estado usado no servidor.}"
adb_bin="${ADB:-${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb}"
test -s "$estado/bridge.key"
porta=8766
pacote=com.fluia.fluiagent.local
case "${2:-}" in
    --cenarios|--validacao-cenarios)
        case "${ANDROID_SERIAL:-}" in
            emulator-[0-9]*) ;;
            *) printf '%s\n' 'Defina ANDROID_SERIAL para o AVD de cenários.' >&2; exit 2 ;;
        esac
        porta=28766
        if [ "$2" = "--validacao-cenarios" ]; then porta=28767; fi
        pacote=com.fluia.fluiagent.local.scenarios ;;
    --teste-monitor) porta=18766; pacote=com.fluia.fluiagent.local.monitorcheck ;;
    "") ;;
    *) exit 2 ;;
esac
"$adb_bin" reverse "tcp:$porta" "tcp:$porta"
"$adb_bin" shell -T run-as "$pacote" sh -c \
    "'umask 077; mkdir -p no_backup && cat > no_backup/fluia-local-key'" < "$estado/bridge.key"
