#!/bin/sh
# Makes the "dead" trust anchor of the network security config (docs/diet-plan.md §7a): a self-signed P-256
# CA whose private key is written to /dev/null, so nothing can ever chain to it. Run once; commit only the
# public certificate (app/src/main/res/raw/kt_dead_ca.pem) and its hash (tools/net/kt_dead_ca.sha256).
set -eu
out="${1:-app/src/main/res/raw/kt_dead_ca.pem}"
openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes -keyout /dev/null \
  -subj "/CN=Kinetry dead trust anchor" -days 36500 -out "$out"
sha256sum "$out" | cut -d' ' -f1 > tools/net/kt_dead_ca.sha256
