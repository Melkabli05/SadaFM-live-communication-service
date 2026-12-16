#!/bin/sh
set -eu
PG_BIN=/usr/lib/postgresql/16/bin
export PGDATA=/tmp/sadafm-native-pg
export MICRONAUT_SERVER_HOST=0.0.0.0
export MICRONAUT_SERVER_PORT="${PORT:-10000}"
# Keep internal ports separate from the public HTTP port, and bind only on loopback.
export DATASOURCES_DEFAULT_URL=jdbc:postgresql://127.0.0.1:15432/sadafm
export FLYWAY_DATASOURCES_DEFAULT_URL="$DATASOURCES_DEFAULT_URL"
export REDIS_URI=redis://127.0.0.1:16379
mkdir -p "$PGDATA" /tmp/sadafm-native-redis
if [ ! -s "$PGDATA/PG_VERSION" ]; then
  "$PG_BIN/initdb" -D "$PGDATA" -U sadafm --encoding=UTF8 --locale=C.UTF-8 --auth-local=trust --auth-host=trust
fi
"$PG_BIN/pg_ctl" -D "$PGDATA" -o "-h 127.0.0.1 -p 15432 -k /tmp -c shared_buffers=16MB -c max_connections=30" -w start
if ! "$PG_BIN/psql" -h 127.0.0.1 -p 15432 -U sadafm -d postgres -Atc "SELECT 1 FROM pg_database WHERE datname='sadafm'" | grep -qx 1; then
  "$PG_BIN/createdb" -h 127.0.0.1 -p 15432 -U sadafm sadafm
fi
redis-server --bind 127.0.0.1 --port 16379 --protected-mode yes --save "" --appendonly no --dir /tmp/sadafm-native-redis --daemonize yes
redis-cli -h 127.0.0.1 -p 16379 ping | grep -qx PONG
echo "Starting isolated native application on HTTP port $MICRONAUT_SERVER_PORT"
started=$(date +%s)
/home/app/application -Xmx192m &
app_pid=$!
trap 'kill "$app_pid" 2>/dev/null || true' TERM INT EXIT
attempt=0
while [ "$attempt" -lt 90 ]; do
  if ! kill -0 "$app_pid" 2>/dev/null; then
    echo "Native application exited before readiness" >&2
    wait "$app_pid" || true
    exit 1
  fi
  if curl --fail --silent --max-time 3 "http://127.0.0.1:$MICRONAUT_SERVER_PORT/health" > /tmp/native-health.json &&
     grep -Eq '"status"[[:space:]]*:[[:space:]]*"UP"' /tmp/native-health.json; then
    echo "NATIVE_HTTP_READY elapsed_seconds=$(($(date +%s)-started))"
    cat /tmp/native-health.json
    echo
    wait "$app_pid"
    exit $?
  fi
  attempt=$((attempt+1))
  sleep 2
done
echo "Native HTTP readiness failed on port $MICRONAUT_SERVER_PORT" >&2
cat /tmp/native-health.json >&2 || true
exit 1
