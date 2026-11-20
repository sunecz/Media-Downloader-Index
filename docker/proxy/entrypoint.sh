#!/bin/bash
# Starts Squid only once wg0 exists; exits non-zero if Squid dies or wg0
# disappears, so the container restarts (see README, Kill switch & DNS).
set -uo pipefail

log() { echo "entrypoint: $*" >&2; }

wg_present() { [ -e /sys/class/net/wg0 ]; }

wait_for_wg0() {
    local waited=0
    until wg_present; do
        if [ "$waited" -ge 60 ]; then
            log "wg0 did not appear within 60s, refusing to start"
            exit 1
        fi
        sleep 1
        waited=$((waited + 1))
    done
}

wait_for_wg0

/usr/local/bin/entrypoint.sh "$@" &
squid_pid=$!

shutdown() {
    log "shutting down"
    kill -TERM "$squid_pid" 2>/dev/null
    wait "$squid_pid" 2>/dev/null
}
trap 'shutdown; exit 0' TERM INT

while true; do
    if ! kill -0 "$squid_pid" 2>/dev/null; then
        log "squid exited, shutting down"
        exit 1
    fi
    if ! wg_present; then
        log "wg0 disappeared, shutting down"
        shutdown
        exit 1
    fi
    sleep 5
done
