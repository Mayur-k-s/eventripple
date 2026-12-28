#!/usr/bin/env sh
set -eu

cd backend
./mvnw -B org.pitest:pitest-maven:mutationCoverage
