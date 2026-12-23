#!/bin/sh
# Checks the app's text patterns on the device itself (needs a root shell helper called rootsh).
cd "$(dirname "$0")/../.."
T=$(mktemp -d)
python3 -I - app/src/main/java > "$T/list" <<'P'
import re, sys, pathlib
for f in sorted(pathlib.Path(sys.argv[1]).rglob('*.kt')):
    for m in re.finditer(r'Regex\((?:"""(.*?)"""|"((?:[^"\\]|\\.)*)")', f.read_text()):
        print(m[1] if m[1] is not None else re.sub(r'\\(.)', r'\1', m[2]).replace('$key', 'key'))
P
CC="${CC:-/root/tools/bin/aarch64-android-clang --target=aarch64-linux-android31}"
env -u TERMUX_EXEC__PROC_SELF_EXE $CC "$(pwd)/tools/patterns/patterns.c" -o "$T/patterns" && cp "$T/patterns" "$T/list" /sdcard/Download/ && \
rootsh 'cd /data/local/tmp; mv /sdcard/Download/patterns dgpatterns; mv /sdcard/Download/list dgpatterns.txt; chmod 755 dgpatterns; LD_LIBRARY_PATH=/apex/com.android.i18n/lib64 ./dgpatterns < dgpatterns.txt; r=$?; rm dgpatterns dgpatterns.txt; exit $r'
