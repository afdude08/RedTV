#!/bin/sh
# Fetches SmartTube's engine into upstream/ (not part of this repository), at the commits RedTV is built against,
# and applies RedTV's own changes to it (ci/MediaServiceCore.patch). Used by the CI builds; run from the repository root.
#
# After changing the engine in upstream/MediaServiceCore, refresh the pins and the patch:
#   git -C upstream/MediaServiceCore rev-parse HEAD     -> MEDIASERVICECORE below
#   git -C upstream/SmartTube rev-parse HEAD            -> SMARTTUBE below
#   git -C upstream/MediaServiceCore diff > ci/MediaServiceCore.patch
set -eu

MEDIASERVICECORE=42384aa92f8a4ba9051e36ac9fd2fbe520710721
SMARTTUBE=af4895196189ebe9e5f32c4a7ee27a51f2e29d58

fetch() { # <folder> <url> <commit>
    rm -rf "$1"
    git init -q "$1"
    git -C "$1" remote add origin "$2"
    git -C "$1" fetch -q --depth 1 origin "$3"
    git -C "$1" checkout -q FETCH_HEAD
}

fetch upstream/MediaServiceCore https://github.com/yuliskov/MediaServiceCore.git "$MEDIASERVICECORE"
git -C upstream/MediaServiceCore submodule update -q --init --depth 1 SharedModules
if [ -s ci/MediaServiceCore.patch ]; then
    git -C upstream/MediaServiceCore apply --whitespace=nowarn "$PWD/ci/MediaServiceCore.patch"
fi
# Only its ExoPlayer fork (exoplayer-amzn-2.10.6) is used
fetch upstream/SmartTube https://github.com/yuliskov/SmartTube.git "$SMARTTUBE"
echo "upstream: MediaServiceCore $MEDIASERVICECORE (+ patch), SmartTube $SMARTTUBE"
