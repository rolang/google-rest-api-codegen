#!/usr/bin/env bash

# script to support with quick execution and code inspection on generator changes
# runs the Blood generator for the given config
# will ouput code under test-local/src/main/scala

spec=aiplatform
version=v1
json_codec=jsoniter
http_source=sttp4
array_type=ziochunk
out_dir=test-local/src/main/scala/test-$spec-$version/$http_source/$spec/$json_codec
rm -rf $out_dir && mkdir -p $out_dir

echo "running generator for $spec to $out_dir"
(cd modules/generator && blood build -o codegen) || exit 1
modules/generator/codegen \
    -specs=modules/test-resources/src/main/resources/${spec}_${version}.json \
    -out-dir=$out_dir \
    -out-pkg=gcp.${spec}.${version}.${http_source}.${json_codec}.$array_type \
    -http-source=$http_source \
    -json-codec=$json_codec \
    -jsoniter-json-type=_root_.example.jsoniter.Json \
    -array-type=$array_type
