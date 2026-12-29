#!/usr/bin/env bash
set -Eeuo pipefail

DEPLOY_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
cd "$DEPLOY_DIR"
[[ -f .env ]] || { echo '缺少 deploy/.env。' >&2; exit 1; }
chmod 600 .env
mkdir -p backups
chmod 700 backups
stamp="$(date -u +%Y%m%dT%H%M%SZ)"
out="backups/llm-matrix-${stamp}.dump"
docker compose -f compose.yaml exec -T db sh -ec 'pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Fc' > "$out"
chmod 600 "$out"
[[ -s "$out" ]] || { rm -f -- "$out"; echo '数据库备份为空，已删除该文件。' >&2; exit 1; }
if ! docker compose -f compose.yaml exec -T db pg_restore --list < "$out" >/dev/null; then
  rm -f -- "$out"
  echo 'pg_restore 无法读取备份，已删除该文件。' >&2
  exit 1
fi
printf '数据库备份完成：%s\n' "$out"
printf '备份格式检查通过。文件：%s\n' "$out"
echo '恢复前请停止写入并另行确认目标数据库。此脚本不会自动覆盖或恢复数据库。'
