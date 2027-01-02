#!/usr/bin/env bash
set -euo pipefail

# Backup diário do PostgreSQL na Oracle com verificação de integridade e rotação de 14 dias.
APP_DIR="${APP_DIR:-$HOME/financeiro}"
BACKUP_DIR="${BACKUP_DIR:-$APP_DIR/backups}"
RETENTION_DAYS="${RETENTION_DAYS:-14}"
CONTAINER_DB="${CONTAINER_DB:-financeiro_db}"
DB_NAME="${DB_NAME:-financeiro}"
DB_USER="${DB_USER:-postgres}"

mkdir -p "$BACKUP_DIR"
chmod 700 "$BACKUP_DIR"

TIMESTAMP="$(date +%Y-%m-%d_%H%M%S)"
OUT_FILE="$BACKUP_DIR/financeiro_${TIMESTAMP}.sql.gz"

echo "[$(date -Is)] Iniciando backup em $OUT_FILE..."
docker exec "$CONTAINER_DB" pg_dump -U "$DB_USER" -d "$DB_NAME" --no-owner --no-privileges | gzip -9 > "$OUT_FILE"

# Verifica se o .gz é íntegro e não está vazio
gzip -t "$OUT_FILE"
SIZE="$(stat -c%s "$OUT_FILE")"
if [ "$SIZE" -lt 1024 ]; then
  echo "ERRO: backup suspeito (muito pequeno: ${SIZE} bytes)." >&2
  exit 1
fi
chmod 600 "$OUT_FILE"

# Rotação: apaga backups mais antigos que RETENTION_DAYS
find "$BACKUP_DIR" -name "financeiro_*.sql.gz" -type f -mtime +"$RETENTION_DAYS" -delete

echo "[$(date -Is)] Backup concluído e validado (${SIZE} bytes). Retenção: ${RETENTION_DAYS} dias."
