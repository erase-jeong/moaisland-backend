#!/bin/bash
# Run from the compose project root after the API schema is initialized.
set -eu
: "${WEB_ORIGIN:?Set the allowed browser origin}"
if [ ! -s .env.socket ]; then
  (umask 077; echo "SIGNAL_PASSWORD=$(openssl rand -hex 32)" > .env.socket)
fi
export WEB_ORIGIN
compose() { docker compose --env-file .env --env-file .env.socket -f compose.yaml -f compose.socket.yaml "$@"; }
compose build socket
# Temporary psql input only. No application data or account columns granted.
{ printf '%s %s\n' '\set password' "$(cut -d= -f2 .env.socket)"
  cat <<'SQL'
SELECT 'CREATE ROLE moa_signal LOGIN' WHERE NOT EXISTS
  (SELECT 1 FROM pg_roles WHERE rolname='moa_signal') \gexec
ALTER ROLE moa_signal PASSWORD :'password';
CREATE OR REPLACE VIEW moa_signal_devices AS
 SELECT device_hash AS key FROM family_accounts WHERE state->>'locked'='false'
 UNION ALL SELECT child_hash FROM family_accounts WHERE child_hash IS NOT NULL AND state->>'locked'='false';
GRANT SELECT ON moa_signal_devices TO moa_signal;
CREATE OR REPLACE FUNCTION moa_wake() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE targets uuid[]; kind text; k text;
BEGIN
  IF TG_TABLE_NAME='family_accounts' THEN
    targets := ARRAY[NEW.family_id]; kind := 'family';
  ELSIF TG_TABLE_NAME='friend_messages' OR TG_TABLE_NAME='friend_alerts' THEN
    SELECT ARRAY[owner_id,guest_id] INTO targets FROM friendships WHERE id=NEW.room;
    kind := 'friends';
  ELSE
    IF TG_OP='DELETE' THEN targets := ARRAY[OLD.owner_id,OLD.guest_id];
    ELSE targets := ARRAY[NEW.owner_id,NEW.guest_id]; END IF;
    kind := 'friends';
  END IF;
  FOR k IN SELECT unnest(ARRAY[device_hash,child_hash]) FROM family_accounts WHERE family_id=ANY(targets)
  LOOP
    IF k IS NOT NULL THEN PERFORM pg_notify('moa_talk',kind||':'||k); END IF;
  END LOOP;
  RETURN NULL;
END $$;
CREATE OR REPLACE TRIGGER wake_family AFTER UPDATE OF revision,child_hash ON family_accounts FOR EACH ROW EXECUTE FUNCTION moa_wake();
CREATE OR REPLACE TRIGGER wake_pair AFTER INSERT OR UPDATE OR DELETE ON friendships FOR EACH ROW EXECUTE FUNCTION moa_wake();
CREATE OR REPLACE TRIGGER wake_message AFTER INSERT ON friend_messages FOR EACH ROW EXECUTE FUNCTION moa_wake();
CREATE OR REPLACE TRIGGER wake_review AFTER UPDATE ON friend_alerts FOR EACH ROW EXECUTE FUNCTION moa_wake();
SQL
} | compose exec -T db psql -v ON_ERROR_STOP=1 -U moa moa
compose up -d --no-deps socket
