#!/usr/bin/env bash
set -euo pipefail

starter=$1
jar=$2
port=${HTTP_PORT:-18080}
case "$starter" in
  server-rendered) path=/ ;;
  api) path=/api/status ;;
  ai) path=/api/demo ;;
  *) echo "Unknown starter: $starter" >&2; exit 2 ;;
esac

version=$(sed -n 's/.*<laravel4j.version>\(.*\)<\/laravel4j.version>.*/\1/p' pom.xml)
[[ -n "$version" ]]
grep -Fq '[Laravel4j development guide](docs/ai-development.md)' AGENTS.md
grep -Fq "Laravel4j framework version: \`$version\`" AGENTS.md
grep -Fq "Laravel4j framework version: \`$version\`" docs/ai-development.md
if [[ "$starter" != ai ]] && grep -Fq '<artifactId>laravel4j-ai</artifactId>' pom.xml; then
  echo "Unexpected AI dependency in $starter starter" >&2
  exit 1
fi

work=$(mktemp -d)
HTTP_HOST=127.0.0.1 HTTP_PORT="$port" java -jar "$jar" >"$work/server.log" 2>&1 &
app_pid=$!
cleanup() {
  kill "$app_pid" 2>/dev/null || true
  wait "$app_pid" 2>/dev/null || true
  rm -rf "$work"
}
trap cleanup EXIT

url="http://127.0.0.1:$port$path"
for ((attempt = 0; attempt < 30; attempt++)); do
  if curl --silent --fail --max-time 2 --dump-header "$work/headers" --output "$work/body" "$url"; then
    break
  fi
  if ! kill -0 "$app_pid" 2>/dev/null; then
    break
  fi
  sleep 1
done

if [[ ! -f "$work/body" ]] || ! kill -0 "$app_pid" 2>/dev/null; then
  cat "$work/server.log" >&2
  exit 1
fi

case "$starter" in
  server-rendered)
    grep -iq '^content-type: text/html' "$work/headers"
    grep -Fq '<h1>Welcome to Laravel4j</h1>' "$work/body"
    ;;
  api)
    grep -iq '^content-type: application/json' "$work/headers"
    jq -e '. == {"status":"ok"}' "$work/body" >/dev/null
    ;;
  ai)
    grep -iq '^content-type: application/json' "$work/headers"
    expected='{"prompt":"What should I do next?","reply":"Pick one task and define its next action."}'
    jq -e --argjson expected "$expected" '. == $expected' "$work/body" >/dev/null
    curl --silent --fail --max-time 2 "$url" |
      jq -e --argjson expected "$expected" '. == $expected' >/dev/null
    ;;
esac
