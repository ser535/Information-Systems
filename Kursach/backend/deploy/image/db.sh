#!/bin/sh
set -eu
keys=/run/lexflow
# Only create secrets on a new installation. Never silently replace a lost key.
if [ ! -s "$PGDATA/PG_VERSION" ]; then
  umask 077
  for name in db-password settings-key; do
    if [ ! -s "$keys/$name" ]; then
      head -c 32 /dev/urandom | base64 > "$keys/$name.new"
      chmod 444 "$keys/$name.new"
      mv "$keys/$name.new" "$keys/$name"
    fi
  done
  umask 022
  export POSTGRES_PASSWORD="$(head -c 32 /dev/urandom | base64)"
fi
test -s "$keys/db-password" && test -s "$keys/settings-key" || {
  echo "Missing LexFlow secrets. Restore both volumes from the same backup." >&2
  exit 1
}
exec docker-entrypoint.sh "$@"
