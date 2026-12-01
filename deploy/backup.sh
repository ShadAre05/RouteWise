#!/usr/bin/env bash
# Backup of the database (pg_dump, custom format). Keeps the last 14 days. Run by cron, see deploy/routewise.cron.
# Restore: docker compose exec -T db pg_restore -U postgres -d routewise --clean --if-exists < backups/routewise-YYYY-MM-DD.dump
set -euo pipefail
cd "$(dirname "$0")/.."
database="$(grep -E '^PGDATABASE=' .env | cut -d= -f2)"
mkdir -p backups
docker compose exec -T db sh -c "pg_dump -U \"\$POSTGRES_USER\" -Fc '${database}'" > "backups/routewise-$(date +%F).dump"
find backups -name 'routewise-*.dump' -mtime +14 -delete
echo "backup of ${database} done: backups/routewise-$(date +%F).dump"
