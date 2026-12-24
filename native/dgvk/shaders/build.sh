#!/bin/sh
# Builds ../spv from bc_decode.comp (needs glslangValidator); the results are kept in the repository.
# The shaders are MaliBridge's, see README.md.
set -e
cd "$(dirname "$0")"
v() { n=$1; shift; glslangValidator -V --target-env vulkan1.1 "$@" -o ../spv/$n.spv bc_decode.comp >/dev/null; spirv-opt --strip-debug ../spv/$n.spv -o ../spv/$n.spv; spirv-val --target-env vulkan1.1 ../spv/$n.spv; }
for f in 1 2 3 4 5 6H 7; do v bc$(echo $f | tr -d H)_plain -DFMT_BC$f; done
v bc1 -DFMT_BC1 -DENC_ASTC
v bc2 -DFMT_BC2 -DENC_ASTC
v bc1_tight -DFMT_BC1 -DENC_ETC2 -DBC_PALETTE -DBC_FAST
v bc3 -DFMT_BC3 -DENC_ASTC
v bc4 -DFMT_BC4 -DENC_EAC
v bc5 -DFMT_BC5 -DENC_EAC
v bc6 -DFMT_BC6H -DENC_ASTC_HDR
v bc7 -DFMT_BC7 -DENC_ASTC -DBC_FAST
ls -l ../spv
