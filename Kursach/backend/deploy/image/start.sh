#!/bin/sh
set -eu
DB_PASSWORD=$(cat /run/lexflow/db-password)
SETTINGS_KEY=$(cat /run/lexflow/settings-key)
test -n "$DB_PASSWORD" && test -n "$SETTINGS_KEY" || exit 1
export LICENSE_IDENTITY_DIR=/var/lib/lexflow/state
export DB_PASSWORD SETTINGS_KEY
if [ "${1:-}" = setup ]; then
  IFS= read -r LEXFLOW_SETUP_KEY
  IFS= read -r LEXFLOW_ADMIN_LOGIN
  IFS= read -r LEXFLOW_ADMIN_PASSWORD
  export LEXFLOW_SETUP=true LEXFLOW_SETUP_KEY LEXFLOW_ADMIN_LOGIN LEXFLOW_ADMIN_PASSWORD
fi
case "${LICENSE_MODE:-local}" in
  local)
    digest=$(cat /app/license.sha256)
    test "${#digest}" = 64 || exit 1
    set -- "--lawfirm.local-license-digest=$digest" ;;
  remote)
    : "${LICENSE_URL:?Missing licensing service URL}" "${LICENSE_PUBLIC_KEY:?Missing licensing public key}"
    set -- "--lawfirm.local-license-digest=" ;;
  *) echo "Invalid LICENSE_MODE" >&2; exit 1 ;;
esac
exec java -XX:MaxRAMPercentage=70 -jar /app/app.jar --lawfirm.license-required=true "$@"
