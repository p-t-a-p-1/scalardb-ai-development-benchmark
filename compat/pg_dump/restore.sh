#!/usr/bin/env bash
# 素の PostgreSQL 17（使い捨てコンテナ、ポート公開なし）で作ったダンプを
# PG互換IF の使い捨て名前空間 compat_tmp に復元してみる。
OUT="$(cd "$(dirname "$0")" && pwd)/out"
NAME=compat-pgdump-src
echo "# restore attempt / $(date '+%F %T')"
docker run -d --rm --name $NAME -e POSTGRES_HOST_AUTH_METHOD=trust postgres:17 >/dev/null
for i in $(seq 1 30); do docker exec $NAME pg_isready -U postgres >/dev/null 2>&1 && break; sleep 1; done
sleep 2
docker exec -i $NAME psql -U postgres -q <<'SQL'
CREATE TABLE fiction_items (item_id text PRIMARY KEY, name text, qty integer);
INSERT INTO fiction_items VALUES ('F-1','架空アイテム1',10),('F-2','架空アイテム2',20);
SQL
docker exec $NAME pg_dump -U postgres -t fiction_items > "$OUT/vanilla-plain.sql"
docker exec $NAME pg_dump -U postgres -t fiction_items --inserts > "$OUT/vanilla-plain-inserts.sql"
docker exec $NAME pg_dump -U postgres -t fiction_items -Fc > "$OUT/vanilla.dump"
docker stop $NAME >/dev/null
C="host=localhost port=16432 dbname=compat_tmp user=bench sslmode=disable"
R() { docker run --rm -i --network host -v "$OUT":/dump postgres:17 "$@"; }
echo "=== psql -f vanilla-plain.sql (COPY 形式)"
R psql -d "$C" -f /dump/vanilla-plain.sql; echo "exit=$?"
R psql -d "$C" -c 'select * from fiction_items'
R psql -d "$C" -c 'drop table if exists fiction_items'
echo "=== psql -f vanilla-plain-inserts.sql (--inserts 形式)"
R psql -d "$C" -f /dump/vanilla-plain-inserts.sql; echo "exit=$?"
R psql -d "$C" -c 'select * from fiction_items'
R psql -d "$C" -c 'drop table if exists fiction_items'
echo "=== pg_restore -d (custom 形式)"
R pg_restore --no-owner -d "$C" /dump/vanilla.dump; echo "exit=$?"
R psql -d "$C" -c 'select * from fiction_items'
R psql -d "$C" -c 'drop table if exists fiction_items'
