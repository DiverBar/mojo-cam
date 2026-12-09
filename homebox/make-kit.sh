#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Packs the Mojo Cam home computer kit (homebox/, without its tests) for a release.
# Run:  bash homebox/make-kit.sh 0.9.14      -> build/mojocam-homebox-0.9.14.tar.gz  (+ prints its SHA-256)
# It packs what is committed (git archive of HEAD), so commit first. The archive unpacks to one folder, homebox/.
set -euo pipefail

VERSION=${1:-}
[[ $VERSION =~ ^[0-9]+(\.[0-9]+)+$ ]] || { echo "Give the version, like this:  bash homebox/make-kit.sh 0.9.14" >&2; exit 1; }

cd "$(dirname "$0")/.."
mkdir -p build
OUT=build/mojocam-homebox-$VERSION.tar.gz
git archive --format=tar.gz -o "$OUT" HEAD -- homebox ':(exclude)homebox/tests'
echo "Wrote $OUT"
sha256sum "$OUT"
