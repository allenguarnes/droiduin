#!/usr/bin/env python3
# Minimal Soong stand-in: parse Android.bp files under an AOSP-shaped root and emit a
# Makefile that builds the requested cc modules for the linux_glibc x86_64 host variant.
# Covers the subset Berberis/Digitalis, libbase and liblog use; not a general Soong.
# Usage: bp.py ROOT OUT MODULE... > OUT/build.mk
import os, re, sys, glob, shlex

# ---------------------------------------------------------------- parser
TOK = re.compile(r'''\s+|//[^\n]*|/\*.*?\*/|(?P<s>"(?:[^"\\]|\\.)*")|(?P<r>`[^`]*`)|(?P<i>-?\d+)|(?P<id>[A-Za-z_@][\w.]*)|(?P<p>\+=|[{}\[\]():,=+])''', re.S)

class Sel:  # select(cond, {cases})
    def __init__(s, conds, cases): s.conds, s.cases = conds, cases

def tokenize(t):
    out, i = [], 0
    while i < len(t):
        m = TOK.match(t, i)
        if not m: raise SyntaxError('bad char %r at %d' % (t[i:i+20], i))
        i = m.end()
        k = m.lastgroup
        if k: out.append((k, m.group(k)))
    return out

class P:
    def __init__(s, toks, vars): s.t, s.i, s.vars = toks, 0, vars
    def peek(s): return s.t[s.i] if s.i < len(s.t) else (None, None)
    def next(s): v = s.t[s.i]; s.i += 1; return v
    def expect(s, v):
        k, x = s.next()
        if x != v: raise SyntaxError('expected %s got %s near %s' % (v, x, s.t[s.i-5:s.i+3]))
    def expr(s):
        v = s.operand()
        while s.peek()[1] == '+':
            s.next(); v = add(v, s.operand())
        return v
    def operand(s):
        k, x = s.next()
        if k == 's': return bytes(x[1:-1], 'utf-8').decode('unicode_escape')
        if k == 'r': return x[1:-1]
        if k == 'i': return int(x)
        if x == '[':
            l = []
            while s.peek()[1] != ']':
                l.append(s.expr())
                if s.peek()[1] == ',': s.next()
            s.next(); return l
        if x == '{': return s.body('}')
        if x == '(':  # tuple (select conditions / case keys)
            l = []
            while s.peek()[1] != ')':
                l.append(s.expr())
                if s.peek()[1] == ',': s.next()
            s.next(); return tuple(l)
        if k == 'id':
            if x == 'true': return True
            if x == 'false': return False
            if x == 'unset': return None
            if x == 'default': return 'default'
            if x == 'any': return 'any'
            if x == 'select':
                s.expect('('); conds = s.expr(); s.expect(','); s.expect('{')
                cases = []
                while s.peek()[1] != '}':
                    key = s.expr(); s.expect(':'); cases.append((key, s.expr()))
                    if s.peek()[1] == ',': s.next()
                s.next()
                if s.peek()[1] == ',': s.next()
                s.expect(')'); return Sel(conds, cases)
            if s.peek()[1] == '(':  # function call inside select condition
                s.next(); args = []
                while s.peek()[1] != ')':
                    args.append(s.expr())
                    if s.peek()[1] == ',': s.next()
                s.next(); return ('call', x, tuple(args))
            if x in s.vars: return s.vars[x]
            raise NameError('unknown variable ' + x)
        raise SyntaxError('unexpected %s %s' % (k, x))
    def body(s, end):
        d = {}
        while s.peek()[1] != end:
            k, x = s.next(); s.expect(':'); d[x] = s.expr()
            if s.peek()[1] == ',': s.next()
        s.next(); return d

def add(a, b):
    if a is None: return b
    if b is None: return a
    if isinstance(a, Sel) or isinstance(b, Sel): return ('+', a, b)
    if isinstance(a, dict): return merge(dict(a), b)
    return a + b

