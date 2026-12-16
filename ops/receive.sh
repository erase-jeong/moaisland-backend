#!/usr/bin/env bash
# Installed by the server administrator, never replaced through the Actions key.
set -euo pipefail
[[ ${SSH_ORIGINAL_COMMAND:-} =~ ^deploy\ ([a-f0-9]{40})\ ([a-f0-9]{64})$ ]] || exit 64
revision=${BASH_REMATCH[1]}
checksum=${BASH_REMATCH[2]}
cd "$HOME/moa"
exec 9>.deploy.lock
flock -w 90 9
umask 077
mkdir -p build/libs backups
jar=build/libs/moaisland.jar
incoming=$(mktemp build/libs/new.XXXXXX)
trap 'rm -f "$incoming"' EXIT
head -c 67108865 > "$incoming"
[[ $(stat -c %s "$incoming") -le 67108864 ]]
echo "$checksum  $incoming" | sha256sum -c -
chmod 644 "$incoming"
test -s web/index.html
compose() { sudo -n docker compose -f compose.yaml -f compose.prod.yaml "$@"; }
check() {
  for i in {1..45}; do
    if curl -fs --max-time 3 http://127.0.0.1:8181/api/health | grep -q '"UP"' &&
       curl -fs --max-time 3 http://127.0.0.1:8181/ | grep -q 'moa-api'; then return 0; fi
    sleep 2
  done
  return 1
}
dump=backups/pre-$(date -u +%Y%m%dT%H%M%SZ).dump
compose exec -T db pg_dump -Fc -U moa moa > "$dump"
test -s "$dump"
if [[ -f $jar ]]; then cp -p "$jar" "$jar.previous"; fi
mv "$incoming" "$jar"
if compose up -d --no-deps --force-recreate --pull never app && check; then
  echo "$revision" > .deployed
  echo "Healthy release $revision"
  find backups -name 'pre-*.dump' -type f -mtime +7 -delete
  exit 0
fi
echo 'Release failed, restoring previous application if present' >&2
if [[ -s $jar.previous ]]; then
  cp -p "$jar.previous" "$jar.restore"
  mv "$jar.restore" "$jar"
  compose up -d --no-deps --force-recreate --pull never app
  check
fi
exit 1
