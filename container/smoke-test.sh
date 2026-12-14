#!/usr/bin/env bash
# Smoke test of the client's image and Compose file (server F31 §8): builds the image from the two jars, starts
# clients with Docker or with rootless Podman and checks the web UI behind its key, an engine and how the
# container runs. With a checkout of bestnode-server it also plays: two clients sign in to a server started from
# that checkout's Compose file, and their engines play a tournament of two games at 10+0.1.
#
#   ./gradlew bootJar launcherJar
#   container/smoke-test.sh docker      # or: podman
#
# BESTNODE_JARS    a folder with bestnode-client.jar and bestnode-launcher.jar instead of build/libs
# BESTNODE_SERVER  a checkout of bestnode-server with its jars built (./gradlew :bestnode-server:bootJar
#                  :bestnode-server:launcherJar); without it nothing is played
# BESTNODE_ENGINE  a UCI engine's file to mount instead of downloading Stockfish from the catalogue
# BESTNODE_COMPOSE another compose command than `docker compose`, `podman-compose` or `podman compose`
set -euo pipefail

engine="${1:?docker or podman}"
root="$(cd "$(dirname "$0")/.." && pwd)"
server_port="${BESTNODE_PORT:-18080}"

case "$engine" in
  docker) compose=(docker compose) ;;
  podman) if command -v podman-compose > /dev/null; then compose=(podman-compose); else compose=(podman compose); fi ;;
  *) echo "docker or podman, not $engine"; exit 2 ;;
esac
if [ -n "${BESTNODE_COMPOSE:-}" ]; then read -r -a compose <<< "$BESTNODE_COMPOSE"; fi

work="$(mktemp -d)"
client_compose() { # <number> <compose arguments>
  local number="$1"; shift
  (cd "$work/client" && BESTNODE_VERSION=smoke BESTNODE_UI_PORT="$((8356 + number))" \
    "${compose[@]}" -p "bestnode-smoke-$number" -f compose.yaml -f smoke.yaml "$@")
}
cleanup() {
  status=$?
  if [ "$status" -ne 0 ]; then
    for number in 1 2; do client_compose "$number" logs 2>&1 | tail -n 100 || true; done
    [ ! -d "$work/server" ] || (cd "$work/server" && "${compose[@]}" logs 2>&1 | tail -n 100) || true
  fi
  for number in 1 2; do client_compose "$number" down -v > /dev/null 2>&1 || true; done
  [ ! -d "$work/server" ] || (cd "$work/server" && "${compose[@]}" down -v > /dev/null 2>&1) || true
  rm -rf "$work"
  exit "$status"
}
trap cleanup EXIT

# --- the image -------------------------------------------------------------------------------------------------

mkdir "$work/context" "$work/client" "$work/client/engines"
if [ -n "${BESTNODE_JARS:-}" ]; then
  cp "$BESTNODE_JARS/bestnode-client.jar" "$BESTNODE_JARS/bestnode-launcher.jar" "$work/context/"
else
  cp "$(ls "$root"/build/libs/bestnode-client-[0-9]*.jar | grep -v -- '-plain' | head -n 1)" "$work/context/bestnode-client.jar"
  cp "$root/build/libs/bestnode-launcher.jar" "$work/context/"
fi
echo "== image with $engine"
"$engine" build -q -f "$root/container/Containerfile" -t ghcr.io/big-whoop/bestnode-client:smoke "$work/context"

cp "$root/container/compose.yaml" "$work/client/"
# the jar under test, not a release it would update itself to
printf 'services:\n  client:\n    environment:\n      BESTNODE_UPDATE_CHECK: "false"\n' > "$work/client/smoke.yaml"
if [ -n "${BESTNODE_ENGINE:-}" ]; then
  install -m 755 "$BESTNODE_ENGINE" "$work/client/engines/engine"
  printf '    volumes:\n      - ./engines:/engines:ro,z\n' >> "$work/client/smoke.yaml"
fi

# --- helpers ---------------------------------------------------------------------------------------------------

container() { "$engine" ps --format '{{.Names}}' | grep -E "$1" | head -n 1; }

# client <number> <method> <path> [json]: a call of the client's API as its web UI makes it; prints the answer
client() {
  local number="$1" method="$2" path="$3" body="${4:-}" port code
  port="$((8356 + number))"
  code="$(curl -sS --noproxy '*' -o "$work/answer" -w '%{http_code}' -b "$work/client-$number" -X "$method" \
    -H "Origin: http://localhost:$port" -H 'Content-Type: application/json' ${body:+-d "$body"} \
    "http://localhost:$port$path")"
  case "$code" in 2*) cat "$work/answer" ;; *) echo "client $number: $method $path answered $code: $(cat "$work/answer")" >&2; return 1 ;; esac
}