def parse_file(path, mods, dirrel):
    toks = tokenize(open(path).read()); vars = {}; p = P(toks, vars)
    while p.peek()[0]:
        k, x = p.next()
        n = p.peek()[1]
        if n in ('=', '+='):
            p.next(); v = p.expr(); vars[x] = add(vars[x], v) if n == '+=' else v
        elif n == '{':
            p.next(); body = p.body('}')
            if 'name' in body:
                body['_type'], body['_dir'] = x, dirrel
                mods.setdefault(body['name'], body)  # first wins (soong namespaces ignored)
        elif n == '(':
            p.next(); p.body(')')
        else: raise SyntaxError('%s: top-level %s %s' % (path, x, n))

# ---------------------------------------------------------------- evaluation
CONFIG = {('soong_config_variable', ('berberis', 'translation_arch')): 'arm64_to_x86_64',
          ('soong_config_variable', ('berberis', 'target_native_bridge_abi')): 'arm64',
          ('arch',()): 'x86_64', ('os',()): 'linux_glibc'}

def ev(v):
    if isinstance(v, Sel):
        conds = v.conds if isinstance(v.conds, tuple) and v.conds and v.conds[0] != 'call' else (v.conds,)
        vals = tuple(CONFIG.get((c[1], c[2])) for c in conds)
        for key, val in v.cases:
            keys = key if isinstance(key, tuple) else (key,)
            if all(k in ('default', 'any') or k == x for k, x in zip(keys, vals)): return ev(val)
        return None
    if isinstance(v, tuple) and v and v[0] == '+': return add(ev(v[1]), ev(v[2]))
    if isinstance(v, dict): return {k: ev(x) for k, x in v.items()}
    if isinstance(v, list):
        out = []
        for x in v:
            x = ev(x); out += x if isinstance(x, list) else [x]
        return out
    return v

def merge(a, b):  # append b onto a, Soong-style: lists append, maps recurse, scalars override
    for k, v in b.items():
        if k in a and isinstance(a[k], dict) and isinstance(v, dict): a[k] = merge(dict(a[k]), v)
        elif k in a and isinstance(a[k], list) and isinstance(v, list): a[k] = a[k] + v
        elif v is not None: a[k] = v
    return a

# Host linux_glibc x86_64 variant, applied in Soong's order.
VARIANT = [('arch', 'x86_64'), ('multilib', 'lib64'), ('target', 'host'), ('target', 'linux'),
           ('target', 'not_windows'), ('target', 'glibc'), ('target', 'linux_glibc'),
           ('target', 'host_linux'), ('target', 'linux_x86_64'), ('target', 'linux_glibc_x86_64')]

class Bp:
    def __init__(s, root):
        s.root, s.raw, s.cache = root, {}, {}
        for bp in sorted(glob.glob(root + '/**/Android.bp', recursive=True)):
            if '/.git/' in bp: continue
            parse_file(bp, s.raw, os.path.relpath(os.path.dirname(bp), root))
    def get(s, name):
        name = name.split(':')[-1] if name.startswith('//') else name
        if name in s.cache: return s.cache[name]
        if name not in s.raw:
            MISSING.add(name); s.raw[name] = {'name': name, '_type': 'cc_library_headers', '_dir': '.'}
        m = s.raw[name]; props = {}
        for d in ev(m.get('defaults', [])): merge(props, s.defaults(d))
        merge(props, ev({k: v for k, v in m.items() if k != 'defaults'}))
        for g, sub in VARIANT:
            blk = props.get(g, {}).get(sub)
            if blk: merge(props, blk)
        if props['_type'].startswith('cc_test') and props.get('gtest', True):  # Soong's implicit gtest dep
            props['static_libs'] = (props.get('static_libs') or []) + ['libgtest']
        if props['_type'].startswith('cc_library') and isinstance(props.get('static'), dict):
            merge(props, props['static'])
        s.cache[name] = props; return props
    def defaults(s, name):
        if name not in s.raw: MISSING.add(name); return {}
        m = s.raw[name]; props = {}
        for d in ev(m.get('defaults', [])): merge(props, s.defaults(d))
        return merge(props, ev({k: v for k, v in m.items() if k not in ('defaults', 'name', '_dir', '_type')}))

# ---------------------------------------------------------------- build graph
def L(m, k): return [x for x in (m.get(k) or []) if x is not None]

