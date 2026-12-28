#!/usr/bin/env sh
set -eu

cd backend
./mvnw -B clean verify
