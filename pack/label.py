#!/usr/bin/env python3
"""Says in every 32-bit file of Wine what it is.

    label.py FOLDER      e.g. wine/lib/wine/i386-windows

Two thirds of Wine's files carry no version information. Scanners that guess take a small unnamed
32-bit file for something bad, so those get the same few lines the others have (company, name,
version). Only a section with the resources is added at the end; code and data stay as they are,
byte for byte, and resources that were there are kept.
"""
import struct, subprocess, sys
from pathlib import Path

VERSION, CODEPAGE = (11, 0, 0, 0), 1200


def up(v, a):
    return (v + a - 1) // a * a


def block(key, value=b"", kind=1, inside=()):
    """One node of a VERSIONINFO tree."""
    d = struct.pack("<HHH", 0, len(value) // 2 if kind and value else len(value), kind) + key.encode("utf-16le") + b"\0\0"
    d += b"\0" * (-len(d) % 4) + value
    for i in inside:
        d += b"\0" * (-len(d) % 4) + i
    return struct.pack("<H", len(d)) + d[2:]


def version(name):
    a, b, c, d = VERSION
    kind = {"exe": 1, "com": 1, "sys": 3, "drv": 3}.get(name.rsplit(".", 1)[-1], 2)
    fixed = struct.pack("<13I", 0xFEEF04BD, 0x10000, a << 16 | b, c << 16 | d, a << 16 | b, c << 16 | d, 0x3F, 0, 0x40004, kind, 0, 0, 0)
    words = {"CompanyName": "The Wine Project", "FileDescription": f"Wine {name}", "FileVersion": "11.0.0.0", "InternalName": name.rsplit(".", 1)[0],
             "LegalCopyright": "Copyright (c) 1993-2026 the Wine project authors (see winehq.org), LGPL-2.1", "OriginalFilename": name, "ProductName": "Wine", "ProductVersion": "11.0"}
    table = block("040904b0", inside=[block(k, (v + "\0").encode("utf-16le")) for k, v in words.items()])
    return block("VS_VERSION_INFO", fixed, 0, [block("StringFileInfo", inside=[table]), block("VarFileInfo", inside=[block("Translation", struct.pack("<HH", 0x409, CODEPAGE), 0)])])


def tree(d, at, base):
    """A resource directory as [(name or number, [...] or (place, size, codepage))]."""
    names, numbers = struct.unpack_from("<HH", d, at + 12)
    out = []
    for i in range(names + numbers):
        key, to = struct.unpack_from("<II", d, at + 16 + 8 * i)
        if key >> 31:
            p = base + (key & 0x7FFFFFFF)
            key = d[p + 2:p + 2 + 2 * struct.unpack_from("<H", d, p)[0]].decode("utf-16le")
        out.append((key, tree(d, base + (to & 0x7FFFFFFF), base) if to >> 31 else struct.unpack_from("<III", d, base + to)))
    return out


def section(top, rva, label):
    """The directories, their names and the entries for the data, and the new label behind them."""
    dirs, leaves, words, queue = [], [], {}, [top]
    size = 0
    for t in queue:
        dirs.append((size, t))
        size += 16 + 8 * len(t)
        queue += [c for _, c in t if isinstance(c, list)]
    where = {id(t): at for at, t in dirs}
    for _, t in dirs:
        for _, c in t:
            if not isinstance(c, list):
                leaves.append(c)
    first = size
    size += 16 * len(leaves)
    text = b""
    for _, t in dirs:
        for k, _ in t:
            if isinstance(k, str) and k not in words:
                words[k] = size + len(text)
                text += struct.pack("<H", len(k)) + k.encode("utf-16le")
    start = up(size + len(text), 8)
    out, n = b"", 0
    for _, t in dirs:
        named = sum(isinstance(k, str) for k, _ in t)
        out += struct.pack("<IIHHHH", 0, 0, 0, 0, named, len(t) - named)
        for k, c in t:
            if isinstance(c, list):
                to = 0x80000000 | where[id(c)]
            else:
                to, n = first + 16 * n, n + 1
            out += struct.pack("<II", 0x80000000 | words[k] if isinstance(k, str) else k, to)
    for l in leaves:
        out += struct.pack("<IIII", *(l if l is not None else (rva + start, len(label), 0)), 0)
    return (out + text).ljust(start, b"\0") + label


def checksum(d, at):
    d = bytes(d) + b"\0" * (len(d) % 2)
    total = sum(struct.unpack(f"<{len(d) // 2}H", d)) - sum(struct.unpack_from("<HH", d, at))
    while total >> 16:
        total = (total & 0xFFFF) + (total >> 16)
    return total + len(d)


def labelled(d, name):
    """The file with a label, or None where it has one or cannot take one."""
    d = bytearray(d)
    pe = struct.unpack_from("<I", d, 0x3C)[0]
    count, _, symbols, _, wide = struct.unpack_from("<HIIIH", d, pe + 6)
    opt, table = pe + 24, pe + 24 + wide
    if struct.unpack_from("<H", d, opt)[0] != 0x10B or symbols:
        return None
    align, falign = struct.unpack_from("<II", d, opt + 32)
    parts = [struct.unpack_from("<IIII", d, table + 40 * i + 8) for i in range(count)]
    if table + 40 * (count + 1) > min([struct.unpack_from("<I", d, opt + 60)[0]] + [p[3] for p in parts if p[2]]) or any(d[table + 40 * count:table + 40 * count + 40]):
        return None
    if len(d) != max(p[3] + p[2] for p in parts):
        return None
    top, rva = [], struct.unpack_from("<I", d, opt + 96 + 16)[0]
    if rva:
        at = next(p[3] + rva - p[1] for p in parts if p[1] <= rva < p[1] + max(p[0], p[2]))
        top = tree(d, at, at)
        if any(k == 16 for k, _ in top):
            return None
    top.append((16, [(1, [(0x409, None)])]))
    top.sort(key=lambda e: (not isinstance(e[0], str), 0 if isinstance(e[0], str) else e[0]))
    new = up(max(p[1] + max(p[0], p[2]) for p in parts), align)
    data = section(top, new, version(name))
    raw = up(len(data), falign)
    # The old resources stay where they are; their section only gives up its name.
    for i in range(count):
        if d[table + 40 * i:table + 40 * i + 8].rstrip(b"\0") == b".rsrc":
            d[table + 40 * i:table + 40 * i + 8] = b".rsdata\0"
    place = up(len(d), falign)
    struct.pack_into("<8sIIIIIIHHI", d, table + 40 * count, b".rsrc", len(data), new, raw, place, 0, 0, 0, 0, 0x40000040)
    struct.pack_into("<H", d, pe + 6, count + 1)
    struct.pack_into("<I", d, opt + 8, struct.unpack_from("<I", d, opt + 8)[0] + raw)
    struct.pack_into("<I", d, opt + 56, up(new + len(data), align))
    struct.pack_into("<II", d, opt + 96 + 16, new, len(data))
    d += b"\0" * (place - len(d)) + data.ljust(raw, b"\0")
    struct.pack_into("<I", d, opt + 64, checksum(d, opt + 64))
    return bytes(d)


def main(folder):
    done, left = 0, []
    for f in sorted(Path(folder).iterdir()):
        if f.is_symlink() or not f.is_file() or f.open("rb").read(2) != b"MZ":
            continue
        d = f.read_bytes()
        if struct.unpack_from("<I", d, struct.unpack_from("<I", d, 0x3C)[0] + 12)[0]:
            subprocess.run(["llvm-strip", "--strip-all", f], check=True)
            d = f.read_bytes()
        n = labelled(d, f.name)
        if n:
            f.write_bytes(n)
            done += 1
        elif "V\0S\0_\0V\0E\0R\0S\0I\0O\0N\0".encode() not in d:
            left.append(f.name)
    print(f"{done} labelled, {len(left)} could not take a label", *left[:20])


if __name__ == "__main__":
    main(sys.argv[1])
