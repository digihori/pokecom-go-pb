#!/bin/bash
set -euo pipefail

project_dir="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
cd "$project_dir"

is_jdk21() {
    local candidate="$1" version
    [[ -x "$candidate/bin/java" && -x "$candidate/bin/javac" ]] || return 1
    version="$("$candidate/bin/java" -version 2>&1)" || return 1
    case "$version" in
        *'version "21.'*|*'version "21"'*) return 0 ;;
        *) return 1 ;;
    esac
}

if ! is_jdk21 "${JAVA_HOME:-}"; then
    detected_jdk="$(/usr/libexec/java_home -v 21 2>/dev/null || true)"
    if ! is_jdk21 "$detected_jdk"; then
        echo 'JBR/JDK 21が見つかりません。インストール後、JAVA_HOMEを設定して再実行してください。' >&2
        exit 1
    fi
    export JAVA_HOME="$detected_jdk"
fi

printf 'Pokecom PB Atelierをビルドして起動します。\nJDK: %s\n' "$JAVA_HOME"
exec ./gradlew --console=plain :desktop-app:run "$@"
