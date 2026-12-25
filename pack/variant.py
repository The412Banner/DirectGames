#!/usr/bin/env python3
"""The finished app under another package name: only its manifest is changed.

    variant.py IN.apk NAME OUT.apk      NAME is one of pack/variants

Android's binary manifest keeps all its words in one table, so the words that hold the package name,
the label and the variant are changed there. The result has to be signed (pack/apk.sh does it).
"""
import struct, sys, zipfile
from pathlib import Path

HOME = "com.directgames"


def table(d, at):
    """The words of a string table and where it ends."""
    kind, head, size, count, styles, flags, start, _ = struct.unpack_from("<HHIIIIII", d, at)
    assert kind == 1 and not styles
    utf8, out = flags & 0x100, []
    for o in struct.unpack_from(f"<{count}I", d, at + head):
        p = at + start + o
        if utf8:
            p += 2 if d[p] & 0x80 else 1
            n = d[p]
            p += 1
            if n & 0x80:
                n = (n & 0x7f) << 8 | d[p]
                p += 1
            out.append(d[p:p + n].decode())
        else:
            n, = struct.unpack_from("<H", d, p)
            p += 2
            assert not n & 0x8000
            out.append(d[p:p + 2 * n].decode("utf-16le"))
    return out, at + size, flags


def packed(words, flags):
    body, at = b"", []
    for w in words:
        at.append(len(body))
        if flags & 0x100:
            b = w.encode()
            size = lambda n: bytes([n]) if n < 0x80 else bytes([0x80 | n >> 8, n & 0xff])
            body += size(len(w)) + size(len(b)) + b + b"\0"
        else:
            body += struct.pack("<H", len(w)) + w.encode("utf-16le") + b"\0\0"
    body += b"\0" * (-len(body) % 4)
    start = 28 + 4 * len(words)
    return struct.pack("<HHIIIIII", 1, 28, start + len(body), len(words), 0, flags & ~1, start, 0) + struct.pack(f"<{len(words)}I", *at) + body


def renamed(d, name, package):
    words, end, flags = table(d, 8)
    label = "DirectGames " + name.replace("-", " ")
    # What belongs to the package: its name, permissions and providers. Our classes keep theirs.
    own = {HOME: package, "DirectGames": label, "v:": "v:" + name}
    own |= {w: package + w[len(HOME):] for w in words if w.startswith(HOME + ".") and (w.endswith(("_PERMISSION", ".logs", ".documents", ".androidx-startup")))}
    for need in (HOME, "DirectGames", "v:", HOME + ".logs", HOME + ".documents"):
        assert words.count(need) == 1, need
    new = [own.get(w, w) for w in words]
    d = d[:8] + packed(new, flags) + d[end:]
    return d[:4] + struct.pack("<I", len(d)) + d[8:], {w: n for w, n in zip(words, new) if w != n}


def main():
    source, name, target = sys.argv[1:4]
    package = dict(l.split() for l in (Path(__file__).parent / "variants").read_text().splitlines())[name]
    with zipfile.ZipFile(source) as i, zipfile.ZipFile(target, "w") as o:
        for e in i.infolist():
            data = i.read(e)
            if e.filename.startswith("META-INF/") and e.filename.rsplit(".", 1)[-1] in ("RSA", "SF", "MF"):
                continue
            if e.filename == "AndroidManifest.xml":
                data, changed = renamed(data, name, package)
                print(package, *changed.values(), sep="\n  ")
            o.writestr(e, data, e.compress_type, 9)


if __name__ == "__main__":
    main()
