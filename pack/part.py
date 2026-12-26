#!/usr/bin/env python3
"""Takes one part of pack/parts.json anew and puts it into finished parts in the place of the old one.

part.py PARTS NAME WORK
  PARTS  folder with base.json and its files; changed in place
  NAME   as in parts.json, e.g. "FEX 2612"
"""
import hashlib, json, subprocess, sys
from pathlib import Path

parts, name, work = Path(sys.argv[1]), sys.argv[2], Path(sys.argv[3])
part = next(p for p in json.loads((Path(__file__).parent / "parts.json").read_text()) if p["name"] == name)
base = json.loads((parts / "base.json").read_text())
entry = next(e for e in base if e.get("name") == name)
work.mkdir(parents=True)
file, folder = work / part["url"].rsplit("/", 1)[1], work / "part"
folder.mkdir()
subprocess.run(["curl", "-sSfL", "--retry", "3", "-o", file, part["url"]], check=True)
subprocess.run(["tar", "-xf", file, "-C", folder, "--no-same-owner"], check=True)
out = parts / entry["file"]
tar = subprocess.Popen(["tar", "--sort=name", "--owner=0", "--group=0", "--numeric-owner", "--mtime=2026-01-01", "-cf", "-", "-C", folder, "."], stdout=subprocess.PIPE)
subprocess.run(["zstd", "--ultra", "-22", "--long=27", "-T4", "-q", "-f", "-o", out], stdin=tar.stdout, check=True)
assert tar.wait() == 0
d = out.read_bytes()
print("changed", entry["file"], entry["bytes"], "->", len(d))
entry.update(bytes=len(d), sha256=hashlib.sha256(d).hexdigest())
(parts / "base.json").write_text(json.dumps(base, indent=1))
print("base.json", hashlib.sha256((parts / "base.json").read_bytes()).hexdigest())
