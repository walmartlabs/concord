#!/usr/bin/env bash
#
# Temporary. In CI, the request that stalls starts right after Docker removed the containers
# and the network of it/console. This script repeats that with plain Docker and curl:
# does a connection that is opened right after such a clean-up stall?
#
# usage: teardown-probe.sh <output dir>

set -u

OUT=${1:?usage: teardown-probe.sh <output dir>}
mkdir -p "${OUT}"
OUT=$(cd "${OUT}" && pwd)

URL=https://repo.maven.apache.org/maven2/com/walmartlabs/concord/concord-targetplatform/2.25.1/concord-targetplatform-2.25.1.pom
IMAGE=${PROBE_IMAGE:-alpine:3.20}
ROUNDS=${PROBE_ROUNDS:-5}
MAX_TIME=${PROBE_MAX_TIME:-1200}
LOG="${OUT}/requests.log"

# fetch <label>
fetch() {
    local start out rc
    start=$(date +%s.%N)
    out=$(curl -sS -o /dev/null --max-time "${MAX_TIME}" \
        -w '%{http_code} total=%{time_total} connect=%{time_connect} tls=%{time_appconnect} %{remote_ip} port=%{local_port}' "${URL}" 2>&1)
    rc=$?
    echo "${start} $1 rc=${rc} ${out}" >> "${LOG}"
}

# diag <label>
diag() {
    {
        echo "=== $1 $(date -u +%FT%TZ)"
        echo "--- ss"
        ss -tinoep '( dport = :443 )'
        echo "--- conntrack"
        sudo -n conntrack -L -p tcp --dport 443 2>&1 | head -n 40
        sudo -n conntrack -S 2>&1 | head -n 8
        echo "--- dmesg"
        sudo -n dmesg 2> /dev/null | tail -n 30
    } >> "${OUT}/diag.txt" 2>&1
}

# round <label>, returns 1 if a request was still pending after 30 s
round() {
    local label=$1 i delay pids=() stalled=0

    docker network create probe-net > /dev/null
    for i in 1 2 3 4; do
        docker run -d --name "probe-c${i}" --network probe-net -p 5432 "${IMAGE}" sleep 900 > /dev/null
    done
    fetch "${label}/before"

    # the same as docker-maven-plugin does in it/console: remove the containers, then the network
    for i in 4 3 2 1; do
        docker rm -f "probe-c${i}" > /dev/null
    done
    docker network rm probe-net > /dev/null

    for delay in 0 0.05 0.1 0.2 0.5 1 2 5; do
        (
            sleep "${delay}"
            fetch "${label}/after-${delay}s"
        ) &
        pids+=($!)
    done

    sleep 30
    if [ "$(jobs -rp | wc -l)" -gt 0 ]; then
        stalled=1
        diag "${label}"
        sleep 120
        diag "${label}"
    fi
    wait "${pids[@]}"
    return "${stalled}"
}

{
    echo "date: $(date -u +%FT%TZ)"
    echo "kernel: $(uname -r)"
    echo "vendor: $(cat /sys/class/dmi/id/sys_vendor 2> /dev/null)"
    echo "docker: $(docker version --format '{{.Server.Version}}' 2>&1)"
    docker info 2>&1 | grep -i -E 'firewall|storage driver|cgroup|iptables|bridge'
    sysctl net.ipv4.tcp_retries2 net.netfilter.nf_conntrack_tcp_loose net.netfilter.nf_conntrack_tcp_be_liberal \
        net.netfilter.nf_conntrack_max net.bridge.bridge-nf-call-iptables net.ipv4.ip_forward 2>&1
    echo "--- iptables"
    sudo -n iptables-save 2>&1 | head -n 150
    echo "--- nft"
    sudo -n nft list ruleset 2>&1 | head -n 250
} > "${OUT}/env.txt" 2>&1
head -n 12 "${OUT}/env.txt"

docker pull -q "${IMAGE}" || exit 1

reproduced=false
for n in $(seq 1 "${ROUNDS}"); do
    if ! round "default-${n}"; then
        reproduced=true
        break
    fi
done

# the same with the limit that the build workflow sets
sudo -n sysctl -w net.ipv4.tcp_retries2=8
for n in 1 2 3; do
    round "retries2-8-${n}" || true
done

{
    echo "### Teardown probe: $(cat /sys/class/dmi/id/sys_vendor 2> /dev/null), stalled with the default settings: ${reproduced}"
    echo
    echo '```'
    sort "${LOG}" | awk '{ $1 = ""; print }'
    echo '```'
} | tee "${OUT}/summary.md" >> "${GITHUB_STEP_SUMMARY:-/dev/null}"
cat "${OUT}/summary.md"
