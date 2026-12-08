#!/bin/sh
# Case-root shim for the Eclipse RCP analysis UI on Linux (feature 004, task
# T054; case-launcher-packaging contract). Mirror of IPED-SearchApp.exe
# (Windows): launches the RCP UI bundled under the case on the SYSTEM Java 21
# (Linux distribution model — no bundled jre is used), passing the case folder
# as the application argument, then the user's arguments.
HERE="$(cd "$(dirname "$0")" && pwd)"
# Like the legacy AppMain, -multicases <folder or case list> names the cases to
# open instead of the case of this folder: then only the user's arguments are
# passed (task T198).
for arg in "$@"; do
    case "$arg" in
        -multicases) exec "$HERE/iped/ui/iped-ui" "$@" ;;
    esac
done
exec "$HERE/iped/ui/iped-ui" "$HERE" "$@"
