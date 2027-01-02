#!/usr/bin/env bash
set -euo pipefail

# Creates sample_billing, sample_crm, sample_support, sample_mail, and sample_hr schemas and scoped DB users
# on the EXISTING EventRipple MySQL container WITHOUT resetting the volume.
#
# Required env vars (never printed):
#   BILLING_DB_PASSWORD
#   CRM_DB_PASSWORD
#   SUPPORT_DB_PASSWORD
#   MAIL_DB_PASSWORD
#   HR_DB_PASSWORD
#
# Optional:
#   MYSQL_CONTAINER (default: eventripple-mysql-1)

MYSQL_CONTAINER="${MYSQL_CONTAINER:-eventripple-mysql-1}"

for var in BILLING_DB_PASSWORD CRM_DB_PASSWORD SUPPORT_DB_PASSWORD MAIL_DB_PASSWORD HR_DB_PASSWORD; do
  if [[ -z "${!var:-}" ]]; then
    echo "ERROR: $var must be set in the environment." >&2
    exit 1
  fi
done

sql_escape() {
  printf '%s' "$1" | sed "s/'/''/g"
}

B_PW="$(sql_escape "$BILLING_DB_PASSWORD")"
C_PW="$(sql_escape "$CRM_DB_PASSWORD")"
S_PW="$(sql_escape "$SUPPORT_DB_PASSWORD")"
M_PW="$(sql_escape "$MAIL_DB_PASSWORD")"
H_PW="$(sql_escape "$HR_DB_PASSWORD")"

docker exec -i "$MYSQL_CONTAINER" sh -c 'exec mysql -uroot -p"$MYSQL_ROOT_PASSWORD"' 2>/dev/null <<SQL
CREATE DATABASE IF NOT EXISTS sample_billing CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS sample_crm     CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS sample_support CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS sample_mail    CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS sample_hr      CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;

CREATE USER IF NOT EXISTS 'billing_app'@'%' IDENTIFIED BY '${B_PW}';
CREATE USER IF NOT EXISTS 'crm_app'@'%'     IDENTIFIED BY '${C_PW}';
CREATE USER IF NOT EXISTS 'support_app'@'%' IDENTIFIED BY '${S_PW}';
CREATE USER IF NOT EXISTS 'mail_app'@'%'    IDENTIFIED BY '${M_PW}';
CREATE USER IF NOT EXISTS 'hr_app'@'%'      IDENTIFIED BY '${H_PW}';

ALTER USER 'billing_app'@'%' IDENTIFIED BY '${B_PW}';
ALTER USER 'crm_app'@'%'     IDENTIFIED BY '${C_PW}';
ALTER USER 'support_app'@'%' IDENTIFIED BY '${S_PW}';
ALTER USER 'mail_app'@'%'    IDENTIFIED BY '${M_PW}';
ALTER USER 'hr_app'@'%'      IDENTIFIED BY '${H_PW}';

GRANT ALL PRIVILEGES ON sample_billing.* TO 'billing_app'@'%';
GRANT ALL PRIVILEGES ON sample_crm.*     TO 'crm_app'@'%';
GRANT ALL PRIVILEGES ON sample_support.* TO 'support_app'@'%';
GRANT ALL PRIVILEGES ON sample_mail.*    TO 'mail_app'@'%';
GRANT ALL PRIVILEGES ON sample_hr.*      TO 'hr_app'@'%';
FLUSH PRIVILEGES;
SQL

echo "Sample schemas and scoped users ensured on $MYSQL_CONTAINER (existing volume untouched)."
