#!/usr/bin/env python3
# Markdown table of guest instruction test results: summarize.py RESULTS_DIR (run.sh's insn/results).
import os, sys
O = sys.argv[1]
K = ('pass', 'fail', 'crash', 'timeout', 'skip', 'disabled')
print('| suite | mode | ' + ' | '.join(K) + ' |'); print('|---|---|' + '---|' * len(K))
for b in sorted(os.listdir(O)):
    if not os.path.isdir(os.path.join(O, b)): continue
    for m in ('qemu', 'interpret-only', 'lite-translate-or-interpret', 'heavy', 'two-gear'):
        f = os.path.join(O, b, m, 'RESULTS.tsv')
        if not os.path.exists(f): continue
        v = [l.rstrip('\n').split('\t')[1] for l in open(f)]
        print('| %s | %s | %s |' % (b, m, ' | '.join(str(v.count(k)) for k in K)))
