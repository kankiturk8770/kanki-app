#!/bin/bash
# Builds libxray.so: the official Xray-core at one reviewed commit, with only the parts the app uses (main.go says which).
# usage: build.sh GOOS/GOARCH=FILE...      e.g. build.sh android/arm64=app/src/main/jniLibs/arm64-v8a/libxray.so
# To upgrade: change VERSION and COMMIT (and GO if its go.mod asks), and let XrayCoreTest read every config with the new core.
set -euo pipefail

VERSION=v26.12.22
COMMIT=cb0b20ee851d7fd68a903756b0c6ae3cd6486349
GO=go1.27.5

[ $# -gt 0 ] || { echo "usage: $0 GOOS/GOARCH=FILE..." >&2; exit 2; }
here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
start=$PWD
src=$(mktemp -d)
trap 'rm -rf "$src"' EXIT

git -c advice.detachedHead=false clone -q --depth 1 --branch "$VERSION" https://github.com/XTLS/Xray-core "$src"
# a git tag can be moved: only the reviewed commit is built (its go.sum holds every dependency to a hash)
[ "$(git -C "$src" rev-parse HEAD)" = "$COMMIT" ] || { echo "::error::Xray-core $VERSION is another commit now" >&2; exit 1; }
cd "$src"

# the config readers of everything main.go leaves out, upstream's router, and Lua (only scripts use it)
conf=(api dns dns_proxy dokodemo fakedns freedom geodata http init lint loopback masque metrics observatory policy router
  router_strategy tun version wireguard)
conf=("${conf[@]/#/infra/conf/}")
git rm -q -r "${conf[@]/%/.go}" 'app/router/*.go' ':!app/router/session' common/lua common/geodata/lua.go common/log/lua.go \
  transport/internet/finalmask/noise/lua.go transport/internet/finalmask/noise/script.go
git apply "$here/upstream.patch"
mkdir -p main/kanki
cp "$here/main.go" "$here/protect.go" "$here/main_test.go" main/kanki/
cp "$here/router.go" app/router/

export GOTOOLCHAIN=$GO CGO_ENABLED=0 GOARM=7
# without this tag gRPC brings a tracing page, and with it a template engine that keeps every method of the core in the file
tags=(-tags grpcnotrace)
go vet "${tags[@]}" ./main/kanki ./app/router
go test "${tags[@]}" ./main/kanki
for target in "$@"; do
  platform=${target%%=*} out=${target#*=}
  [[ $out = /* ]] || out=$start/$out
  ld="-s -w -buildid="
  # as upstream's own Android build: one dependency reaches into Go's net package there
  [[ $platform != android/* ]] || ld+=" -checklinkname=0"
  mkdir -p "$(dirname "$out")"
  GOOS=${platform%/*} GOARCH=${platform#*/} go build "${tags[@]}" -trimpath -buildvcs=false -ldflags="$ld" -o "$out" ./main/kanki
  chmod +x "$out"
  echo "$platform <- Xray-core $VERSION ($GO) $(stat -c %s "$out") bytes, sha256=$(sha256sum "$out" | cut -d' ' -f1)"
done