# site <method> <path> [json]: a call of the server's API as the signed-in admin; prints the answer
site() {
  local method="$1" path="$2" body="${3:-}" token code
  token="$(awk '$6 == "XSRF-TOKEN" { print $7 }' "$work/site")"
  code="$(curl -sS --noproxy '*' -o "$work/answer" -w '%{http_code}' -b "$work/site" -c "$work/site" -X "$method" \
    -H "X-XSRF-TOKEN: $token" -H 'Content-Type: application/json' ${body:+-d "$body"} \
    "http://127.0.0.1:$server_port$path")"
  case "$code" in 2*) cat "$work/answer" ;; *) echo "server: $method $path answered $code: $(cat "$work/answer")" >&2; return 1 ;; esac
}

json() { python3 -c "import json, sys; value = json.load(sys.stdin); print($1)"; }

# until <seconds> <what> <command...>: repeats the command until it succeeds
until_ok() {
  local seconds="$1" what="$2" waited=0; shift 2
  until "$@" > /dev/null 2>&1; do
    waited="$((waited + 2))"
    [ "$waited" -lt "$seconds" ] || { echo "$what"; return 1; }
    sleep 2
  done
}

# --- a client: the UI behind its key, an engine, the container ---------------------------------------------------

# start_client <number>: starts it, lets this script in with the logged key and adds the engine; sets engine_key
start_client() {
  local number="$1" port name key
  port="$((8356 + number))"
  client_compose "$number" up -d > /dev/null 2>&1
  # any answer: without the key it is 401
  until_ok 120 "client $number did not come up" curl -sS --noproxy '*' -o /dev/null "http://localhost:$port/api/ping"
  name="$(container "bestnode-smoke-$number[-_]client")"
  key="$("$engine" logs "$name" 2>&1 | sed -n 's/.*The web UI is at http:\/\/localhost:[0-9]*\/?key=//p' | tail -n 1)"
  [ -n "$key" ] || { echo "client $number logged no start key"; return 1; }
  code="$(curl -sS --noproxy '*' -o /dev/null -w '%{http_code}' "http://localhost:$port/api/settings")"
  [ "$code" = 401 ] || { echo "client $number answers $code without the key, not 401"; return 1; }
  curl -sS --noproxy '*' -o /dev/null -c "$work/client-$number" "http://localhost:$port/?key=$key"
  [ "$(client "$number" GET /api/settings | json "value['machine']['container']")" = True ] \
    || { echo "client $number does not know that it runs in a container"; return 1; }

  if [ -n "${BESTNODE_ENGINE:-}" ]; then
    engine_key="$(client "$number" POST /api/engines '{"displayName":"Smoke","command":"/engines/engine"}' | json "value['key']")"
  else
    client "$number" POST /api/catalogue/install '{"ids":["stockfish"]}' > /dev/null
    until_ok 300 "client $number did not install Stockfish from the catalogue" \
      eval "client $number GET /api/settings | json \"value['engines'][0]['catalogue']['id']\" | grep -qx stockfish"
    engine_key="$(client "$number" GET /api/settings | json "value['engines'][0]['key']")"
  fi
  # the client starts the engine once to measure it (F22): proof that an engine runs in this container
  until_ok 120 "client $number did not measure its engine" \
    eval "client $number GET /api/settings | json \"value['engines'][0]['footprint']['state']\" | grep -qx measured"
}

check_container() {
  local name="$1"
  [ "$("$engine" exec "$name" id -u)" = 10001 ] || { echo "$name does not run as 10001"; return 1; }
  [ "$("$engine" inspect "$name" --format '{{.HostConfig.ReadonlyRootfs}}')" = true ] || { echo "the root of $name is writable"; return 1; }
  "$engine" exec "$name" grep -q '^CapEff:[[:space:]]*0000000000000000$' /proc/1/status || { echo "$name has capabilities"; return 1; }
  if "$engine" exec "$name" touch /opt/bestnode/x 2> /dev/null; then echo "the image's folder of $name is writable"; return 1; fi
  "$engine" exec "$name" test -w /home/bestnode/.bestnode || { echo "$name cannot write its volume"; return 1; }
}

echo "== a client: the web UI behind its key, an engine"
start_client 1
first_engine="$engine_key"
first="$(container 'bestnode-smoke-1[-_]client')"
echo "== the container: user 10001, read-only root, no capabilities"
check_container "$first"

echo "== settings and engines survive down and up"
client_compose 1 down > /dev/null 2>&1
client_compose 1 up -d > /dev/null 2>&1
until_ok 120 "client 1 did not come back" curl -sS --noproxy '*' -o /dev/null "http://localhost:8357/api/ping"
first="$(container 'bestnode-smoke-1[-_]client')"
key="$("$engine" logs "$first" 2>&1 | sed -n 's/.*The web UI is at http:\/\/localhost:[0-9]*\/?key=//p' | tail -n 1)"
curl -sS --noproxy '*' -o /dev/null -c "$work/client-1" "http://localhost:8357/?key=$key"
[ "$(client 1 GET /api/settings | json "value['engines'][0]['key']")" = "$first_engine" ] || { echo "the engine is gone"; exit 1; }

