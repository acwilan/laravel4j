#!/usr/bin/env bash
set -euo pipefail

# Smoke-test bin/laravel4j against a local fixture that mimics the GitHub
# release layout, so the wrapper can be verified without a published release.

launcher_jar=${1:?usage: smoke-cli-wrapper.sh <path-to-cli-jar>}
repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
wrapper="$repo_root/bin/laravel4j"
version=0.1.0
work="$(mktemp -d)"
server_pid=

cleanup() {
    if [[ -n "$server_pid" ]]; then
        kill "$server_pid" 2>/dev/null || true
        wait "$server_pid" 2>/dev/null || true
    fi
    rm -rf "$work"
}
trap cleanup EXIT

release="$work/releases/download/v$version"
mkdir -p "$release"
cp "$launcher_jar" "$release/laravel4j-cli-$version.jar"
if command -v sha256sum >/dev/null 2>&1; then
    (cd "$release" && sha256sum "laravel4j-cli-$version.jar" > "laravel4j-cli-$version.jar.sha256")
else
    (cd "$release" && shasum -a 256 "laravel4j-cli-$version.jar" > "laravel4j-cli-$version.jar.sha256")
fi

port=18099
python3 -m http.server "$port" --directory "$work" >"$work/http.log" 2>&1 &
server_pid=$!
for _ in $(seq 1 30); do
    if curl -fsS "http://127.0.0.1:$port/" >/dev/null 2>&1; then
        break
    fi
    sleep 0.1
done
curl -fsS "http://127.0.0.1:$port/releases/download/v$version/laravel4j-cli-$version.jar.sha256" >/dev/null

export LARAVEL4J_BASE_URL="http://127.0.0.1:$port"
export LARAVEL4J_VERSION="$version"
export LARAVEL4J_HOME="$work/cache"

# First invocation downloads the launcher and forwards --help.
out="$("$wrapper" --help)"
grep -Fq 'Usage:' <<< "$out"

# A subsequent invocation reuses the cached launcher.
out="$("$wrapper" --help)"
grep -Fq 'Usage:' <<< "$out"

# A generation command forwards to the launcher and produces a project.
(
    cd "$work"
    "$wrapper" new demo-api --starter api
)
grep -Fq '<artifactId>demo-api</artifactId>' "$work/demo-api/pom.xml"