#!/bin/sh
# Case-root shim for the Eclipse RCP analysis UI on Linux (feature 004, task
# T054; case-launcher-packaging contract). Mirror of IPED-SearchApp.exe
# (Windows): launches the RCP UI bundled under the case on the SYSTEM Java 21
# (Linux distribution model — no bundled jre is used), passing the case folder
# as the application argument, then the user's arguments.
HERE="$(cd "$(dirname "$0")" && pwd)"
INI="$HERE/iped/ui/iped-ui.ini"
nl='
'
# T228: the -D... arguments that come before the others are system properties
# for the JVM of the UI, as the -D options of the JVM of IPED-SearchApp.exe
# (its IPED-SearchApp.l4j.ini; the legacy BootstrapUI passed the system
# properties of its launcher to the Swing UI). They go last, after
# --launcher.appendVmargs -vmargs, or after the user's own -vmargs without a
# second one, but never one whose key a -D line of the launcher configuration
# of the case (iped/ui/iped-ui.ini) or a -D after the user's own -vmargs
# defines, nor java.class.path or java.library.path. Without a readable
# iped-ui.ini they stay where they are, as before.
props=0
for arg in "$@"; do
    case "$arg" in
        -D*) props=$((props + 1)) ;;
        *) break ;;
    esac
done
multicases=0
vmargs=0
userkeys=
i=0
for arg in "$@"; do
    i=$((i + 1))
    if [ "$i" -le "$props" ]; then
        continue
    fi
    if [ "$vmargs" = 1 ]; then
        case "$arg" in
            -D*)
                key=${arg#-D}
                userkeys="$userkeys$nl${key%%=*}"
                ;;
        esac
    fi
    case "$arg" in
        # Like the legacy AppMain, -multicases <folder or case list> names the
        # cases to open instead of the case of this folder: then only the
        # user's arguments are passed (task T198).
        -multicases) multicases=1 ;;
        # matched ignoring case, as the Equinox launcher matches it
        -[vV][mM][aA][rR][gG][sS]) vmargs=1 ;;
    esac
done
if [ "$props" -gt 0 ] && [ -f "$INI" ] && [ -r "$INI" ]; then
    # the key of every line of the ini that starts with -D, without trailing
    # blanks (the Equinox launcher drops them), in plain sh
    known="${nl}java.class.path${nl}java.library.path$userkeys"
    while IFS= read -r line || [ -n "$line" ]; do
        case "$line" in
            -D*)
                key=${line#-D}
                key=${key%%=*}
                key=${key%"${key##*[![:space:]]}"}
                known="$known$nl$key"
                ;;
        esac
    done < "$INI"
    known="$known$nl"
    separator=$vmargs
    i=0
    # moves each leading -D to the end of the arguments, or drops it
    while [ "$i" -lt "$props" ]; do
        i=$((i + 1))
        arg=$1
        shift
        key=${arg#-D}
        key=${key%%=*}
        if [ -z "$key" ]; then
            continue
        fi
        case "$known" in
            *"$nl$key$nl"*) continue ;;
        esac
        if [ "$separator" = 0 ]; then
            set -- "$@" --launcher.appendVmargs -vmargs
            separator=1
        fi
        set -- "$@" "$arg"
    done
fi
if [ "$multicases" = 1 ]; then
    exec "$HERE/iped/ui/iped-ui" "$@"
fi
exec "$HERE/iped/ui/iped-ui" "$HERE" "$@"
