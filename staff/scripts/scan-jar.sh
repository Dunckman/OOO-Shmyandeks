#!/usr/bin/env bash
set -e

cd "$(git rev-parse --show-toplevel)"
out=staff/target/s11
scan_dir=
container_id=

cleanup() {
    local status=$?
    trap - EXIT
    if [[ -n "$container_id" ]]; then
        docker rm "$container_id" >/dev/null || status=1
    fi
    if [[ -n "$scan_dir" ]]; then
        rm -rf -- "$scan_dir" || status=1
    fi
    exit "$status"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

if [[ $# -eq 0 ]]; then
    jars=(staff/target/staff-*.jar)
    jar="$PWD/${jars[0]}"
elif [[ $# -eq 2 && "$1" == "--image" && -n "$2" ]]; then
    image_id=$(docker image inspect --format '{{.Id}}' "$2")
    scan_dir=$(mktemp -d)
    container_id=$(docker create --network none "$image_id")
    docker cp "${container_id}:/app/staff.jar" "$scan_dir/staff.jar"
    jar="$scan_dir/staff.jar"
else
    printf 'Usage: %s [--image IMAGE]\n' "$0" >&2
    exit 2
fi

test -f "$jar"
mkdir -p "$out"
(
    cd -- "$(dirname -- "$jar")"
    sha256sum -- "$(basename -- "$jar")"
) > "$out/jar.sha256"

docker run --rm \
    -v "$jar:/scan/staff.jar:ro" \
    -v staff-trivy-cache:/root/.cache/trivy \
    aquasec/trivy@sha256:8f6bb947dbc528902e11f2f5be52f7b519f6a39d5d148f41166f2040499768fb rootfs --timeout 15m --scanners vuln --pkg-types library --format json /scan \
    > "$out/sca.json"
