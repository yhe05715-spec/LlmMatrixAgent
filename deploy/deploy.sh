#!/usr/bin/env bash
set -Eeuo pipefail

DEPLOY_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd -- "$DEPLOY_DIR/.." && pwd)"
cd "$DEPLOY_DIR"

fail() { printf '错误：%s\n' "$*" >&2; exit 1; }
require_env() {
  [[ -f .env ]] || fail '缺少 deploy/.env，请从 .env.example 复制并设置强随机密码和密钥。'
  chmod 600 .env
  if grep -Eq '^([A-Z0-9_]+)=replace-with-' .env; then
    fail 'deploy/.env 仍有 replace-with- 示例值，请全部替换为独立随机密钥或密码。'
  fi
  if grep -Eq '^AGENT_PUBLIC_ORIGIN=https://help\.example\.com/?$' .env; then
    fail '请把 AGENT_PUBLIC_ORIGIN 改为实际访客站点的精确来源。'
  fi
}
compose() { docker compose -f compose.yaml "$@"; }
check() {
  command -v docker >/dev/null || fail '未找到 Docker CLI。'
  docker compose version >/dev/null || fail '需要 Docker Compose v2。'
  require_env
  compose config --quiet || fail 'Compose 配置无效，请检查 deploy/.env。'
  [[ -f "$ROOT_DIR/llm-matrix-platform/pom.xml" ]] || fail '尚未找到中台 Maven 工程。'
  [[ -f "$ROOT_DIR/llm-matrix-agent/pom.xml" ]] || fail '尚未找到 Agent Maven 工程。'
  [[ -f "$ROOT_DIR/llm-matrix-platform-frontend/package-lock.json" ]] || fail '中台前端缺少 package-lock.json。'
  [[ -f "$ROOT_DIR/llm-matrix-agent-frontend/package-lock.json" ]] || fail 'Agent 前端缺少 package-lock.json。'
  printf '检查通过：Docker Compose v2、配置和源码构建入口均已就绪。\n'
}
snapshot_previous() {
  local service image previous
  for service in platform agent; do
    image="$(compose images -q "$service" | head -n 1 || true)"
    [[ -n "$image" ]] || continue
    previous="llm-matrix-${service}:previous"
    docker image tag "$image" "$previous"
    printf '保留上一镜像：%s\n' "$previous"
  done
}
case "${1:-}" in
  check) check ;;
  up)
    check
    mkdir -p backups
    if [[ "${SKIP_BACKUP:-0}" != 1 ]] && compose ps --status running --services 2>/dev/null | grep -qx db; then
      "$DEPLOY_DIR/backup.sh"
    fi
    snapshot_previous
    compose build platform agent
    compose up -d --wait --wait-timeout "${DEPLOY_HEALTH_TIMEOUT:-180}" db platform agent
    printf '应用已启动且健康检查通过。查看状态：bash deploy/deploy.sh status\n'
    ;;
  up-public)
    check
    grep -Eq '^PUBLIC_DOMAIN=[^#[:space:]].+' .env || fail '请在 deploy/.env 中设置 PUBLIC_DOMAIN。'
    if grep -Eq '^PUBLIC_DOMAIN=help\.example\.com/?$' .env; then
      fail '请把 PUBLIC_DOMAIN 改为指向此服务器的实际 DNS 名称。'
    fi
    grep -Eq '^AGENT_PUBLIC_ORIGIN=https://[^#[:space:]]+' .env || fail '公开部署必须把 AGENT_PUBLIC_ORIGIN 设为访客站点的 HTTPS 来源。'
    mkdir -p backups
    if [[ "${SKIP_BACKUP:-0}" != 1 ]] && compose ps --status running --services 2>/dev/null | grep -qx db; then
      "$DEPLOY_DIR/backup.sh"
    fi
    snapshot_previous
    compose --profile public build platform agent
    compose --profile public up -d --wait --wait-timeout "${DEPLOY_HEALTH_TIMEOUT:-180}" db platform agent caddy
    ;;
  status) require_env; compose ps ;;
  logs)
    require_env
    shift
    compose logs --tail="${LOG_TAIL:-200}" -f "$@"
    ;;
  rollback)
    require_env
    for service in platform agent; do
      docker image inspect "llm-matrix-${service}:previous" >/dev/null 2>&1 || fail "缺少 ${service} 上一版本镜像，无法回切。"
      docker image tag "llm-matrix-${service}:previous" "llm-matrix-${service}:current"
    done
    IMAGE_TAG=current compose up -d --no-build --wait --wait-timeout "${DEPLOY_HEALTH_TIMEOUT:-180}" platform agent
    printf '已用上一版本镜像重建服务容器。数据库未回滚。\n'
    ;;
  *)
    printf '用法：bash deploy/deploy.sh {check|up|up-public|status|logs [service...]|rollback}\n'
    exit 2
    ;;
esac
