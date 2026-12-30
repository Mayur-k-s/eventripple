#!/bin/sh
set -eu

# Runs only when a brand-new empty MySQL volume is initialized.
# Creates isolated schemas and scoped users for the three sample producer apps.
if [ -z "${BILLING_DB_PASSWORD:-}" ] || [ -z "${CRM_DB_PASSWORD:-}" ] || [ -z "${SUPPORT_DB_PASSWORD:-}" ]; then
  echo "Skipping sample-app schema init: BILLING_DB_PASSWORD, CRM_DB_PASSWORD, or SUPPORT_DB_PASSWORD not set."
  exit 0
fi

mysql --protocol=socket -uroot -p"${MYSQL_ROOT_PASSWORD}" <<EOF
CREATE DATABASE IF NOT EXISTS sample_billing CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS sample_crm CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS sample_support CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;

CREATE USER IF NOT EXISTS 'billing_app'@'%' IDENTIFIED BY '${BILLING_DB_PASSWORD}';
CREATE USER IF NOT EXISTS 'crm_app'@'%' IDENTIFIED BY '${CRM_DB_PASSWORD}';
CREATE USER IF NOT EXISTS 'support_app'@'%' IDENTIFIED BY '${SUPPORT_DB_PASSWORD}';

GRANT ALL PRIVILEGES ON sample_billing.* TO 'billing_app'@'%';
GRANT ALL PRIVILEGES ON sample_crm.* TO 'crm_app'@'%';
GRANT ALL PRIVILEGES ON sample_support.* TO 'support_app'@'%';

FLUSH PRIVILEGES;
EOF
