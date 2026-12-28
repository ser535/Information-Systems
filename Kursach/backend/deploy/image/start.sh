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
: "${LICENSE_URL:?Missing licensing service URL}"
issuer=$(cat /app/issuer.pub)
test -n "$issuer" || exit 1
exec java -XX:MaxRAMPercentage=70 -jar /app/app.jar \
  --lawfirm.license-required=true "--lawfirm.license-public-key=$issuer"
