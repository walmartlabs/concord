#!/usr/bin/env bash
#
# Temporary. Runs the stall probe (see pom.xml) in several variants ("arms") at the same time
# on one runner and reports how long the request after the pause took in each of them.
# One round per pause, the rounds run one after another.
#
# usage: run.sh <output dir>
#
# env:
#   PROBE_PAUSES       pauses in seconds, one round for each (default "240 1740":
#                      shorter than the connection TTL of Maven, and the pause seen in CI)
#   PROBE_SKIP_AZURE   "true" to do nothing on an Azure VM (the stall is not expected there)
#   PROBE_SETTINGS, PROBE_BOX_IMAGE, PROBE_ARM_TIMEOUT - for dry runs

set -u

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "${HERE}/../../.." && pwd)
OUT=${1:?usage: run.sh <output dir>}
mkdir -p "${OUT}"
OUT=$(cd "${OUT}" && pwd)

read -r -a PAUSES <<< "${PROBE_PAUSES:-240 1740}"
SETTINGS=${PROBE_SETTINGS:-${REPO}/.github/settings.xml}
BOX_IMAGE=${PROBE_BOX_IMAGE:-ubuntu:24.04}
ARM_TIMEOUT=${PROBE_ARM_TIMEOUT:-70m}
CENTRAL=https://repo.maven.apache.org/maven2/com/walmartlabs/concord/concord-targetplatform

ts() {
    python3 -u "${HERE}/ts.py"
}

# --- where are we?

