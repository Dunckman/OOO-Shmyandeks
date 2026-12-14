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
        aquasec/trivy:0.76.2 "$@" # сохраняем аргументы вызова
}

  trivy_scan image --timeout 15m --scanners vuln --format json --input /scan/image.tar > "$out/image.json"
  trivy_scan image --format cyclonedx --input /scan/image.tar > "$out/sbom.cdx.json"

{
    git rev-parse HEAD # хеш комита
    docker image inspect --format 'Image ID {{.Id}} ({{.Os}}/{{.Architecture}})' "$image" # инфа по образу
    docker run --rm --entrypoint java "$image" -version 2>&1 # версия java
    trivy_scan --version # сведенья по Trivy
} > "$out/run.txt"
