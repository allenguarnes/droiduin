"""Collects the licenses of the Rust crates linked into Droiduin's shipped binaries.

Writes <out>/CRATES.txt (name, version, license and source of each crate) and copies each
crate's license and notice files to <out>/<name>-<version>/. Only normal dependencies of the
shipped packages count (not build scripts' or tests'), for x86_64 Linux.

    python3 -I packaging/licenses.py <out-dir>
"""

import json
import os
import re
import shutil
import subprocess
import sys

SHIPPED = {"droiduin", "webview", "speech", "system", "hub"}
TARGET = "x86_64-unknown-linux-gnu"
LICENSE_FILE = re.compile(r"^(licen[cs]e|copying|notice|copyright|authors)", re.I)


def main(out):
    meta = json.loads(
        subprocess.run(
            ["cargo", "metadata", "--locked", "--format-version", "1", "--filter-platform", TARGET],
            check=True,
            capture_output=True,
        ).stdout
    )
    packages = {p["id"]: p for p in meta["packages"]}
    nodes = {n["id"]: n for n in meta["resolve"]["nodes"]}
    workspace = set(meta["workspace_members"])
    todo = [i for i in workspace if packages[i]["name"] in SHIPPED]
    seen = set()
    while todo:
        i = todo.pop()
        if i in seen:
            continue
        seen.add(i)
        for dep in nodes[i]["deps"]:
            if any(k["kind"] is None for k in dep["dep_kinds"]):
                todo.append(dep["pkg"])

    os.makedirs(out, exist_ok=True)
    lines = []
    missing = []
    for p in sorted((packages[i] for i in seen - workspace), key=lambda p: (p["name"], p["version"])):
        name = f'{p["name"]}-{p["version"]}'
        source = p.get("repository") or p.get("source") or ""
        lines.append(f'{p["name"]} {p["version"]}\t{p.get("license") or "see files"}\t{source}')
        root = os.path.dirname(p["manifest_path"])
        files = [f for f in os.listdir(root) if LICENSE_FILE.match(f) and os.path.isfile(os.path.join(root, f))]
        if p.get("license_file"):
            files.append(p["license_file"])
        if not files:
            missing.append(name)
            continue
        os.makedirs(os.path.join(out, name), exist_ok=True)
        for f in files:
            shutil.copy(os.path.join(root, f), os.path.join(out, name, os.path.basename(f)))
    with open(os.path.join(out, "CRATES.txt"), "w") as f:
        f.write("Rust crates in Droiduin's binaries: name version, license, source.\n")
        f.write("Their license files are in the directories beside this one.\n\n")
        f.write("\n".join(lines) + "\n")
    print(f"licenses: {len(lines)} crates, {len(missing)} without license files", file=sys.stderr)
    if missing:
        print("licenses: no license file in " + ", ".join(missing), file=sys.stderr)


if __name__ == "__main__":
    main(sys.argv[1])
