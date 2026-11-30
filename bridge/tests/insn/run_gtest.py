#!/usr/bin/env python3
# Run a gtest binary suite by suite in parallel; when a suite crashes, rerun its tests one by
# one so one abort doesn't hide the rest. Prints a per-suite table and writes RESULTS.tsv.
# Usage: run_gtest.py 'WRAPPER... BINARY' OUTDIR [JOBS] [extra gtest args...]
# (the first argument is split on spaces, e.g. 'runner ./tests' or 'qemu-aarch64-static ./tests')
import os, re, subprocess, sys
from concurrent.futures import ThreadPoolExecutor

cmd = sys.argv[1].split(); cmd[-1] = os.path.abspath(cmd[-1]); binary = cmd[-1]
outdir = os.path.abspath(sys.argv[2])
jobs = int(sys.argv[3]) if len(sys.argv) > 3 else 8
extra = sys.argv[4:]
os.makedirs(outdir, exist_ok=True)
cwd = os.path.dirname(binary)

def listing():
    out = subprocess.run(cmd + ['--gtest_list_tests'] + extra, cwd=cwd, capture_output=True, text=True).stdout
    suites, cur = {}, None
    for line in out.splitlines():
        if not line.startswith(' '): cur = line.split('#')[0].strip(); suites[cur] = []
        else: suites[cur].append(line.split('#')[0].strip())
    return suites

def run(filt, tag, timeout=180):
    log = os.path.join(outdir, re.sub(r'[^\w.-]', '_', tag) + '.log')
    try:
        p = subprocess.run(cmd + ['--gtest_color=no', '--gtest_filter=' + filt] + extra, cwd=cwd,
                           capture_output=True, text=True, errors='replace', timeout=timeout)
        out, rc = p.stdout + p.stderr, p.returncode
    except subprocess.TimeoutExpired as e:
        out, rc = (e.stdout or b'').decode(errors='replace') if isinstance(e.stdout, bytes) else (e.stdout or ''), 'timeout'
    open(log, 'w').write(out)
    ok = set(re.findall(r'^\[       OK \] (\S+)', out, re.M))
    bad = set(re.findall(r'^\[  FAILED  \] (\S+) \(', out, re.M))
    skip = set(re.findall(r'^\[  SKIPPED \] (\S+) \(', out, re.M))
    return rc, ok, bad, skip, out

def chunk(name, tests):
    """Run up to CHUNK tests of one suite in one process; isolate them one by one on a crash."""
    full = [name + t for t in tests]
    res = {f: 'disabled' for f in full if '.DISABLED_' in f or name.startswith('DISABLED_')}
    todo = [f for f in full if f not in res]
    if not todo: return res
    rc, ok, bad, skip, out = run(':'.join(todo), todo[0] + '+%d' % (len(todo) - 1))
    for f in todo:
        res[f] = 'pass' if f in ok else 'fail' if f in bad else 'skip' if f in skip else None
    for f in todo:
        if res[f] is None:
            rc1, ok1, bad1, skip1, out1 = run(f, f, 60)
            res[f] = ('pass' if f in ok1 else 'fail' if f in bad1 else 'skip' if f in skip1
                      else 'timeout' if rc1 == 'timeout' else 'crash')
    return res

CHUNK = 40
suites = listing()
work = [(n, t[i:i + CHUNK]) for n, t in suites.items() for i in range(0, len(t), CHUNK)]
results = {n: {} for n in suites}
with ThreadPoolExecutor(jobs) as ex:
    for (n, _), res in zip(work, ex.map(lambda w: chunk(*w), work)):
        results[n].update(res)
with open(os.path.join(outdir, 'RESULTS.tsv'), 'w') as f:
    for name, res in results.items():
        for t, v in res.items(): f.write('%s\t%s\n' % (t, v))
tot = {}
K = ('pass', 'fail', 'crash', 'timeout', 'skip', 'disabled')
print('%-50s' % 'suite' + ''.join('%9s' % k for k in K))
for name, res in sorted(results.items()):
    c = {k: sum(1 for v in res.values() if v == k) for k in K}
    for k, v in c.items(): tot[k] = tot.get(k, 0) + v
    print('%-50s' % name + ''.join('%9d' % c[k] for k in K))
print('%-50s' % 'TOTAL' + ''.join('%9d' % tot.get(k, 0) for k in K))
