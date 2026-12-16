#!/usr/bin/env bash
# Flyway (flyway/flyway:11) を使い捨て名前空間 compat_fly（事前に CREATE SCHEMA compat_fly） に対して実行する
DIR="$(cd "$(dirname "$0")" && pwd)"
F() { docker run --rm --network host -v "$DIR/sql":/flyway/sql flyway/flyway:11 -url="jdbc:postgresql://localhost:16432/compat_fly?sslmode=disable" -user=bench -password= -locations=filesystem:/flyway/sql "$@"; }
echo "# Flyway / $(date '+%F %T')"
echo "=== flyway info"; F info; echo "exit=$?"
echo "=== flyway migrate"; F migrate; echo "exit=$?"
echo "=== flyway info (after)"; F info; echo "exit=$?"
echo "=== flyway migrate -createSchemas=false"; F -createSchemas=false migrate; echo "exit=$?"
echo "=== flyway info (after)"; F info; echo "exit=$?"
echo "=== flyway migrate -createSchemas=false -postgresql.transactional.lock=false"; F -createSchemas=false -postgresql.transactional.lock=false migrate; echo "exit=$?"
