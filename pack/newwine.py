#!/usr/bin/env python3
"""Puts another build of our Wine into finished parts, without making the others anew.

newwine.py PARTS LAYER WORK
  PARTS  folder with base.json and its files; changed in place
  LAYER  the unpacked arm64ec layer (a .wcp of github.com/The412Banner/proton-wine)
What is ours in the Wine part (the display part, the video part, the list of network cards) stays as it is; swap.py brings new builds of it.
"""
import hashlib, json, shutil, subprocess, sys
from pathlib import Path

parts, layer, work = map(Path, sys.argv[1:4])
here = Path(__file__).resolve().parent
# As in pack.py.
SKIP = {"winewayland", "winex11", "winealsa", "winepulse", "winebth"}


def wanted(rel):
    top = rel.parts[0]
    if top not in ("bin", "lib", "share") or rel.suffix == ".a":
        return False
    if top == "lib" and rel.parts[1] != "wine":
        return False
    if top == "share" and (len(rel.parts) < 2 or rel.parts[1] in ("X11", "vulkan", "man", "applications")):
        return False
    return rel.name.split(".")[0] not in SKIP and rel.name != "winegstreamer.so"


def unpack(name):
    d = work / name
    d.mkdir(parents=True)
    zstd = subprocess.Popen(["zstd", "-dc", "--long=27", parts / f"{name}.tzst"], stdout=subprocess.PIPE)
    subprocess.run(["tar", "xf", "-", "-C", d], stdin=zstd.stdout, check=True)
    assert zstd.wait() == 0
    return d


def pack(folder, name):
    files = sorted((p.name, str(p.relative_to(folder))) for p in folder.rglob("*") if p.is_symlink() or not p.is_dir())
    names = work / "names.txt"
    names.write_text("".join(f"./{f}\n" for _, f in files))
    tar = subprocess.Popen(["tar", "--owner=0", "--group=0", "--numeric-owner", "--mtime=2026-01-01", "-cf", "-", "-C", folder, "-T", names.resolve()], stdout=subprocess.PIPE)
    subprocess.run(["zstd", "--ultra", "-22", "--long=27", "-T4", "-q", "-f", "-o", parts / f"{name}.tzst"], stdin=tar.stdout, check=True)
    assert tar.wait() == 0


old, direct = unpack("wine"), unpack("winedirect")
new = work / "new"
for p in sorted(layer.rglob("*")):
    rel = p.relative_to(layer)
    if p.is_dir() and not p.is_symlink() or not wanted(rel):
        continue
    (new / rel).parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(p, new / rel, follow_symlinks=False)
layers_win32u = hashlib.sha256((new / "lib/wine/aarch64-unix/win32u.so").read_bytes()).hexdigest()
own = direct / "11.0-19.1"
for p in own.rglob("*"):
    if p.is_file() and p.name != "wine.txt":
        shutil.copy2(p, new / "lib/wine" / p.relative_to(own))
# The layers as Bannerlator has them carry this note: DirectAudio is in them already.
note = "lib/wine/aarch64-unix/.directaudio_bundled"
if (old / note).is_file():
    shutil.copy2(old / note, new / note)
subprocess.run(["llvm-strip", new / "bin/wineserver"], check=True)
subprocess.run([sys.executable, "-I", here / "label.py", new / "lib/wine/i386-windows"], check=True)
listed = lambda d: {str(p.relative_to(d)) for p in d.rglob("*") if not p.is_dir()}
gone, more = listed(old) - listed(new), listed(new) - listed(old)
print("files gone:", sorted(gone), "new files:", sorted(more))
assert not gone, "the app's Wine would lack what it had"
pack(new, "wine")
# Our display part fits the one before as well: whoever imports that package gets it, too.
known = (own / "wine.txt").read_text().split()
(own / "wine.txt").write_text("\n".join([layers_win32u] + [k for k in known if k != layers_win32u]) + "\n")
pack(direct, "winedirect")

base = json.loads((parts / "base.json").read_text())
for e in base:
    d = (parts / e["file"]).read_bytes()
    now = {"bytes": len(d), "sha256": hashlib.sha256(d).hexdigest()}
    if e["sha256"] != now["sha256"]:
        print("changed", e["file"], e["bytes"], "->", now["bytes"])
        assert e["file"] in ("wine.tzst", "winedirect.tzst")
    e.update(now)
(parts / "base.json").write_text(json.dumps(base, indent=1))