class Gen:
    def __init__(s, bp, out):
        s.bp, s.out, s.rules, s.done, s.errs = bp, out, [], set(), []
        s.root = bp.root
    def path(s, m, p): return os.path.normpath(os.path.join(s.root, m['_dir'], p))
    def srcs(s, m, key='srcs'):
        """Expand srcs: files, globs, :filegroup and :genrule references."""
        excl = {s.path(m, x) for x in L(m, 'exclude_srcs')}
        out = []
        for x in L(m, key):
            if x.startswith(':'):
                out += s.ref(x[1:])
            elif any(c in x for c in '*?'):
                out += sorted(glob.glob(s.path(m, x), recursive=True))
            else: out.append(s.path(m, x))
        return [x for x in out if x not in excl]
    def ref(s, name):
        name = name.split('{')[0]
        m = s.bp.get(name); t = m['_type']
        if t == 'filegroup': return s.srcs(m)
        if t.endswith('genrule'): return s.genrule(name)
        raise ValueError('cannot use %s (%s) as source' % (name, t))
    def gendir(s, name): return os.path.join(s.out, 'gen', name)
    def genrule(s, name):
        m = s.bp.get(name); gd = s.gendir(name)
        outs = [os.path.join(gd, o) for o in L(m, 'out')]
        if name in s.done: return outs
        s.done.add(name)
        ins = s.srcs(m); tf = [x for t in L(m, 'tool_files') for x in (s.ref(t[1:]) if t.startswith(':') else [s.path(m, t)])]
        cmd = m.get('cmd', ''); deps = list(ins) + tf
        def loc(label):
            if label.startswith(':'):
                r = s.ref(label[1:]); deps.extend(r); return ' '.join(r)
            if label in L(m, 'tools'):
                t = s.tool(label); deps.extend(s.toolfiles(label))
                if s.bp.get(label)['_type'].startswith('cc_binary'): deps.append(t)
                return t
            for t in L(m, 'tool_files'):
                if t == label: return s.path(m, t)
            raise ValueError('%s: unknown location %s' % (name, label))
        tools = L(m, 'tools')
        cmd = re.sub(r'\$\(locations? ([^)]+)\)', lambda g: loc(g.group(1)), cmd)
        if '$(location)' in cmd:
            cmd = cmd.replace('$(location)', loc(tools[0]) if tools else s.path(m, L(m, 'tool_files')[0]))
        cmd = (cmd.replace('$(in)', ' '.join(ins)).replace('$(out)', ' '.join(outs))
                  .replace('$(genDir)', gd).replace('$$', '$'))
        s.rules.append(('gen', name, outs, deps, cmd))
        return outs
    def toolfiles(s, name):
        m = s.bp.get(name); f = []
        if m['_type'].startswith('python'):
            f += s.srcs(m)
            for l in L(m, 'libs'): f += s.toolfiles(l)
            f += s.srcs(m, 'data')
        return f
    def tool(s, name):
        m = s.bp.get(name)
        if m['_type'].startswith('python'):
            main = s.path(m, m.get('main') or name + '.py')
            return 'PYTHONPATH=%s python3 %s' % (':'.join(s.pypath(name)), main)
        if m['_type'].startswith('cc_binary'):
            return s.binary(name)
        raise ValueError('tool type ' + m['_type'])
    def pypath(s, name, seen=None):
        seen = seen if seen is not None else []
        m = s.bp.get(name); d = os.path.join(s.root, m['_dir'])
        if d not in seen: seen.append(d)
        for l in L(m, 'libs'): s.pypath(l, seen)
        return seen
    # -- cc
    def exported(s, name, seen=None):
        """Include dirs a module exports to its direct dependents."""
        m = s.bp.get(name); t = m['_type']
        if t.endswith('genrule'):
            s.genrule(name); return [s.gendir(name)] + [os.path.join(s.gendir(name), d) for d in L(m, 'export_include_dirs')]
        inc = [s.path(m, d) for d in L(m, 'export_include_dirs') + L(m, 'export_system_include_dirs')]
        for k in ('export_header_lib_headers', 'export_static_lib_headers', 'export_shared_lib_headers',
                  'export_generated_headers', 'whole_static_libs'):
            for d in L(m, k): inc += s.exported(d)
        return inc
    def flags(s, name):
        m = s.bp.get(name); inc = []
        if m.get('include_build_directory', True): inc.append(os.path.join(s.root, m['_dir']))
        inc += [s.path(m, d) for d in L(m, 'local_include_dirs') + L(m, 'export_include_dirs')]
        inc += [os.path.join(s.root, d) for d in L(m, 'include_dirs')]
        for k in ('header_libs', 'static_libs', 'whole_static_libs', 'shared_libs', 'generated_headers'):
            for d in L(m, k):
                if d in DROP: continue
                inc += s.exported(d)
        # Soong's commonGlobalIncludes (system/core/include symlinks to libcutils/libutils headers)
        inc += [os.path.join(s.root, d) for d in GLOBAL_INCLUDES]
        inc = list(dict.fromkeys(inc))
        cf = L(m, 'cflags'); std = m.get('cpp_std') or 'gnu++20'
        return inc, cf, L(m, 'cppflags') + ['-std=' + std], L(m, 'conlyflags') + ['-std=' + (m.get('c_std') or 'gnu17')], L(m, 'asflags')
    def objs(s, name):
        m = s.bp.get(name)
        srcs = s.srcs(m) + [x for g in L(m, 'generated_sources') for x in s.genrule(g)]
        for g in L(m, 'generated_headers'): s.genrule(g)
        inc, cf, cpp, c, asf = s.flags(name)
        gen_deps = [x for g in L(m, 'generated_headers') + L(m, 'generated_sources') for x in s.genrule(g)]
        # header deps from transitive genrules (generated headers exported through header libs)
        gen_deps += [o for d in inc if d.startswith(os.path.join(s.out, 'gen')) for o in s.genrule(os.path.relpath(d, os.path.join(s.out, 'gen')).split('/')[0])]
        # flags file rewritten only on change, so a flag change rebuilds just this module
        ff = os.path.join(s.out, 'flags', name)
        txt = repr((inc, cf, cpp, c, asf))
        os.makedirs(os.path.dirname(ff), exist_ok=True)
        if not os.path.exists(ff) or open(ff).read() != txt: open(ff, 'w').write(txt)
        gen_deps = gen_deps + [ff, os.path.join(s.out, 'toolchain.flags')]
        objs = []
        for src in srcs:
            if not src.endswith(('.c', '.cc', '.cpp', '.S', '.s')): continue
            o = os.path.join(s.out, 'obj', name, os.path.relpath(src, s.root if not src.startswith(s.out) else s.out).replace('../', '__/')) + '.o'
            lang = 'c' if src.endswith('.c') else 'as' if src.endswith(('.S', '.s')) else 'cxx'
            fl = cf + (cpp if lang == 'cxx' else c if lang == 'c' else asf)
            s.rules.append(('cc', lang, o, src, ['-I' + i for i in inc] + fl, sorted(set(gen_deps))))
            objs.append(o)
        return objs
    def static(s, name):
        a = os.path.join(s.out, 'lib', name + '.a')
        if ('a', name) in s.done: return a
        s.done.add(('a', name))
        s.rules.append(('ar', a, s.objs(name)))
        return a
    def closure(s, name):
        """(whole archives, static archives, extra ldflags) for linking `name`."""
        whole, stat, ld, seen, dyn = [], [], [], set(), []
        def walk(n, is_whole):
            if n in seen or n in DROP: return
            seen.add(n); m = s.bp.get(n)
            if m['_type'] == 'cc_library_headers': return
            if n in SHARED:  # a real shared library: link against it, never pull in its statics
                dyn.append(s.binary(n)); return
            (whole if is_whole else stat).append(s.static(n))
            ld.extend(L(m, 'host_ldlibs') + L(m, 'ldflags'))
            for d in L(m, 'whole_static_libs'): walk(d, True)
            for d in L(m, 'static_libs') + L(m, 'shared_libs'): walk(d, False)
        m = s.bp.get(name)
        for d in L(m, 'whole_static_libs'): walk(d, True)
        for d in L(m, 'static_libs') + L(m, 'shared_libs'): walk(d, False)
        return whole, stat, ld + L(m, 'host_ldlibs') + L(m, 'ldflags'), dyn
    def binary(s, name):
        m = s.bp.get(name); shared = m['_type'] in ('cc_library_shared', 'cc_library') and name in SHARED
        out = os.path.join(s.out, 'lib' if shared else 'bin', (m.get('stem') or name) + ('.so' if shared else ''))
        if ('bin', name) in s.done: return out
        s.done.add(('bin', name))
        whole, stat, ld, dyn = s.closure(name)
        # a shared library exports all of its archives: its users (the entry library, the
        # proxies) call runtime functions nothing inside it references
        if shared: whole, stat = whole + stat, []
        # shared deps are found next to each other at run time (lib/ beside bin/)
        if shared: ld = ld + dyn + ['-Wl,-soname,' + os.path.basename(out), "-Wl,-rpath,'$ORIGIN'"]
        elif dyn: ld = ld + dyn + ["-Wl,-rpath,'$ORIGIN/../lib'"]
        s.rules.append(('link', out, s.objs(name), whole, stat + dyn, ld, shared))
        return out

