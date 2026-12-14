#!/usr/bin/env bash
set -e

cd "$(git rev-parse --show-toplevel)"
mkdir -p staff/target/s12

export S12_OUTPUT
S12_OUTPUT=$(mktemp -d "$PWD/staff/target/s12/run.XXXXXX")

export S12_UID="$(id -u)" S12_GID="$(id -g)"
export S12_DB_PASSWORD="$(openssl rand -hex 24)"
export S12_ACCOUNT_PASSWORD="$(openssl rand -hex 24)"
export S12_ZAP_API_KEY="$(openssl rand -hex 24)"

project="staff-s12-$(openssl rand -hex 6)"
compose=(docker compose -f staff/dast/compose.yaml -p "$project")
trap '"${compose[@]}" down --volumes --rmi local' EXIT

"${compose[@]}" build app seed
"${compose[@]}" up -d --wait app
"${compose[@]}" run --rm --no-deps seed
"${compose[@]}" up -d zap
"${compose[@]}" run --rm --no-deps driver

{
    printf 'Source commit %s\n' "$(git rev-parse HEAD)"
    printf 'App container image '
    docker inspect --format '{{.Image}}' "$("${compose[@]}" ps -q app)"
    printf 'ZAP container image '
    docker inspect --format '{{.Image}}' "$("${compose[@]}" ps -q zap)"
    git status --short -- staff/src/main staff/Dockerfile staff/pom.xml staff/.mvn staff/mvnw
} > "$S12_OUTPUT/run.txt"
printf 'Отчеты S12 находятся в %s\n' "$S12_OUTPUT"
