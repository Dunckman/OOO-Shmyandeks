#!/usr/bin/env bash
set -e

cd "$(git rev-parse --show-toplevel)"
jars=(staff/target/staff-*.jar)
jar="${jars[0]}"
test -f "$jar"

mkdir -p staff/target/s11
docker run --rm \
    -v "$PWD/$jar:/scan/staff.jar:ro" \
    -v staff-trivy-cache:/root/.cache/trivy \
    aquasec/trivy:0.76.2 rootfs --timeout 15m --scanners vuln --pkg-types library --format json /scan \
    > staff/target/s11/sca.json
