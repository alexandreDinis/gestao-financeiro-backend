#!/usr/bin/env bash
set -euo pipefail

# Deploy pull-based seguro na Oracle (sem portas públicas e sem runner pesado).
# Fluxo:
#   1. Puxa imagens novas do GHCR (privadas, token somente leitura já logado em ~/.docker/config.json).
#   2. Compara digest/ID com as imagens em execução; se não houve mudança, sai sem reiniciar.
#   3. Faz backup do banco antes (backup-db.sh).
#   4. Guarda as imagens anteriores para rollback automático.
#   5. Sobe docker compose up -d.
#   6. Testa saúde: /login (200) e /api/agente/catalogo sem token (403).
#   7. Se falhar, faz rollback automático para as imagens anteriores e sai com erro.

APP_DIR="${APP_DIR:-$HOME/financeiro}"
COMPOSE_FILE="$APP_DIR/docker-compose.oracle.yml"
ENV_FILE="$APP_DIR/.env"
BACK_IMG="ghcr.io/alexandredinis/gestao-financeiro-backend:latest"
FRONT_IMG="ghcr.io/alexandredinis/gestao-financeiro-frontend:latest"
ROLLBACK_BACK="gestao-financeiro-backend:rollback"
ROLLBACK_FRONT="gestao-financeiro-frontend:rollback"
API_WAIT_SECONDS="${API_WAIT_SECONDS:-300}" # API leva ~3,5 min na E2.1.Micro

cd "$APP_DIR"

if [ ! -f "$ENV_FILE" ]; then
  echo "ERRO: $ENV_FILE não encontrado." >&2
  exit 1
fi

set -a
# shellcheck source=/dev/null
source "$ENV_FILE"
set +a

CUR_BACK_ID="$(docker image inspect -f '{{.Id}}' "$BACK_IMG" 2>/dev/null || echo "")"
CUR_FRONT_ID="$(docker image inspect -f '{{.Id}}' "$FRONT_IMG" 2>/dev/null || echo "")"

echo "[$(date -Is)] Verificando novas imagens no GHCR..."
docker pull -q "$BACK_IMG"
docker pull -q "$FRONT_IMG"

NEW_BACK_ID="$(docker image inspect -f '{{.Id}}' "$BACK_IMG")"
NEW_FRONT_ID="$(docker image inspect -f '{{.Id}}' "$FRONT_IMG")"

if [ "$CUR_BACK_ID" = "$NEW_BACK_ID" ] && [ "$CUR_FRONT_ID" = "$NEW_FRONT_ID" ]; then
  echo "[$(date -Is)] Nenhuma atualização disponível. Nada a reiniciar."
  exit 0
fi

echo "[$(date -Is)] Nova versão detectada! Executando backup pré-deploy..."
"$APP_DIR/backup-db.sh"

# Guarda tags anteriores para rollback
[ -n "$CUR_BACK_ID" ] && docker tag "$CUR_BACK_ID" "$ROLLBACK_BACK" || true
[ -n "$CUR_FRONT_ID" ] && docker tag "$CUR_FRONT_ID" "$ROLLBACK_FRONT" || true

echo "[$(date -Is)] Subindo novos containers..."
docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" up -d

check_health() {
  local elapsed=0
  local web_code="000"
  local api_code="000"

  echo "[$(date -Is)] Aguardando saúde da tela (/login -> 200) e API (/api/agente/catalogo -> 403)..."
  while [ "$elapsed" -lt "$API_WAIT_SECONDS" ]; do
    web_code="$(curl -s -o /dev/null -w '%{http_code}' http://127.0.0.1:3000/login || echo "000")"
    api_code="$(curl -s -o /dev/null -w '%{http_code}' http://127.0.0.1:8080/api/agente/catalogo || echo "000")"
    if [ "$web_code" = "200" ] && [ "$api_code" = "403" ]; then
      echo "[$(date -Is)] Saúde OK! web=/login ($web_code), api=/api/agente/catalogo ($api_code)"
      return 0
    fi
    sleep 10
    elapsed=$((elapsed + 10))
  done

  echo "[$(date -Is)] FALHA de saúde após ${API_WAIT_SECONDS}s! web=$web_code api=$api_code" >&2
  return 1
}

if check_health; then
  echo "[$(date -Is)] Deploy concluído com sucesso! Limpando imagens órfãs antigas..."
  docker image prune -f >/dev/null 2>&1 || true
  exit 0
fi

echo "[$(date -Is)] Executando rollback automático para a versão anterior..." >&2
if docker image inspect "$ROLLBACK_BACK" >/dev/null 2>&1; then
  docker tag "$ROLLBACK_BACK" "$BACK_IMG"
fi
if docker image inspect "$ROLLBACK_FRONT" >/dev/null 2>&1; then
  docker tag "$ROLLBACK_FRONT" "$FRONT_IMG"
fi
docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" up -d
echo "[$(date -Is)] Rollback aplicado. Verifique: docker logs --tail 50 financeiro_api" >&2
exit 1
