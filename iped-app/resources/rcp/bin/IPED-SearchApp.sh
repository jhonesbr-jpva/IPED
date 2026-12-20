#!/bin/sh
# Case-root shim for the Eclipse RCP analysis UI on Linux (feature 004, task
# T054; case-launcher-packaging contract). Mirror of IPED-SearchApp.exe
# (Windows): launches the RCP UI bundled under the case on the SYSTEM Java 21
# (Linux distribution model — no bundled jre is used), passing the case folder
# as the application argument, then the user's arguments.
HERE="$(cd "$(dirname "$0")" && pwd)"
INI="$HERE/iped/ui/iped-ui.ini"
LOCALCONFIG="$HERE/iped/LocalConfig.txt"
UI="$HERE/iped/ui/iped-ui"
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
basetmp=
tmpdir=
for arg in "$@"; do
    case "$arg" in
        -D*)
            props=$((props + 1))
            # T229: the base temporary folder, as the JVM would have it
            case "$arg" in
                -Djava.io.basetmpdir=*) basetmp=${arg#-Djava.io.basetmpdir=} ;;
                -Djava.io.tmpdir=*) tmpdir=${arg#-Djava.io.tmpdir=} ;;
            esac
            ;;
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
# the key of every line of the ini that starts with -D, without trailing
# blanks (the Equinox launcher drops them), in plain sh
iniread=0
inikeys=
if [ -f "$INI" ] && [ -r "$INI" ]; then
    iniread=1
    while IFS= read -r line || [ -n "$line" ]; do
        case "$line" in
            -D*)
                key=${line#-D}
                key=${key%%=*}
                key=${key%"${key##*[![:space:]]}"}
                inikeys="$inikeys$nl$key"
                ;;
        esac
    done < "$INI"
fi
# T229: the JVM of the UI gets the temporary folder of its run on the command
# line, as the Bootstrap gives it to the processing JVM (task T213): since JDK
# 17 the temporary files of the JDK and of the libraries go to the
# java.io.tmpdir the JVM started with, and the session of the UI points the
# property to its folder only after the start. The folder is iped-temp<digits>,
# as the engine names it, under the indexTemp of the LocalConfig.txt of the
# case (read as the engine reads it), or under the base temporary folder (the
# leading -Djava.io.basetmpdir, else the leading -Djava.io.tmpdir, else /tmp,
# the temporary folder of a JVM on Linux) when that is default or cannot be
# used; it goes after --launcher.appendVmargs -vmargs (or after the user's own
# -vmargs) as -Djava.io.tmpdir, -Djava.io.basetmpdir and -Diped.runTempDir,
# which make the LocalConfig of the session adopt it, and the UI has it deleted
# once its process ends. No folder without a readable LocalConfig.txt (not a
# case the UI can open), when the user's own VM arguments or a -D line of the
# ini define one of those three keys (their choice wins), or when no folder
# can be created.
run=
newrunfolder() {
    mkdir -p "$1" 2>/dev/null
    n=$(od -An -N4 -tu4 /dev/urandom 2>/dev/null)
    n=${n##*[!0-9]}
    if [ -z "$n" ]; then
        n=$$
    fi
    if mkdir "$1/iped-temp$n" 2>/dev/null; then
        run="$1/iped-temp$n"
        return 0
    fi
    return 1
}
if [ -f "$LOCALCONFIG" ] && [ -r "$LOCALCONFIG" ]; then
    case "$inikeys$userkeys$nl" in
        *"${nl}java.io.tmpdir$nl"* | *"${nl}java.io.basetmpdir$nl"* | *"${nl}iped.runTempDir$nl"*) ;;
        *)
            # the indexTemp key of LocalConfig.txt: the first = without a
            # backslash before it splits the line, both sides trimmed, \= read
            # as =, comments and the byte order mark skipped, the last one wins
            indextemp=
            first=1
            bom=$(printf '\357\273\277')
            while IFS= read -r line || [ -n "$line" ]; do
                if [ "$first" = 1 ]; then
                    first=0
                    line=${line#"$bom"}
                fi
                case "$line" in
                    '' | '#'*) continue ;;
                    *=*) ;;
                    *) continue ;;
                esac
                key=${line%%=*}
                case "$key" in
                    # an escaped = in the key: not indexTemp
                    *'\') continue ;;
                esac
                key=${key#"${key%%[![:space:]]*}"}
                key=${key%"${key##*[![:space:]]}"}
                if [ "$key" != indexTemp ]; then
                    continue
                fi
                value=${line#*=}
                value=${value#"${value%%[![:space:]]*}"}
                value=${value%"${value##*[![:space:]]}"}
                indextemp=
                while :; do
                    case "$value" in
                        *'\='*)
                            indextemp="$indextemp${value%%'\='*}="
                            value=${value#*'\='}
                            ;;
                        *)
                            indextemp="$indextemp$value"
                            break
                            ;;
                    esac
                done
            done < "$LOCALCONFIG"
            base=$basetmp
            if [ -z "$base" ]; then
                base=$tmpdir
            fi
            if [ -z "$base" ]; then
                base=/tmp
            fi
            case "$base" in
                /*) ;;
                *) base="$(pwd)/$base" ;;
            esac
            parent=$base
            where=base
            case "$indextemp" in
                '' | [dD][eE][fF][aA][uU][lL][tT]) ;;
                *)
                    if [ -e "$indextemp" ] || mkdir -p "$indextemp" 2>/dev/null; then
                        parent=$indextemp
                        where=indexTemp
                    fi
                    ;;
            esac
            if ! newrunfolder "$parent"; then
                where=base
                newrunfolder "$base"
            fi
            if [ -n "$run" ]; then
                case "$run" in
                    /*) ;;
                    *) run="$(pwd)/$run" ;;
                esac
            fi
            ;;
    esac
fi
separator=$vmargs
if [ "$props" -gt 0 ] && [ "$iniread" = 1 ]; then
    known="${nl}java.class.path${nl}java.library.path$userkeys$inikeys"
    if [ -n "$run" ]; then
        # the run folder takes the place of these
        known="$known${nl}java.io.tmpdir${nl}java.io.basetmpdir${nl}iped.runTempDir"
    fi
    known="$known$nl"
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
if [ -n "$run" ]; then
    if [ "$separator" = 0 ]; then
        set -- "$@" --launcher.appendVmargs -vmargs
    fi
    set -- "$@" "-Djava.io.tmpdir=$run" "-Djava.io.basetmpdir=$base" "-Diped.runTempDir=$where"
    if [ ! -x "$UI" ]; then
        # no UI hands the folder over to be deleted: it goes now, still empty
        rmdir "$run" 2>/dev/null
    fi
fi
# T095 (option (a) of the user decision "DS-02 (Wayland)" of 2026-12-08): in
# a Wayland session with XWayland (WAYLAND_DISPLAY and DISPLAY set), the UI
# runs on X11 through XWayland, as the Swing UI does, so the Office preview
# can embed the window of LibreOffice (a native Wayland session cannot embed
# the window of another process). A GDK_BACKEND the user set is kept; an empty
# one counts as unset (GDK opens no display with it). Without XWayland
# (DISPLAY unset) nothing changes, and the Office preview degrades with a
# notice (divergence DV-83).
if [ -n "${WAYLAND_DISPLAY:-}" ] && [ -n "${DISPLAY:-}" ] && [ -z "${GDK_BACKEND:-}" ]; then
    GDK_BACKEND=x11
    export GDK_BACKEND
fi
if [ "$multicases" = 1 ]; then
    exec "$UI" "$@"
fi
exec "$UI" "$HERE" "$@"
