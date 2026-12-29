#!/usr/bin/env bash
# Source from Git Bash. Changes are limited to this shell.
_matrix_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"

_matrix_is_java21() {
  local path="$1"
  [[ -n "$path" && -x "$path/bin/java.exe" && -x "$path/bin/javac.exe" ]] &&
    "$path/bin/java.exe" -XshowSettings:properties -version 2>&1 |
      grep -Eq '^[[:space:]]*java\.specification\.version[[:space:]]*=[[:space:]]*21[[:space:]]*$'
}

_matrix_java_home() {
  local requested="${MATRIX_JAVA_HOME:-}" candidate native installed=""
  if [[ -n "$requested" ]]; then
    candidate="$(cygpath -u "$requested")" || return 1
    if _matrix_is_java21 "$candidate"; then
      printf '%s\n' "$candidate"
      return
    fi
    printf '%s\n' 'MATRIX_JAVA_HOME must point to a Windows JDK 21 installation.' >&2
    return 1
  fi

  native="$(type -P java.exe || true)"
  if [[ -n "$native" ]]; then
    installed="$(dirname -- "$(dirname -- "$native")")"
  fi
  for candidate in "${JAVA_HOME:-}" '/d/bakend/sdk/jdk-21/jdk-21.0.11+10' "$installed"; do
    [[ -n "$candidate" ]] || continue
    candidate="$(cygpath -u "$candidate")" || continue
    if _matrix_is_java21 "$candidate"; then
      printf '%s\n' "$candidate"
      return
    fi
  done
  printf '%s\n' 'Windows JDK 21 was not found. Set MATRIX_JAVA_HOME to the JDK installation directory.' >&2
  return 1
}

if _matrix_selected_java="$(_matrix_java_home)"; then
  export JAVA_HOME="$_matrix_selected_java"
  _matrix_pg_bin="$(cygpath -u "${MATRIX_PG_BIN:-/d/PostgreSQL/18/bin}")"
  case ":$PATH:" in
    *":$_matrix_pg_bin:"*) ;;
    *) export PATH="$_matrix_pg_bin:$PATH" ;;
  esac
  case "$PATH:" in
    "$JAVA_HOME/bin:"*) ;;
    *) export PATH="$JAVA_HOME/bin:$PATH" ;;
  esac
fi
unset _matrix_selected_java _matrix_pg_bin

_matrix_local() {
  local powershell="${MATRIX_PWSH:-}" script java_home
  if [[ -n "$powershell" ]]; then
    powershell="$(cygpath -u "$powershell")" || return 1
  else
    powershell="$(type -P pwsh.exe || true)"
  fi
  if [[ -z "$powershell" ]]; then
    printf '%s\n' 'PowerShell 7.4 or later is required. Add pwsh.exe to PATH or set MATRIX_PWSH to its full path.' >&2
    return 1
  fi
  script="$(cygpath -aw "$_matrix_root/scripts/local.ps1")" || return 1
  case "$1" in
    build|up|platform|agent)
      java_home="$(_matrix_java_home)" || return 1
      java_home="$(cygpath -aw "$java_home")" || return 1
      MSYS2_ARG_CONV_EXCL='*' MATRIX_JAVA_HOME="$java_home" JAVA_HOME="$java_home" \
        "$powershell" -NoProfile -File "$script" "$@"
      ;;
    *)
      MSYS2_ARG_CONV_EXCL='*' "$powershell" -NoProfile -File "$script" "$@"
      ;;
  esac
}

# Usage: matrix_build|matrix_up|matrix_ready [dev|test] [local|mock|cloud]
matrix_build() { _matrix_local build "${1:-dev}" "${2:-local}"; }
matrix_up() { _matrix_local up "${1:-dev}" "${2:-local}"; }
matrix_ready() { _matrix_local ready "${1:-dev}" "${2:-local}"; }
matrix_status() { _matrix_local status; }
matrix_stop() { _matrix_local stop; }
# Usage: matrix_start platform|agent|admin|web|mock [dev|test] [local|mock|cloud]
matrix_start() { _matrix_local "${1:?Usage: matrix_start component [database] [provider]}" "${2:-dev}" "${3:-local}"; }

matrix_check() {
  _matrix_java_home >/dev/null &&
    java -version && mvn -version && node --version && npm --version &&
    pg_isready -h 127.0.0.1 -p 5432 &&
    curl -fsS --noproxy 127.0.0.1 http://127.0.0.1:11434/api/version && echo
}

matrix_setup_db() (
  set -eu
  set +x
  unset PGSERVICE PGOPTIONS
  local db exists
  export PGCONNECT_TIMEOUT=5
  local client=(psql -X -w -h 127.0.0.1 -p 5432 -U postgres -v ON_ERROR_STOP=1)
  if ! "${client[@]}" -d postgres -Atqc 'SELECT 1' >/dev/null 2>&1; then
    pg_isready -h 127.0.0.1 -p 5432 -t 5 || exit 1
    read -rs -p 'PostgreSQL 127.0.0.1:5432 | postgres password: ' PGPASSWORD
    echo
    export PGPASSWORD
  fi
  for db in llm_matrix_dev llm_matrix_test; do
    exists=$("${client[@]}" -d postgres -Atc "SELECT count(*) FROM pg_database WHERE datname='$db'")
    if [[ "$exists" == 0 ]]; then
      "${client[@]}" -d postgres -c "CREATE DATABASE $db ENCODING 'UTF8' TEMPLATE template0"
    fi
    "${client[@]}" -d "$db" -c 'CREATE EXTENSION IF NOT EXISTS vector' -c "
      CREATE TEMP TABLE matrix_vector_check (v vector(1024));
      INSERT INTO matrix_vector_check VALUES (array_fill(1::real, ARRAY[1024])::vector);
      SELECT current_database(),extversion,vector_dims(v) AS dims,v <=> v AS self_distance
      FROM pg_extension CROSS JOIN matrix_vector_check WHERE extname='vector';"
  done
)
