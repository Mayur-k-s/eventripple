#!/usr/bin/env sh
set -eu

cd sample-apps
./mvnw -B clean verify
