#!/usr/bin/env bash
set -euo pipefail
: "${SSH_HOST:?}" "${SSH_PRIVATE_KEY:?}" "${SSH_KNOWN_HOSTS:?}" "${GITHUB_SHA:?}"
umask 077
work=$(mktemp -d)
trap 'rm -f "$work/key" "$work/hosts"; rmdir "$work"' EXIT
printf '%s\n' "$SSH_PRIVATE_KEY" > "$work/key"
printf '%s\n' "$SSH_KNOWN_HOSTS" > "$work/hosts"
unset SSH_PRIVATE_KEY
jar=build/libs/moaisland.jar
sum=$(sha256sum "$jar" | cut -d ' ' -f1)
ssh -T -i "$work/key" -o IdentitiesOnly=yes -o BatchMode=yes -o ConnectTimeout=15 \
  -o UserKnownHostsFile="$work/hosts" -o StrictHostKeyChecking=yes \
  "ubuntu@$SSH_HOST" "deploy $GITHUB_SHA $sum" < "$jar"
