#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
: "${PGDATABASE:?Set PGDATABASE to a new empty database}"
if [[ "$(psql -XAt -v ON_ERROR_STOP=1 -c "select to_regclass('public.users') is null")" != t ]]; then
  echo 'Use V2 migration for existing databases' >&2
  exit 1
fi
case "${1:-}" in
  "") ;;
  --fixtures) [[ "$PGDATABASE" == lex_test_* ]] || { echo 'Use a lex_test_* database for fixtures' >&2; exit 1; } ;;
  *) echo 'Usage: init-db.sh [--fixtures]' >&2; exit 1 ;;
esac
while read -r sql; do
  if [[ "${1:-}" == --fixtures && "$sql" == db/initial_data.sql ]]; then sql=db/seed_data.sql; fi
  psql -X -v ON_ERROR_STOP=1 -f "$sql"
done < <(sed -n 's,.*\./\(db/[^:]*\):.*,\1,p' compose.yaml)