{
    echo "date: $(date -u +%FT%TZ)"
    echo "kernel: $(uname -r)"
    for f in sys_vendor product_name bios_vendor chassis_asset_tag; do
        echo "dmi.${f}: $(cat "/sys/class/dmi/id/${f}" 2>/dev/null)"
    done
    echo "azure.location: $(curl -s -m 2 -H Metadata:true 'http://169.254.169.254/metadata/instance/compute/location?api-version=2021-02-01&format=text' 2>/dev/null | head -c 40 | tr -c 'a-zA-Z0-9-\n' '?')"
    token=$(curl -s -m 2 -X PUT -H 'X-aws-ec2-metadata-token-ttl-seconds: 60' http://169.254.169.254/latest/api/token 2>/dev/null | head -c 200)
    echo "aws.region: $(curl -s -m 2 -H "X-aws-ec2-metadata-token: ${token}" http://169.254.169.254/latest/meta-data/placement/region 2>/dev/null | head -c 40 | tr -c 'a-zA-Z0-9-\n' '?')"
    echo "tcp_retries2: $(sysctl -n net.ipv4.tcp_retries2 2>&1)"
    echo "tcp_keepalive_time: $(sysctl -n net.ipv4.tcp_keepalive_time 2>&1)"
    echo "central: $(getent ahostsv4 repo.maven.apache.org | awk '{print $1}' | sort -u | tr '\n' ' ')"
    echo "route: $(ip -4 route show default 2>&1 | head -1)"
} > "${OUT}/env.txt" 2>&1
cat "${OUT}/env.txt"

# the asset tag is the same on every Azure VM
if [ "${PROBE_SKIP_AZURE:-false}" = "true" ] \
    && [ "$(cat /sys/class/dmi/id/chassis_asset_tag 2>/dev/null)" = "7783-7084-3265-9085-8269-3286-77" ]; then
    echo "An Azure VM, nothing to do."
    echo "### Stall probe: skipped on an Azure VM" | tee "${OUT}/summary.md" >> "${GITHUB_STEP_SUMMARY:-/dev/null}"
    exit 0
fi

# --- the same Maven as the build uses

MVN_HOME=$(cd "${REPO}" && ./mvnw -v 2>/dev/null | sed -n 's/^Maven home: //p')
MVN="${MVN_HOME}/bin/mvn"
if [ ! -x "${MVN}" ]; then
    echo "Can't find Maven: '${MVN_HOME}'"
    exit 1
fi
"${MVN}" -v

# --- download the plugins and all files once, every arm starts with a copy of this repository

SEED="${OUT}/repo-seed"
cp -r "${HERE}" "${OUT}/proj-seed"
for first in first-plugin first-core; do
    "${MVN}" -s "${SETTINGS}" -B -f "${OUT}/proj-seed/pom.xml" "-Dmaven.repo.local=${SEED}" -Dprobe.idle=0 "-P${first}" initialize 2>&1 | ts >> "${OUT}/seed.log"
done
PROBE_FILES="${SEED}/com/walmartlabs/concord"
if [ ! -f "${PROBE_FILES}/plugins/confluence-task/2.5.0/confluence-task-2.5.0.jar" ] || [ ! -f "${PROBE_FILES}/concord-targetplatform/2.25.1/concord-targetplatform-2.25.1.pom" ]; then
    echo "Can't prepare the local repository:"
    tail -n 50 "${OUT}/seed.log"
    exit 1
fi
echo "seed: $(grep -c 'Downloaded from' "${OUT}/seed.log") files"

BOX=true
if ! docker pull -q "${BOX_IMAGE}"; then
    echo "Can't pull ${BOX_IMAGE}, skipping the arms that need it"
    BOX=false
fi

# --- the arms

ARM_PIDS=()

# start_arm <name> <pause> <first-plugin | first-core> <host | box> <docker run options> [mvn options...]
start_arm() {
    local name=$1 idle=$2 first=$3 where=$4 docker_opts=$5
    shift 5

    local repo="${OUT}/repo-${name}" proj="${OUT}/proj-${name}"
    cp -r "${SEED}" "${repo}"
    # the same as the build does to its Maven cache
    rm -rf "${repo}/com/walmartlabs/concord"
    cp -r "${HERE}" "${proj}"

    local args=(-s "${SETTINGS}" -B -f "${proj}/pom.xml" "-Dmaven.repo.local=${repo}" "-Dprobe.idle=${idle}" "-Dprobe.arm=${name}" "-P${first}" "$@" initialize)

    if [ "${where}" = "host" ]; then
        (
            MAVEN_OPTS=-Xmx256m timeout "${ARM_TIMEOUT}" "${MVN}" "${args[@]}"
            echo "PROBE exit code $?"
        ) 2>&1 | ts > "${OUT}/arm-${name}.log" &
    else
        (
            # shellcheck disable=SC2086
            timeout "${ARM_TIMEOUT}" docker run --rm --name "probe-${name}" ${docker_opts} \
                --user "$(id -u):$(id -g)" -e HOME=/tmp \
                -e "JAVA_HOME=${JAVA_HOME}" -e MAVEN_OPTS=-Xmx256m \
                -v "${JAVA_HOME}:${JAVA_HOME}:ro" \
                -v "${MVN_HOME}:${MVN_HOME}:ro" \
                -v "${SETTINGS}:${SETTINGS}:ro" \
                -v "${OUT}:${OUT}" \
                "${BOX_IMAGE}" "${MVN}" "${args[@]}"
            echo "PROBE exit code $?"
        ) 2>&1 | ts > "${OUT}/arm-${name}.log" &
    fi
    ARM_PIDS+=($!)
}

# no Maven and no connection that is older than the pause: two requests of two curl processes
start_curl_arm() {
    local name=$1 idle=$2
    (
        fetch() {
            echo "[INFO] Downloading from curl: ${CENTRAL}/$1/concord-targetplatform-$1.pom"
            if curl -sS -o /dev/null --max-time 1500 -w 'PROBE curl: %{http_code}, %{time_total} s, connect %{time_connect} s, tls %{time_appconnect} s, %{remote_ip}\n' \
                "${CENTRAL}/$1/concord-targetplatform-$1.pom"; then
                echo "[INFO] Downloaded from curl: ${CENTRAL}/$1/concord-targetplatform-$1.pom"
                return 0
            fi
            return 1
        }
        rc=0
        fetch 2.24.0 || rc=1
        echo "PROBE idle start, ${idle} s"
        sleep "${idle}"
        echo "PROBE idle end"
        fetch 2.25.1 || rc=1
        if [ "${rc}" = "0" ]; then echo "[INFO] BUILD SUCCESS"; else echo "[INFO] BUILD FAILURE"; fi
        echo "PROBE exit code ${rc}"
    ) 2>&1 | ts > "${OUT}/arm-${name}.log" &
    ARM_PIDS+=($!)
}

# --- thread dumps and socket states while the request after the pause is pending

DIAG_AT=(20 50 150 500)

java_pids() {
    local pid
    for pid in $(pgrep -f -- "-Dprobe.arm=$1 "); do
        if [ "$(cat "/proc/${pid}/comm" 2>/dev/null)" = "java" ]; then
            echo "${pid}"
        fi
    done
}

watch_arms() {
    declare -A taken
    local name log t0 now waited n pid
    while [ ! -f "${OUT}/.done" ]; do
        sleep 5
        now=$(date +%s)
        for log in "${OUT}"/arm-*.log; do
            [ -f "${log}" ] || continue
            name=$(basename "${log}" .log)
            name=${name#arm-}
            t0=$(awk '/Downloading from .*concord-targetplatform-2\.25\.1\.pom/ { print int($1); exit }' "${log}" 2>/dev/null)
            [ -n "${t0}" ] || continue
            if grep -q -E 'Downloaded from .*concord-targetplatform-2\.25\.1\.pom|BUILD SUCCESS|BUILD FAILURE|PROBE exit code' "${log}"; then
                continue
            fi
            waited=$((now - t0))
            n=${taken[${name}]:-0}
            if [ "${n}" -ge "${#DIAG_AT[@]}" ] || [ "${waited}" -lt "${DIAG_AT[${n}]}" ]; then
                continue
            fi
            taken[${name}]=$((n + 1))
            {
                echo "=== ${name}: ${waited} s after the request, $(date -u +%FT%TZ)"
                echo "--- ss"
                ss -tinoep '( dport = :443 )'
                for pid in $(java_pids "${name}"); do
                    case "${name}" in
                        *box-*)
                            # the dump goes to the arm's log
                            sudo kill -QUIT "${pid}"
                            echo "--- ss (in the network namespace of ${pid})"
                            sudo nsenter -t "${pid}" -n ss -tinoe '( dport = :443 )'
                            ;;
                        *)
                            echo "--- jstack ${pid}"
                            "${JAVA_HOME}/bin/jstack" "${pid}"
                            ;;
                    esac
                done
            } >> "${OUT}/diag-${name}.txt" 2>&1
        done
    done
}

