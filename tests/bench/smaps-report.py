#!/usr/bin/env python3
"""Per-process memory report from /proc/<pid>/smaps (or a saved copy), for tests/bench/memory.sh.

  smaps-report.py [--top N] [--heap LO-HI] <pid|smaps file>...

For each process: RSS, PSS, USS (private clean + dirty), shared, anonymous and swap, then the
same split per kind of mapping (Java heap when --heap gives its address range as hex, AOT
cache, libjvm, the droiduin binary, GPU driver libraries, other libraries, fonts, ICU and
other data files, the app's jars and APKs, framework jars, shm/memfd buffers, device
mappings, thread stacks by size guess, glibc arenas, other anonymous memory) and the N
largest single mappings by PSS. Sizes are MB.

"Shared" here is what the kernel counts as mapped by more than one process (Shared_Clean +
Shared_Dirty); private file pages of a read-only mapping are still page cache, reclaimable
and shared with the next process that maps the file.
"""
import re
import sys

FIELDS = ("Rss", "Pss", "Private_Clean", "Private_Dirty", "Shared_Clean", "Shared_Dirty", "Anonymous", "Swap")
HEAP_MAX = 64 << 20  # glibc non-main arena heaps are aligned to this


def kind(path, start, end, perms, heap):
    size = end - start
    if not path:
        if heap and heap[0] <= start < heap[1]:
            return "java heap"
        if start % HEAP_MAX == 0 and "rw" in perms:
            return "malloc arena"
        return "anon"
    if path == "[heap]":
        return "malloc arena"
    if path.startswith("[stack") or path.startswith("[anon: stack") or "stack" in path and path.startswith("["):
        return "stack"
    if path.startswith("["):
        return "anon " + path
    if path.endswith(".aot") or path.endswith(".jsa"):
        return "aot cache"
    if "libjvm" in path:
        return "libjvm"
    if re.search(r"nvidia|libGLX|libEGL|libvulkan|libdrm|/dri/|libgbm|radeon|amdgpu|mesa|libLLVM", path):
        return "gpu driver libs"
    if re.search(r"\.(ttf|otf|ttc)$", path):
        return "fonts"
    if re.search(r"/data/app/.*\.jar$", path):
        return "app jar"
    if re.search(r"\.apk$", path):
        return "framework-res apk" if "framework-res" in path else "app apk"
    if re.search(r"\.jar$|/modules$", path):
        return "framework/jdk jars"
    if re.search(r"icudt|\.dat$|\.res$", path):
        return "icu/data files"
    if path.startswith("/memfd:") or path.startswith("/dev/shm") or "(deleted)" in path:
        return "memfd/shm"
    if path.startswith("/dev/"):
        return "device"
    if re.search(r"/droiduin[^/]*$", path):
        return "droiduin binary"
    if re.search(r"libcef|chrome|\.pak$", path):
        return "cef"
    if re.search(r"\.so(\.|$)", path):
        if "/data/app/" in path or "/lib/x86_64/" in path or "/lib/arm64" in path:
            return "app native libs"
        return "system libs"
    return "other files"


def parse(src, heap):
    cats, maps, total = {}, [], dict.fromkeys(FIELDS, 0)
    cur = None
    for line in open(src, errors="replace"):
        m = re.match(r"^([0-9a-f]+)-([0-9a-f]+) (\S+) \S+ \S+ \S+\s*(.*)$", line)
        if m:
            start, end = int(m[1], 16), int(m[2], 16)
            path = m[4].strip()
            cur = {"kind": kind(path, start, end, m[3], heap), "path": path or "[anon]", "size": end - start,
                   "perms": m[3], **dict.fromkeys(FIELDS, 0)}
            maps.append(cur)
            continue
        f = line.split(":")[0]
        if cur is not None and f in total:
            kb = int(line.split()[1])
            cur[f] += kb
            total[f] += kb
            c = cats.setdefault(cur["kind"], dict.fromkeys(FIELDS, 0))
            c[f] += kb
    return total, cats, maps


def row(name, v):
    mb = lambda k: v[k] / 1024
    return "%-22s %8.1f %8.1f %8.1f %8.1f %8.1f %7.1f" % (
        name[:22], mb("Rss"), mb("Pss"), mb("Private_Clean") + mb("Private_Dirty"),
        mb("Shared_Clean") + mb("Shared_Dirty"), mb("Anonymous"), mb("Swap"))


def main():
    args, top, heap = sys.argv[1:], 12, None
    while args and args[0].startswith("--"):
        if args[0] == "--top":
            top = int(args[1])
        elif args[0] == "--heap":
            lo, hi = args[1].replace("0x", "").split("-")
            heap = (int(lo, 16), int(hi, 16))
        args = args[2:]
    for a in args:
        src, label = (f"/proc/{a}/smaps", f"pid {a}") if a.isdigit() else (a, a)
        if a.isdigit():
            try:
                label += " " + open(f"/proc/{a}/cmdline").read().replace("\0", " ")[:150]
            except OSError:
                pass
        try:
            total, cats, maps = parse(src, heap)
        except OSError as e:
            print(f"{label}: {e}")
            continue
        print(f"== {label}")
        print("%-22s %8s %8s %8s %8s %8s %7s" % ("kind", "rss", "pss", "uss", "shared", "anon", "swap"))
        print(row("TOTAL", total))
        for k, v in sorted(cats.items(), key=lambda kv: -kv[1]["Pss"]):
            if v["Rss"] >= 100:
                print(row(k, v))
        if top:
            print(f"-- top {top} mappings by pss")
            for m in sorted(maps, key=lambda m: -m["Pss"])[:top]:
                print("%8.1f rss %8.1f pss %8.1f anon  %s %s (%.0f MB mapped)" % (
                    m["Rss"] / 1024, m["Pss"] / 1024, m["Anonymous"] / 1024, m["perms"], m["path"][-90:],
                    m["size"] / 1048576))
        print()


main()
