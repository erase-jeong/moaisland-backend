#!/usr/bin/env bash
set -euo pipefail
: "${DB_PASSWORD:?Set the disposable test database password}"
[[ "$DB_URL" == "jdbc:postgresql://127.0.0.1:5432/moa_ci" ]] || exit 2
./gradlew --no-daemon -PapiOnly check bootJar
if curl -sS --max-time 2 http://127.0.0.1:8181/api/health >/dev/null 2>&1; then
  echo 'Test port 8181 is already occupied' >&2
  exit 1
fi
java -jar build/libs/moaisland.jar > build/test-server.log 2>&1 &
pid=$!
trap 'kill "$pid" 2>/dev/null || true' EXIT
for i in {1..60}; do
  if ! kill -0 "$pid" 2>/dev/null; then tail -60 build/test-server.log; exit 1; fi
  if curl -fs --max-time 2 http://127.0.0.1:8181/api/health | grep -q '"UP"'; then
    python3 test_family.py
    python3 test_friends.py
    exit 0
  fi
  sleep 1
done
tail -60 build/test-server.log
exit 1
