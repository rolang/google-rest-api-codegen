#!/usr/bin/env sh
set -eu

cd "$(dirname "$0")/.."
exec "${1:-./gcp-codegen}" \
  -specs=examples/pubsub_v1.json \
  -out-dir=examples/out \
  -out-pkg=gcp.pubsub.v1 \
  -http-source=sttp4 \
  -json-codec=ziojson