GLOBAL_INCLUDES = ['system/core/libcutils/include', 'system/core/libutils/include', 'system/logging/liblog/include']
MISSING = set()
DROP = set()      # modules replaced by the host toolchain (filled from extra.bp's droiduin_drop)
SHARED = set()

def makefile(g):
    w = []; allout = []
    def esc(x): return x.replace('$', '$$')
    for r in g.rules:
        if r[0] == 'gen':
            _, name, outs, deps, cmd = r
            stamp = os.path.join(g.out, 'gen', name + '.stamp')
            w.append('%s: %s\n\t@mkdir -p %s && echo GEN %s && (%s) && touch $@\n' % (stamp, ' '.join(sorted(set(deps))), ' '.join(sorted({os.path.dirname(o) for o in outs} | {g.gendir(name)})), name, esc(cmd)))
            for o in outs: w.append('%s: %s\n' % (o, stamp))
        elif r[0] == 'cc':
            _, lang, o, src, fl, deps = r
            cc = {'c': '$(CC) $(CFLAGS)', 'cxx': '$(CXX) $(CXXFLAGS)', 'as': '$(CC) $(ASFLAGS)'}[lang]
            # module flags first so the toolchain flags (warnings off, optimisation) win
            w.append('%s: %s %s\n\t@mkdir -p $(@D) && echo CC %s && %s %s %s -MMD -MP -c %s -o $@\n-include %s.d\n' % (
                o, src, ' '.join(deps), os.path.relpath(src, g.root), cc.split()[0], ' '.join(shlex.quote(esc(f)) for f in fl), cc.split()[1], src, o[:-2]))
        elif r[0] == 'ar':
            _, a, objs = r
            w.append('%s: %s\n\t@mkdir -p $(@D) && rm -f $@ && $(AR) rcsD $@ $^\n' % (a, ' '.join(objs)))
        elif r[0] == 'link':
            _, out, objs, whole, stat, ld, shared = r
            allout.append(out)
            arch = [x for x in stat if not x.endswith('.so')]
            w.append('%s: %s %s %s\n\t@mkdir -p $(@D) && echo LINK $@ && $(CXX) %s -o $@ %s -Wl,--whole-archive %s -Wl,--no-whole-archive -Wl,--start-group %s -Wl,--end-group $(LDFLAGS) %s\n' % (
                out, ' '.join(objs), ' '.join(whole), ' '.join(stat), '-shared' if shared else '', ' '.join(objs), ' '.join(whole), ' '.join(arch), ' '.join(esc(x) for x in ld)))
    return 'all: %s\n\n' % ' '.join(allout) + '\n'.join(w)

if __name__ == '__main__':
    root, out = os.path.abspath(sys.argv[1]), os.path.abspath(sys.argv[2])
    bp = Bp(root)
    for n, m in bp.raw.items():
        if m['_type'] == 'droiduin_drop': DROP.update(ev(m['modules']))
        if m['_type'] == 'droiduin_shared': SHARED.update(ev(m['modules']))
    g = Gen(bp, out)
    for name in sys.argv[3:]:
        m = bp.get(name)
        if m['_type'].endswith('genrule'): g.genrule(name)
        else: g.binary(name)
    sys.stdout.write(makefile(g))
    if MISSING:
        sys.exit('bp.py: missing modules: ' + ' '.join(sorted(MISSING)))
