#!/usr/bin/env python3
"""Makes the parts that go into the app (app/src/main/assets/base).

pack.py WORK WINE HELPERS WINEDIRECT PADS EXTRAS FFMPEG OPENGL OUT [WINE_X86 WINEDIRECT_X86 BOX64 FFMPEG_X86]
  WORK        folder for downloads (kept, so a second run is quick)
  WINE        unpacked Proton 11.0-19.1 arm64ec layer
  HELPERS     folder with the libraries named in wine/helpers.txt
  WINEDIRECT  output of the winedirect build, with our winegstreamer.so in aarch64-unix
  PADS        our Direct controller from Bannerlator: system32 (arm64x), x86_64 and syswow64 (i386)
  FFMPEG      output of the ffmpeg build
  OPENGL      output of the opengl build
  WINE_X86, WINEDIRECT_X86, FFMPEG_X86   the same for the x86-64 layer, which the user downloads
  BOX64       output of the box64 build
  EXTRAS      folder with system32 and syswow64 files games often need (OpenAL Soft)
"""
import hashlib, json, os, shutil, subprocess, sys, zipfile
from pathlib import Path

here = Path(__file__).resolve().parent
if len(sys.argv) not in (10, 14):
    sys.exit(__doc__)
work, wine, helpers, direct, pads, extras, ffmpeg, opengl, out = map(Path, sys.argv[1:10])
SKIP = {"winewayland", "winex11", "winealsa", "winepulse", "winebth"}


def tree(src, dst, keep=lambda p: True):
    for p in sorted(src.rglob("*")):
        rel = p.relative_to(src)
        if p.is_dir() and not p.is_symlink() or not keep(rel):
            continue
        (dst / rel).parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(p, dst / rel, follow_symlinks=False)


def pack(folder, name):
    """A repeatable .tzst: no owner, fixed times. Files of one name lie beside each other, as Wine
    has most of them once per processor and they are alike; the wide window finds what repeats."""
    target = out / f"{name}.tzst"
    files = sorted((p.name, str(p.relative_to(folder))) for p in Path(folder).rglob("*") if p.is_symlink() or not p.is_dir())
    names = work / "names.txt"
    names.write_text("".join(f"./{f}\n" for _, f in files))
    tar = subprocess.Popen(["tar", "--owner=0", "--group=0", "--numeric-owner", "--mtime=2026-01-01", "-cf", "-", "-C", folder, "-T", names.resolve()], stdout=subprocess.PIPE)
    subprocess.run(["zstd", "--ultra", "-22", "--long=27", "-T4", "-q", "-f", "-o", target], stdin=tar.stdout, check=True)
    if tar.wait():
        sys.exit("tar failed")
    return target.stat().st_size


def wine_files(rel):
    top = rel.parts[0]
    if top not in ("bin", "lib", "share") or rel.suffix == ".a":
        return False
    if top == "lib" and rel.parts[1] != "wine":
        return False
    if top == "share" and (len(rel.parts) < 2 or rel.parts[1] in ("X11", "vulkan", "man", "applications")):
        return False
    # The Unix half of winegstreamer is ours and comes with WINEDIRECT.
    return rel.name.split(".")[0] not in SKIP and rel.name != "winegstreamer.so"


shutil.rmtree(out, ignore_errors=True)
out.mkdir(parents=True)
stage = work / "stage"
shutil.rmtree(stage, ignore_errors=True)
base = []


def add(folder, file, **info):
    size = pack(folder, file)
    base.append({**info, "file": f"{file}.tzst", "bytes": size, "sha256": hashlib.sha256((out / f"{file}.tzst").read_bytes()).hexdigest()})
    print(f"{file:14} {base[-1]['bytes'] / 1048576:6.1f} MB")


# Wine, with our display part in it
w = stage / "wine"
tree(wine, w, wine_files)
for sub in ("aarch64-unix", "aarch64-windows", "i386-windows"):
    tree(direct / sub, w / "lib/wine" / sub)
subprocess.run(["llvm-strip", w / "bin/wineserver"], check=True)
subprocess.run([sys.executable, "-I", here / "label.py", w / "lib/wine/i386-windows"], check=True)
add(w, "wine", type="WINE", name="DroidDeck-Proton 11-19.1")

# our display part on its own, for Wine packages the user imports
d = stage / "winedirect/11.0-19.1"
tree(direct, d)
win32u = hashlib.sha256((wine / "lib/wine/aarch64-unix/win32u.so").read_bytes()).hexdigest()
(d / "wine.txt").write_text(win32u + "\n")
if len(sys.argv) == 14:
    wine86, direct86, box64, ffmpeg86 = map(Path, sys.argv[10:14])
    d = stage / "winedirect/11.0-19.1-x86_64"
    tree(direct86, d)
    (d / "wine.txt").write_text(hashlib.sha256((wine86 / "lib/wine/x86_64-unix/win32u.so").read_bytes()).hexdigest() + "\n")
    b = stage / "box64"
    tree(box64, b)
    for name, version in (("avcodec", 62), ("avformat", 62), ("avutil", 60), ("swresample", 6), ("swscale", 9)):
        shutil.copy(ffmpeg86 / "lib" / f"lib{name}.so.{version}", b / f"lib{name}.so.{version}")
    add(b, "box64", dir="box64")
add(stage / "winedirect", "winedirect", dir="winedirect")

h = stage / "helpers"
h.mkdir()
last = None
for line in (here.parent / "wine/helpers.txt").read_text().splitlines():
    name, _, kind = line.partition(" ")
    if not name or name == "#" or line.startswith("#"):
        continue
    if kind == "link":
        (h / name).symlink_to(last)
    else:
        shutil.copy(helpers / name, h / name)
        last = name
# FFmpeg, for game videos.
for name, version in (("avcodec", 62), ("avformat", 62), ("avutil", 60), ("swresample", 6), ("swscale", 9)):
    shutil.copy(ffmpeg / "lib" / f"lib{name}.so.{version}", h / f"lib{name}.so.{version}")
# OpenGL on Vulkan.
for f in (opengl / "lib").iterdir():
    shutil.copy(f, h / f.name)
add(h, "helpers", dir="helpers")
add(pads, "pads", dir="pads")
add(extras, "extras", dir="extras")

for i, part in enumerate(json.loads((here / "parts.json").read_text())):
    file = work / part["url"].rsplit("/", 1)[1]
    if not file.is_file():
        subprocess.run(["fastdl", "url", part["url"], file], check=True)
    folder = stage / f"part{i}"
    folder.mkdir()
    if file.suffix == ".zip":
        with zipfile.ZipFile(file) as z:
            z.extractall(folder)
    else:
        subprocess.run(["tar", "-xf", file, "-C", folder, "--no-same-owner"], check=True)
    inside = list(folder.iterdir())
    add(inside[0] if len(inside) == 1 and inside[0].is_dir() else folder, f"{part['type'].lower()}{i}", type=part["type"], name=part["name"], **({"mali": True} if part.get("mali") else {}))

(out / "base.json").write_text(json.dumps(base, indent=1))
print("total", round(sum(b["bytes"] for b in base) / 1048576, 1), "MB")
