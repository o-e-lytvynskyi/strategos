#!/bin/sh
# Starts the dev server and two clients that join it by Quick Play (QA-09.1): runClientJoin (Dev1) and
# runClient2 (Dev2); the plain runClient opens the title screen and is not used here. The owner runs
# this; the assistant never does, because a client window takes keyboard focus.
#
# usage: scripts/playtest.sh [--world flat|survival]
#   --world flat      (default) the server in mod/run/server, a flat world
#   --world survival  the server in mod/run/server-survival, a normal world (not flat, not void) of seed 20261022,
#                     S8's seed: the world of M13's open-world demo (docs/milestones/M13-open-world.md section 1.3)
#   -h, --help        this text
set -eu
cd "$(dirname "$0")/.."

world=flat
while [ $# -gt 0 ]; do
    case "$1" in
        --world)
            [ $# -ge 2 ] || { echo "playtest: --world needs flat or survival" >&2; exit 2; }
            world=$2
            shift 2
            ;;
        --world=*)
            world=${1#--world=}
            shift
            ;;
        -h | --help)
            sed -n '2,/^set -eu/p' "$0" | sed '$d' | sed 's/^# \{0,1\}//'
            exit 0
            ;;
        *)
            echo "playtest: unknown option $1 (try --help)" >&2
            exit 2
            ;;
    esac
done
case "$world" in
    flat)
        server=mod/run/server
        launch=runServer
        props='level-type=minecraft\\:flat\nonline-mode=false\n'
        ;;
    survival)
        server=mod/run/server-survival
        launch=runServerSurvival
        props='level-seed=20261022\nlevel-type=minecraft\\:normal\ngamemode=survival\nonline-mode=false\n'
        ;;
    *)
        echo "playtest: no world $world (flat or survival)" >&2
        exit 2
        ;;
esac

./gradlew :mod:classes :mod:createLaunchScripts
mkdir -p "$server" mod/run/client mod/run/client2
[ -f "$server/server.properties" ] || printf "$props" > "$server/server.properties"
rm -f "$server/logs/latest.log"
(
    waited=0
    until grep -q 'Done (' "$server/logs/latest.log" 2>/dev/null; do
        waited=$((waited + 1))
        [ "$waited" -le 300 ] || exit 1
        sleep 1
    done
    mod/build/moddev/runClientJoin.sh > mod/run/client/console.log 2>&1 &
    mod/build/moddev/runClient2.sh > mod/run/client2/console.log 2>&1 &
) &
exec "mod/build/moddev/$launch.sh"  # foreground: this console takes `op Dev1` and `stop`
