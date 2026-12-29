#!/bin/sh
set -eu

: "${DB_USER:?DB_USER must be set for application role initialization}"
: "${DB_PASSWORD:?DB_PASSWORD must be set for application role initialization}"
[ "$DB_USER" != "$POSTGRES_USER" ] || { echo 'DB_USER must differ from DB_BOOTSTRAP_USER.' >&2; exit 1; }

# The official PostgreSQL entrypoint sources this script during first volume initialization.
# psql's identifier/literal quoting keeps credentials out of shell-built SQL strings.
psql --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" --set=ON_ERROR_STOP=1 \
  <<'SQL'
CREATE EXTENSION IF NOT EXISTS vector;
\getenv app_user DB_USER
\getenv app_password DB_PASSWORD
SELECT format('CREATE ROLE %I LOGIN PASSWORD %L', :'app_user', :'app_password') \gexec
SELECT format('CREATE SCHEMA matrix AUTHORIZATION %I', :'app_user') \gexec
SELECT format('ALTER DATABASE %I OWNER TO %I', current_database(), :'app_user') \gexec
SELECT format('ALTER ROLE %I IN DATABASE %I SET search_path = matrix, public',
    :'app_user', current_database()) \gexec
SQL