if [ -z "${BESTNODE_SERVER:-}" ]; then
  echo "== ok: $engine (no BESTNODE_SERVER, so nothing was played)"
  exit 0
fi

# --- a server, a second client, a tournament ---------------------------------------------------------------------

echo "== a server from $BESTNODE_SERVER"
libs="$BESTNODE_SERVER/server/build/libs"
jar="$(ls "$libs"/bestnode-server-[0-9]*.jar | grep -v -- '-plain' | head -n 1)"
version="$(basename "$jar" .jar)"; version="${version#bestnode-server-}"
"$engine" build -q -f "$BESTNODE_SERVER/container/Containerfile" --build-arg "VERSION=$version" \
  -t ghcr.io/big-whoop/bestnode-server:smoke "$libs"
# the clients reach the server over this machine's address, as clients on other machines would
address="$(hostname -I | awk '{ print $1 }')"
mkdir "$work/server"
cp "$BESTNODE_SERVER/container/compose.yaml" "$work/server/"
{
  sed -e 's/^BESTNODE_VERSION=.*/BESTNODE_VERSION=smoke/' "$BESTNODE_SERVER/container/.env.example"
  echo "BESTNODE_PORT=$server_port"
  echo "BESTNODE_BIND=0.0.0.0"
  echo "BESTNODE_SITE_URL=http://$address:$server_port"
} > "$work/server/.env"
mkdir -m 700 "$work/server/secrets"
openssl rand -hex 32 > "$work/server/secrets/database-password"
(cd "$work/server" && "${compose[@]}" up -d > /dev/null 2>&1)
until_ok 180 "the server did not come up" \
  eval "curl -fsS --noproxy '*' http://127.0.0.1:$server_port/actuator/health/liveness | grep -q '\"UP\"'"

echo "== the initial admin signs in and sets the account up (F13)"
# the server logs it once the database is migrated, which may be after liveness answers
password=""
for attempt in $(seq 1 60); do
  password="$("$engine" logs "$(container 'bestnode[-_]server')" 2>&1 | sed -n 's/^ *password: *//p' | tail -n 1)"
  [ -z "$password" ] || break
  [ "$attempt" -lt 60 ] || { echo "no initial password in the log"; exit 1; }
  sleep 2
done
curl -fsS --noproxy '*' -o /dev/null -c "$work/site" "http://127.0.0.1:$server_port/api/site"
site POST /api/session "{\"login\":\"admin\",\"password\":\"$password\"}"
site PUT /api/account/setup "{\"username\":\"admin\",\"email\":\"admin@smoke.invalid\",\"password\":\"Smoke-$(openssl rand -hex 16)\"}" > /dev/null

echo "== a second client; both sign in by device authorization and connect"
start_client 2
second_engine="$engine_key"
for number in 1 2; do
  name="$(container "bestnode-smoke-$number[-_]client")"
  client "$number" POST /api/servers "{\"id\":\"smoke\",\"url\":\"ws://$address:$server_port/ws/client\",\"name\":\"smoke-$number\"}" > /dev/null
  client "$number" POST /api/servers/smoke/authorize
  until_ok 60 "client $number asked for no approval" eval "logs=\"\$('$engine' logs '$name' 2>&1)\"; grep -q 'with the code' <<< \"\$logs\""
  code="$("$engine" logs "$name" 2>&1 | sed -n 's/.*with the code \([A-Z0-9-]*\):.*/\1/p' | tail -n 1)"
  site POST "/api/client-authorizations/$code/approve" "{\"name\":\"smoke-$number\"}"
  until_ok 60 "client $number did not connect" \
    eval "site GET /api/clients | json \"[c for c in value if c['name'] == 'admin/smoke-$number' and c['connected']][0]\""
done

echo "== a tournament of two games at 10+0.1"
tournament="$(site POST /api/tournaments "{\"name\":\"smoke\",\"format\":\"round-robin\",\"initialMs\":10000,\
\"incrementMs\":100,\"gamesPerEncounter\":2,\"followWaitSeconds\":10,\"slots\":[\
{\"engine\":{\"client\":\"admin/smoke-1\",\"engine\":\"$first_engine\"}},\
{\"engine\":{\"client\":\"admin/smoke-2\",\"engine\":\"$second_engine\"}}]}" | json "value['id']")"
site POST "/api/tournaments/$tournament/start" > /dev/null
until_ok 600 "the tournament did not finish" \
  eval "site GET /api/tournaments/$tournament | json \"value['status']\" | grep -qx finished"
site GET "/api/tournaments/$tournament" > "$work/tournament"
python3 - "$work/tournament" << 'PYTHON'
import json, sys
games = json.load(open(sys.argv[1]))["games"]
results = [game.get("outcome") for game in games]
print("   results:", ", ".join(str(result) for result in results))
if len(games) != 2 or any(result not in ("1-0", "0-1", "1/2-1/2") for result in results):
    sys.exit("not two games with a result")
PYTHON
check_container "$(container 'bestnode-smoke-2[-_]client')"

echo "== ok: $engine"