watch_arms &
WATCHER=$!

for pause in "${PAUSES[@]}"; do
    round=$(printf 'pause-%04d' "${pause}")
    echo "$(date -u +%T) round ${round}"
    ARM_PIDS=()

    # as in CI: the first requests are made by a plugin
    start_arm "${round}-control" "${pause}" first-plugin host ""
    start_arm "${round}-control-first-core" "${pause}" first-core host ""
    start_arm "${round}-request-timeout-60s" "${pause}" first-plugin host "" -Daether.connector.requestTimeout=60000
    start_arm "${round}-no-connection-reuse" "${pause}" first-plugin host "" -Daether.connector.http.reuseConnections=false
    start_curl_arm "${round}-curl" "${pause}"
    if [ "${BOX}" = "true" ]; then
        start_arm "${round}-box-control" "${pause}" first-plugin box ""
        start_arm "${round}-box-tcp-retries2-8" "${pause}" first-plugin box "--sysctl net.ipv4.tcp_retries2=8"
    fi

    wait "${ARM_PIDS[@]}"
    python3 "${HERE}/summary.py" "${OUT}"
done

touch "${OUT}/.done"
wait "${WATCHER}"

docker ps -a -q --filter name=probe- | xargs -r docker rm -f > /dev/null 2>&1

python3 "${HERE}/summary.py" "${OUT}" > "${OUT}/summary.md"
cat "${OUT}/summary.md" >> "${GITHUB_STEP_SUMMARY:-/dev/null}"
