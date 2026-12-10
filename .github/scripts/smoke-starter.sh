#!/usr/bin/env bash
set -euo pipefail

starter=$1
jar=$2
port=${HTTP_PORT:-18080}
case "$starter" in
  server-rendered) path=/ ;;
  api) path=/api/status ;;
  *) echo "Unknown starter: $starter" >&2; exit 2 ;;
esac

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
esac
