#!/usr/bin/env bash
set -euo pipefail
BACKUP_DIR="${1:-./backups}"
mkdir -p "$BACKUP_DIR"
STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
if [ -n "${DATABASE_URL:-}" ]; then
  pg_dump "$DATABASE_URL" > "$BACKUP_DIR/orbit_${STAMP}.sql"
  echo "PostgreSQL backup written to $BACKUP_DIR/orbit_${STAMP}.sql"
elif [ -f "backend/orbit-server/data/orbit.sqlite" ]; then
  cp "backend/orbit-server/data/orbit.sqlite" "$BACKUP_DIR/orbit_${STAMP}.sqlite"
  echo "SQLite backup written to $BACKUP_DIR/orbit_${STAMP}.sqlite"
else
  echo "No active database found to back up."
fi
