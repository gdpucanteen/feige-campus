#!/usr/bin/env bash
# Reconstruct the integration fixture from checksum-pinned official releases.
# This does not supply or change the staging/production object-storage image.
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
minio_release='RELEASE.2025-09-07T16-13-09Z'
mc_release='RELEASE.2025-08-13T08-35-41Z'
minio_sha256='7c5bd8512c6e966455b1d198209358b2d191c77a83ab377c4073281065fb855f'
mc_sha256='01f866e9c5f9b87c2b09116fa5d7c06695b106242d829a8bb32990c00312e891'
image="minio/minio:${minio_release}"
build_dir="$(mktemp -d)"
container_id=''
cleanup() {
  if [[ -n "$container_id" ]]; then
    docker rm --force "$container_id" >/dev/null
  fi
  rm -rf "$build_dir"
}
trap cleanup EXIT

if [[ "$(docker info --format '{{.Architecture}}')" != 'x86_64' ]]; then
  echo 'The MinIO integration fixture requires a linux/amd64 Docker daemon.' >&2
  exit 1
fi

download_release() {
  local project="$1" release="$2" expected="$3"
  curl --fail --location --retry 3 --connect-timeout 15 --max-time 180 \
    --proto '=https' --tlsv1.2 \
    "https://github.com/minio/${project}/releases/download/${release}/${project}.linux-amd64.${release}" \
    --output "${build_dir}/${project}"
  printf '%s  %s\n' "$expected" "${build_dir}/${project}" | sha256sum --check --strict
}
download_release minio "$minio_release" "$minio_sha256"
download_release mc "$mc_release" "$mc_sha256"

# GenericContainer uses the local image cache. Preserve both names referenced by
# the existing integration tests, including the one formerly using latest.
docker build --platform linux/amd64 \
  --file "${repo_root}/scripts/v2/ci/minio-integration.Dockerfile" \
  --tag "$image" --tag minio/minio:latest "$build_dir"

# Exercise the fixture before Maven: HTTP readiness, S3 writes/reads, and the mc
# admin commands required by the object-access credential-rotation tests.
container_id="$(docker run --detach --rm --publish 127.0.0.1::9000 "$image" server /data)"
binding="$(docker port "$container_id" 9000/tcp)"
endpoint="http://127.0.0.1:${binding##*:}"
healthy=false
for ((attempt = 0; attempt < 30; attempt++)); do
  if curl --fail --silent --max-time 2 "${endpoint}/minio/health/live" >/dev/null; then
    healthy=true
    break
  fi
  sleep 1
done
if [[ "$healthy" != true ]]; then
  docker logs "$container_id"
  echo 'MinIO integration fixture failed its readiness check.' >&2
  exit 1
fi
docker exec "$container_id" mc alias set ci http://127.0.0.1:9000 minioadmin minioadmin
docker exec "$container_id" mc mb ci/ci-smoke
printf 'feige-minio-ci-smoke' | docker exec --interactive "$container_id" mc pipe ci/ci-smoke/probe
[[ "$(docker exec "$container_id" mc cat ci/ci-smoke/probe)" == 'feige-minio-ci-smoke' ]]
docker exec "$container_id" mc admin user add ci smoke-user smoke-password
docker exec "$container_id" mc admin policy attach ci readwrite --user smoke-user
docker exec "$container_id" mc admin user disable ci smoke-user
echo 'MinIO integration fixture: health, S3 round trip and mc admin smoke passed.'
