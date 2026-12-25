#!/usr/bin/env python3
"""Has VirusTotal look at the files of a release before they are published.

    virustotal.py NOTES.md FILE...      uploads all, waits for all, appends the results to NOTES.md

Ends with an error when a file has no result, or when a scanner flags one that is not in
pack/virustotal-known (scanners whose alarm we have looked into, with the reason). The key comes from
$VT_API_KEY. The free access allows 4 requests a minute and files up to 650 MB; a file that was looked
at within a day is not sent again. After Bannerlator's tools/ci/virustotal_scan.py.
"""
import hashlib, json, os, subprocess, sys, time
from pathlib import Path

API = "https://www.virustotal.com/api/v3"
GAP, WAIT, DAY = 15.5, 60 * 60, 86400
last = 0.0


def call(method, url, file=None):
    """The key goes to curl by its input, never on the command line."""
    global last
    for _ in range(8):
        time.sleep(max(0, last + GAP - time.time()))
        last = time.time()
        cmd = ["curl", "-sS", "-X", method, "-H", "@-", "-H", "accept: application/json", "-w", "\n%{http_code}", "--max-time", "1800"]
        p = subprocess.run(cmd + (["-F", f"file=@{file}"] if file else []) + [url], input=f"x-apikey: {os.environ['VT_API_KEY'].strip()}\n", capture_output=True, text=True)
        body, _, code = p.stdout.rpartition("\n")
        if code == "404":
            return None
        if p.returncode == 0 and code.startswith("2"):
            return json.loads(body)
        print(f"  {method}: {code or p.stderr.strip()[:200]}, once more", flush=True)
        time.sleep(60 if code == "429" else 20)
    sys.exit(f"VirusTotal does not answer ({method})")


def looked(sha):
    a = (call("GET", f"{API}/files/{sha}") or {}).get("data", {}).get("attributes")
    return a if a and a.get("last_analysis_results") else None


def main():
    if not os.environ.get("VT_API_KEY", "").strip():
        sys.exit("VT_API_KEY is not set")
    notes, files = Path(sys.argv[1]), [Path(f) for f in sys.argv[2:]]
    known = {l.split(":", 1)[0].strip(): l.split(":", 1)[1].strip() for l in (Path(__file__).parent / "virustotal-known").read_text().splitlines() if ":" in l and not l.startswith("#")}
    sums = {f: hashlib.sha256(f.read_bytes()).hexdigest() for f in files}
    done, runs = {}, {}
    for f, sha in sums.items():
        a = looked(sha)
        if a and time.time() - a.get("last_analysis_date", 0) < DAY:
            done[f] = a
        elif a:
            runs[f] = call("POST", f"{API}/files/{sha}/analyse")["data"]["id"]
        else:
            runs[f] = call("POST", call("GET", f"{API}/files/upload_url")["data"], f)["data"]["id"]
        print(f"{f.name} {sha[:12]} {'known' if f in done else 'sent'}", flush=True)
    end = time.time() + WAIT
    while runs:
        for f in list(runs):
            if call("GET", f"{API}/analyses/{runs[f]}")["data"]["attributes"]["status"] == "completed":
                done[f] = looked(sums[f])
                del runs[f]
                print(f"{f.name} ready", flush=True)
        if runs and time.time() > end:
            sys.exit("no result in an hour: " + ", ".join(f.name for f in runs))
    lines, wrong = ["", "## VirusTotal", "", "Checked before this release. The other files are the same app under another package name.", ""], []
    for f in files:
        r = done[f]["last_analysis_results"]
        flags = {e: x.get("result") for e, x in sorted(r.items()) if x.get("category") in ("malicious", "suspicious")}
        said = sum(x.get("category") in ("malicious", "suspicious", "undetected", "harmless") for x in r.values())
        if said < 30:
            wrong.append(f"{f.name}: only {said} scanners answered")
        wrong += [f"{f.name}: {e}: {x}" for e, x in flags.items() if e not in known]
        lines.append(f"- [`{f.name}`](https://www.virustotal.com/gui/file/{sums[f]}): {len(flags)} of {said} scanners raise an alarm" + (f" ({', '.join(flags)})" if flags else ""))
        lines += [f"  - {why}" for why in dict.fromkeys(known[e] for e in flags if e in known)]
        print(lines[-1], *[f"    {e}: {x}" for e, x in flags.items()], sep="\n", flush=True)
    with notes.open("a") as o:
        o.write("\n".join(lines) + "\n")
    if s := os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(s, "a") as o:
            o.write("\n".join(lines + [""] + [f"- **{w}**" for w in wrong]) + "\n")
    if wrong:
        sys.exit("not released:\n" + "\n".join(wrong))


if __name__ == "__main__":
    main()
