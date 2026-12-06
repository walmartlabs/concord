#!/usr/bin/env bash
#
# Temporary. Watches the output of Maven (with the timestamps of ts.py) for the download that
# stalls in CI. Saves thread dumps and socket states while it is pending and its duration
# when it is complete.
#
# usage: stall-watch.sh <maven log> <output dir> [stop]
#   stop - stop Maven when the download is complete, the rest of the build is not of interest

set -u

LOG=${1:?}
OUT=${2:?}
STOP=${3:-}
FILE='concord-targetplatform-2\.25\.1\.pom'
DIAG_AT=(20 60 180 480)

mkdir -p "${OUT}"
taken=0

maven_pids() {
    pgrep -f 'org.codehaus.plexus.classworlds.launcher.Launcher'
}

while true; do
    sleep 2
    [ -f "${LOG}" ] || continue

    t0=$(awk "/Downloading from .*${FILE}/ { print \$1; exit }" "${LOG}")
    if [ -z "${t0}" ]; then
        if grep -q -E 'BUILD SUCCESS|BUILD FAILURE' "${LOG}"; then
            echo "The file was not requested." | tee "${OUT}/stall.txt"
            exit 0
        fi
        continue
    fi

    t1=$(awk "/Downloaded from .*${FILE}/ { print \$1; exit }" "${LOG}")
    if [ -n "${t1}" ]; then
        awk -v a="${t0}" -v b="${t1}" 'BEGIN { printf "The request took %.1f s.\n", b - a }' | tee "${OUT}/stall.txt"
        if [ "${STOP}" = "stop" ]; then
            sleep 5
            maven_pids | xargs -r kill
        fi
        exit 0
    fi

    if grep -q -E 'BUILD SUCCESS|BUILD FAILURE' "${LOG}"; then
        echo "The request failed." | tee "${OUT}/stall.txt"
        exit 0
    fi

    waited=$(($(date +%s) - ${t0%.*}))
    if [ "${taken}" -lt "${#DIAG_AT[@]}" ] && [ "${waited}" -ge "${DIAG_AT[${taken}]}" ]; then
        taken=$((taken + 1))
        {
            echo "=== ${waited} s after the request, $(date -u +%FT%TZ)"
            echo "--- ss"
            ss -tinoep '( dport = :443 )'
            echo "--- conntrack"
            sudo -n conntrack -L -p tcp --dport 443 2>&1 | head -n 40
            sudo -n conntrack -S 2>&1 | head -n 8
            echo "--- docker"
            docker network ls
            docker ps -a --format '{{.Names}} {{.Status}}'
            echo "--- dmesg"
            sudo -n dmesg 2> /dev/null | tail -n 30
            for pid in $(maven_pids); do
                echo "--- jstack ${pid}"
                "${JAVA_HOME}/bin/jstack" "${pid}"
            done
            if [ "${taken}" = "1" ]; then
                echo "--- sysctl"
                sysctl net.ipv4.tcp_retries2 net.netfilter.nf_conntrack_tcp_loose net.netfilter.nf_conntrack_tcp_be_liberal 2>&1
                echo "--- iptables"
                sudo -n iptables-save 2>&1 | head -n 200
                echo "--- nft"
                sudo -n nft list ruleset 2>&1 | head -n 300
            fi
        } >> "${OUT}/diag.txt" 2>&1
    fi
done
