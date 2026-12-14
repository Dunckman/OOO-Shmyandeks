#!/usr/bin/env bash
set -e

cd "$(git rev-parse --show-toplevel)"
image=$1
out=staff/target/s11

scan_dir=$(mktemp -d)
trap 'rm -rf -- "$scan_dir"' EXIT

mkdir -p "$out"

docker image save --output "$scan_dir/image.tar" "$image"

trivy_scan() {
    docker run --rm \
        -v "$scan_dir:/scan:ro" \
        -v staff-trivy-cache:/root/.cache/trivy \
        aquasec/trivy@sha256:8f6bb947dbc528902e11f2f5be52f7b519f6a39d5d148f41166f2040499768fb "$@" # сохраняем аргументы вызова
}

trivy_scan image --timeout 15m --scanners vuln --list-all-pkgs --format json --input /scan/image.tar > "$out/image.json"
cp -- "$out/image.json" "$scan_dir/image.json"
trivy_scan convert --format cyclonedx /scan/image.json > "$out/sbom.cdx.json"

{
    git rev-parse HEAD # хеш комита
    docker image inspect --format 'Image ID {{.Id}} ({{.Os}}/{{.Architecture}})' "$image" # инфа по образу
    docker run --rm --entrypoint java "$image" -version 2>&1 # версия java
    trivy_scan --version # сведенья по Trivy
} > "$out/run.txt"
