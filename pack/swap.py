#!/usr/bin/env python3
"""Puts a new build of our display part (and of OpenGL) into finished parts, without making the others anew.

swap.py PARTS WINEDIRECT WINEDIRECT_X86 WORK [OPENGL]
  PARTS            folder with base.json and its files; changed in place
  WINEDIRECT       output of the winedirect build for arm64ec, WINEDIRECT_X86 the one for x86_64
  OPENGL           output of the opengl build, if that is new too
"""
import hashlib, json, shutil, subprocess, sys
from pathlib import Path

parts, arm, x86, work = map(Path, sys.argv[1:5])
opengl = Path(sys.argv[5]) if len(sys.argv) > 5 else None


def unpack(name):
    d = work / name
    d.mkdir(parents=True)
    zstd = subprocess.Popen(["zstd", "-dc", "--long=27", parts / f"{name}.tzst"], stdout=subprocess.PIPE)
    subprocess.run(["tar", "xf", "-", "-C", d], stdin=zstd.stdout, check=True)
    assert zstd.wait() == 0
    return d


def pack(folder, name):
    """As in pack.py: no owner, fixed times, files of one name beside each other."""
    files = sorted((p.name, str(p.relative_to(folder))) for p in folder.rglob("*") if p.is_symlink() or not p.is_dir())
    names = work / "names.txt"
    names.write_text("".join(f"./{f}\n" for _, f in files))
    tar = subprocess.Popen(["tar", "--owner=0", "--group=0", "--numeric-owner", "--mtime=2026-01-01", "-cf", "-", "-C", folder, "-T", names.resolve()], stdout=subprocess.PIPE)
    subprocess.run(["zstd", "--ultra", "-22", "--long=27", "-T4", "-q", "-f", "-o", parts / f"{name}.tzst"], stdin=tar.stdout, check=True)
    assert tar.wait() == 0


wine, direct = unpack("wine"), unpack("winedirect")
# Only its Unix half changes from build to build in a way that matters; the Windows halves stay labelled as they are.
# nsiproxy.so is Wine's own list of network cards with our fix, for every Wine our display part is put into.
for new, wines, own in ((arm / "aarch64-unix", wine / "lib/wine/aarch64-unix", direct / "11.0-19.1/aarch64-unix"),
                        (x86 / "x86_64-unix", None, direct / "11.0-19.1-x86_64/x86_64-unix")):
    for name in ("winedirect.so", "nsiproxy.so"):
        for folder in filter(None, (wines, own)):
            assert (folder / name).is_file() or (name == "nsiproxy.so" and folder == own and folder.is_dir()), folder / name
            shutil.copy(new / name, folder / name)
pack(wine, "wine")
pack(direct, "winedirect")
if opengl:
    helpers = unpack("helpers")
    for new in (opengl / "lib").iterdir():
        old = helpers / new.name
        assert old.is_file(), f"OpenGL's {new.name} is not in the parts"
        shutil.copy(new, old)
    pack(helpers, "helpers")

base = json.loads((parts / "base.json").read_text())
for e in base:
    d = (parts / e["file"]).read_bytes()
    now = {"bytes": len(d), "sha256": hashlib.sha256(d).hexdigest()}
    if e["sha256"] != now["sha256"]:
        print("changed", e["file"], e["bytes"], "->", now["bytes"])
        assert e["file"] in ("wine.tzst", "winedirect.tzst", *(["helpers.tzst"] if opengl else []))
    e.update(now)
(parts / "base.json").write_text(json.dumps(base, indent=1))
print("base.json", hashlib.sha256((parts / "base.json").read_bytes()).hexdigest())
