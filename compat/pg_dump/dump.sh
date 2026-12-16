#!/usr/bin/env bash
# pg_dump (postgres:17) で PG互換IF をダンプする。出力は compat/pg_dump/out/
OUT="$(cd "$(dirname "$0")" && pwd)/out"
D() { docker run --rm -i --network host -v "$OUT":/dump postgres:17 "$@"; }
C="host=localhost port=16432 dbname=order_db user=bench sslmode=disable"
echo "# pg_dump / $(date '+%F %T')"; D pg_dump --version
for spec in "schema-only:--schema-only -f /dump/schema.sql" "data-only:--data-only -f /dump/data.sql" "data-only-inserts:--data-only --inserts -f /dump/data-inserts.sql" "custom:-Fc -f /dump/all.dump" "inventory_db-schema:--schema-only -n inventory_db -f /dump/inv-schema.sql"; do
  name="${spec%%:*}"; args="${spec#*:}"
  echo "=== $name: pg_dump $args"
  # shellcheck disable=SC2086
  D pg_dump -d "$C" $args; echo "exit=$?"
done
ls -la "$OUT"
