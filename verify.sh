#!/bin/sh
# Run the complete Gradle suite against a new, disposable pgvector instance.
set -eu
cd "$(dirname "$0")"
export MODEL_DIR="${MODEL_DIR:-$PWD/models}"
mkdir -p "$MODEL_DIR"
docker run --rm --user "$(id -u):$(id -g)" --entrypoint sh \
  -v "$MODEL_DIR:/models" -v "$PWD/prepare-models.sh:/prepare.sh:ro" \
  -e MODEL_DIR=/models curlimages/curl:8.17.0 /prepare.sh
db=$(docker run --rm -d -e POSTGRES_PASSWORD=itest -p 127.0.0.1::5432 pgvector/pgvector:pg17)
trap 'docker stop "$db" >/dev/null' EXIT
port=$(docker port "$db" 5432/tcp | cut -d: -f2)
for i in $(seq 1 60); do
  if docker exec "$db" pg_isready -h 127.0.0.1 -U postgres >/dev/null; then break; fi
  sleep 1
done
export TEST_DB_URL="jdbc:postgresql://localhost:$port/postgres"
./gradlew clean test installDist
