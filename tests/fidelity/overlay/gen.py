"""Generates the sources of the reference emulator's framework overlay (see build.sh).

    gen.py R1_RES R36_RES REF_DUMP OUT_RES REPORT

R1_RES and R36_RES are AOSP frameworks/base/core/res/res at android-15.0.0_r1 (what the
emulator image's framework-res is built from) and android-15.0.0_r36 (Droiduin's). REF_DUMP
is `aapt2 dump resources` of the emulator's own framework-res.apk: the names an overlay can
override and reference. Writes the overlay's res/ tree to OUT_RES and a list of what it
carries, and what it can't, to REPORT.

Every resource name whose r36 definition differs from r1's (values compared as parsed XML,
files as parsed XML or bytes) goes in, with all of its r36 configurations: an overlay value
for a configuration beats the target's values for more specific ones, so a name is
overridden whole. Left out: strings, plurals and string arrays (r36's translations are not
appearance), attr and styleable definitions, ids and public declarations (an overlay can't
change them), and changed names r1 doesn't have (an overlay can't add resources to its
target).

References to the target are rewritten as such (`@*android:type/name`, `?android:attr/name`
or `?androidprv:attr/name` for private attrs, private XML attributes in the prv namespace). A reference to a name
r1 doesn't have becomes a resource of the overlay's own, defined as in r36 (and so on for
what that references); attrs among them are set by the overlay's theme styles as in r36.
Style items and XML attributes for attrs r1 doesn't define, which nothing carried reads,
are dropped (r1's code doesn't read them either). A file stays r1's when it references
something neither side can provide, an own attr no style sets, or an own file that stays
r1's, and a layout does when it uses a view class no r1 layout uses (r1's code may lack it:
r36's notification templates include a NotificationCloseButton). REPORT lists each.
"""

import os
import re
import sys
import xml.etree.ElementTree as ET

ANDROID_NS = "http://schemas.android.com/apk/res/android"
PRV_NS = "http://schemas.android.com/apk/prv/res/android"
TOOLS_NS = "http://schemas.android.com/tools"

# Release values of the aconfig flags core/res uses in values (framework/res/build.sh).
FEATURE_FLAGS = {"android.appwidget.flags.use_smaller_app_widget_system_radius": False}

# Value element -> resource type. Everything else in values/ is left out.
VALUE_TAGS = {
    "color": "color",
    "dimen": "dimen",
    "integer": "integer",
    "bool": "bool",
    "fraction": "fraction",
    "drawable": "drawable",
    "style": "style",
    "array": "array",
    "integer-array": "array",
}
ITEM_TYPES = {"color", "dimen", "integer", "bool", "fraction", "drawable", "layout", "style", "array"}

REF = re.compile(r"^([@?])(\+?)(?:\*?android:)?(?:([a-z-]+)/)?([A-Za-z0-9_.$]+)$")


def load_ref(path):
    """Names in the target: {(type, name): public?}; private attrs count as attr."""
    names = {}
    line_re = re.compile(r"^\s+resource 0x[0-9a-f]+ (\^?[a-z-]+)/(\S+)( PUBLIC)?")
    with open(path, encoding="utf-8") as f:
        for line in f:
            m = line_re.match(line)
            if m:
                t = "attr" if m.group(1) == "^attr-private" else m.group(1)
                names[(t, m.group(2))] = bool(m.group(3))
    return names


FLAG_ATTR = "{%s}featureFlag" % ANDROID_NS


def flag_on(el):
    flag = el.get(FLAG_ATTR, el.get("featureFlag"))
    if flag is None:
        return True
    name = flag.lstrip("!")
    if name not in FEATURE_FLAGS:
        sys.exit(f"gen.py: unknown feature flag {name}")
    return FEATURE_FLAGS[name] != flag.startswith("!")


def canon(el):
    """A comparable form of an element: tag, sorted attributes, stripped text, children."""
    attrs = tuple(sorted(el.attrib.items()))
    text = " ".join((el.text or "").split())
    return (el.tag, attrs, text, tuple(canon(c) for c in el if isinstance(c.tag, str)))


def value_type(el):
    if el.tag == "item":
        t = el.get("type")
        return t if t in ITEM_TYPES else None
    return VALUE_TAGS.get(el.tag)


def values_dirs(res):
    for d in sorted(os.listdir(res)):
        if d == "values" or d.startswith("values-"):
            for f in sorted(os.listdir(os.path.join(res, d))):
                if f.endswith(".xml"):
                    yield d, ET.parse(os.path.join(res, d, f)).getroot()


def load_values(res):
    """{(type, name): {dir: element}} over every values* directory."""
    out = {}
    for d, root in values_dirs(res):
        for el in root:
            if not isinstance(el.tag, str) or not flag_on(el):
                continue
            if el.get("product") not in (None, "default"):
                continue
            t = value_type(el)
            if t is not None:
                out.setdefault((t, el.get("name")), {})[d] = el
    return out


def load_attrs(res):
    """{name: <attr> element with its format}, top-level or in a declare-styleable."""
    out = {}
    for _, root in values_dirs(res):
        for el in root.iter("attr"):
            name = el.get("name")
            if el.get("format") or len(el):
                out.setdefault(name, el)
    return out


def file_canon(path):
    if path.endswith(".xml"):
        try:
            return canon(ET.parse(path).getroot())
        except ET.ParseError:
            pass
    with open(path, "rb") as f:
        return f.read()


def load_files(res):
    """{(type, name): {dir: path}} over the file resource directories."""
    out = {}
    for d in sorted(os.listdir(res)):
        if d == "values" or d.startswith("values-") or not os.path.isdir(os.path.join(res, d)):
            continue
        for f in sorted(os.listdir(os.path.join(res, d))):
            out.setdefault((d.split("-")[0], f.split(".")[0]), {})[d] = os.path.join(res, d, f)
    return out


class Overlay:
    def __init__(self, ref, r36_values, r36_files, r36_attrs, r1_view_tags):
        self.ref = ref
        self.view_tags = r1_view_tags
        self.values = r36_values
        self.files = r36_files
        self.attrs = r36_attrs
        self.values_out = {}  # dir -> [element]
        self.files_out = {}  # (dir, file name) -> ElementTree or source path
        self.local = set()  # (type, name) of the overlay's own resources
        self.queue = []
        self.pending = []  # (style element out, attr, value, where): attr r1 lacks
        self.dropped = {}  # reason -> [where]
        self.local_ids = set()
        self.uses = set()  # own resources the file being rewritten references
        self.file_uses = {}  # (dir, file name) -> own resources it references
        self.themed = set()  # own attrs some style sets

    def drop(self, reason, where):
        self.dropped.setdefault(reason, []).append(where)

    def ref_to(self, t, name):
        """How the overlay names a resource: the target's, its own, or None (neither has it)."""
        if (t, name) in self.ref:
            if t == "attr":
                # aapt2 takes no * in a ?reference; the prv namespace makes it private.
                return f"{'android' if self.ref[(t, name)] else 'androidprv'}:attr/{name}"
            return f"*android:{t}/{name}"
        if t == "attr" and name not in self.attrs or t != "attr" and (t, name) not in self.values and (t, name) not in self.files:
            return None
        if (t, name) not in self.local:
            self.local.add((t, name))
            self.queue.append((t, name))
        return f"{t}/{name}"

    def value(self, v):
        """A rewritten value, or None when it names something neither side has."""
        s = v.strip()
        m = REF.match(s)
        if not m or s in ("@null", "@empty"):
            return v
        sigil, _, t, name = m.groups()
        if sigil == "?":
            t = "attr"
        if t is None:
            return v
        if t == "id":
            if ("id", name) in self.ref:
                return f"@*android:id/{name}"
            self.local_ids.add(name)
            return f"@+id/{name}"
        r = self.ref_to(t, name)
        if (t, name) in self.local:
            self.uses.add((t, name))
        return None if r is None else sigil + r

    def style_parent(self, el):
        p = el.get("parent")
        name = el.get("name")
        if p is None and "." in name:
            p = name.rsplit(".", 1)[0]
            if ("style", p) not in self.ref and ("style", p) not in self.values:
                return None
        if not p:
            return p
        p = re.sub(r"^@?(\*?android:)?(style/)?", "", p)
        r = self.ref_to("style", p)
        if r is None:
            sys.exit(f"gen.py: style {name}: parent {p} is defined nowhere")
        return "@" + r

    def value_element(self, el, d):
        """A copy of a values element for the overlay, or None if it can't be expressed."""
        where = f"{d}/{value_type(el)}/{el.get('name')}"
        out = ET.Element(el.tag, {k: v for k, v in el.attrib.items() if k not in ("product", FLAG_ATTR, "parent")})
        if el.tag == "style":
            parent = self.style_parent(el)
            if parent is not None:
                out.set("parent", parent)
            for item in el:
                if isinstance(item.tag, str) and flag_on(item):
                    attr = re.sub(r"^\*?android:", "", item.get("name"))
                    self.pending.append((out, attr, item.text or "", where))
            return out
        # A plain value, or an array's items.
        sources = [i for i in el if isinstance(i.tag, str) and flag_on(i)] if len(el) else [el]
        for item in sources:
            v = self.value(item.text or "")
            if v is None:
                self.drop(f"value references {(item.text or '').strip()}, defined nowhere", where)
                return None
            target = out if item is el else ET.SubElement(out, item.tag, dict(item.attrib))
            target.text = v
        return out

    def xml_file(self, src, where):
        """A rewritten XML file, or None if it references something defined nowhere."""
        tree = ET.parse(src)
        self.uses = set()
        if where.startswith("layout"):
            new = {el.tag for el in tree.getroot().iter()} - self.view_tags
            if new:
                self.drop(f"whole file kept as r1's: views r1's layouts never use ({', '.join(sorted(new))})", where)
                return None
        for el in tree.getroot().iter():
            for k in list(el.attrib):
                v = el.attrib.pop(k)
                key = k
                if k.startswith("{" + TOOLS_NS + "}"):
                    continue
                if k.startswith("{" + ANDROID_NS + "}") or k.startswith("{" + PRV_NS + "}"):
                    attr = k.split("}", 1)[1]
                    public = self.ref.get(("attr", attr))
                    if public is None:
                        self.drop(f"XML attribute {attr}: attr not in r1", where)
                        continue
                    key = "{%s}%s" % (ANDROID_NS if public else PRV_NS, attr)
                nv = self.value(v)
                if nv is None:
                    self.drop(f"whole file kept as r1's: {v} is defined nowhere", where)
                    return None
                el.attrib[key] = nv
        return tree

    def add(self, t, name):
        """Adds every r36 configuration of a name."""
        for d, el in sorted(self.values.get((t, name), {}).items()):
            o = self.value_element(el, d)
            if o is not None:
                self.values_out.setdefault(d, []).append(o)
        for d, src in sorted(self.files.get((t, name), {}).items()):
            base = os.path.basename(src)
            out = self.xml_file(src, f"{d}/{base}") if src.endswith(".xml") else src
            if out is not None:
                self.files_out[(d, base)] = out
                self.file_uses[(d, base)] = self.uses

    def close(self):
        """Adds the overlay's own resources and the style items for its own attrs."""
        while True:
            while self.queue:
                t, name = self.queue.pop()
                if t == "attr":
                    el = self.attrs[name]
                    a = ET.Element("attr", {k: v for k, v in el.attrib.items()})
                    a.extend(el)
                    self.values_out.setdefault("values", []).append(a)
                else:
                    self.add(t, name)
            pending, self.pending = self.pending, []
            for out, attr, v, where in pending:
                if ("attr", attr) in self.ref:
                    name = f"*android:{attr}"
                elif ("attr", attr) in self.local:
                    name = attr
                    self.themed.add(attr)
                else:
                    self.pending.append((out, attr, v, where))
                    continue
                nv = self.value(v)
                if nv is None:
                    self.drop(f"style item {attr}: {v.strip()} is defined nowhere", where)
                else:
                    ET.SubElement(out, "item", {"name": name}).text = nv
            if not self.queue and len(self.pending) == len(pending):
                break
        for _, attr, _, where in self.pending:
            self.drop(f"style item {attr}: attr not in r1, read by nothing carried", where)
        # A file stays only if every own resource it references does (an own attr: if a style
        # sets it); dropping one can drop others.
        while True:
            produced = {(d.split("-")[0], f.split(".")[0]) for d, f in self.files_out}
            have = {("attr", a) for a in self.themed} | {
                k for k in self.local if k[0] != "attr" and (k not in self.files or k in produced)}
            bad = [k for k, uses in self.file_uses.items() if k in self.files_out and uses - have]
            if not bad:
                break
            for key in bad:
                del self.files_out[key]
                missing = ", ".join(sorted(f"{t}/{n}" for t, n in self.file_uses[key] - have))
                self.drop(f"whole file kept as r1's: needs {missing}, which r1 can't have", "/".join(key))

    def write(self, out_res):
        for d, els in self.values_out.items():
            root = ET.Element("resources", {"xmlns:androidprv": PRV_NS})
            root.extend(els)
            ET.indent(root)
            os.makedirs(os.path.join(out_res, d), exist_ok=True)
            ET.ElementTree(root).write(os.path.join(out_res, d, "r36.xml"), encoding="utf-8", xml_declaration=True)
        for (d, base), out in self.files_out.items():
            dst = os.path.join(out_res, d, base)
            os.makedirs(os.path.dirname(dst), exist_ok=True)
            if isinstance(out, str):
                with open(out, "rb") as i, open(dst, "wb") as o:
                    o.write(i.read())
            else:
                root = out.getroot()
                if not any(k.startswith("{" + PRV_NS) for el in root.iter() for k in el.attrib):
                    root.set("xmlns:androidprv", PRV_NS)
                out.write(dst, encoding="utf-8", xml_declaration=True)


def main():
    r1_res, r36_res, ref_dump, out_res, report = sys.argv[1:6]
    r36v, r36f = load_values(r36_res), load_files(r36_res)
    r1_view_tags = {
        el.tag
        for paths in load_files(r1_res).values()
        for d, path in paths.items()
        if d.startswith("layout")
        for el in ET.parse(path).getroot().iter()
    }
    ov = Overlay(load_ref(ref_dump), r36v, r36f, load_attrs(r36_res), r1_view_tags)
    ET.register_namespace("android", ANDROID_NS)
    ET.register_namespace("androidprv", PRV_NS)

    r1v, r1f = load_values(r1_res), load_files(r1_res)
    carried, new_only = [], []
    for r1, r36, form in ((r1v, r36v, canon), (r1f, r36f, file_canon)):
        for key in sorted(r36):
            a, b = r1.get(key, {}), r36[key]
            if {d: form(e) for d, e in a.items()} == {d: form(e) for d, e in b.items()}:
                continue
            if key not in ov.ref:
                new_only.append(f"{key[0]}/{key[1]}")
                continue
            ov.add(*key)
            carried.append(f"{key[0]}/{key[1]} [{', '.join(sorted(b))}]")
    ov.close()
    ov.write(out_res)

    with open(report, "w", encoding="utf-8") as f:
        f.write(f"# Overridden with r36's definition ({len(carried)} names, all configurations)\n")
        f.writelines(c + "\n" for c in carried)
        local = sorted(f"{t}/{n}" for t, n in ov.local)
        f.write(f"\n# The overlay's own resources: r36-only names those reference ({len(local)})\n")
        f.writelines(c + "\n" for c in local)
        f.write(f"\n# Overlay-local ids for ids r1 lacks ({len(ov.local_ids)})\n")
        f.writelines(c + "\n" for c in sorted(ov.local_ids))
        f.write("\n# Not expressible on r1, dropped\n")
        for reason, wheres in sorted(ov.dropped.items()):
            f.write(f"{reason}: {len(wheres)}x ({', '.join(wheres[:3])}{', ...' if len(wheres) > 3 else ''})\n")
        f.write(f"\n# Changed, but new in r36: nothing to override ({len(new_only)})\n")
        f.writelines(c + "\n" for c in new_only)
    print(f"gen.py: {len(carried)} names overridden, {len(local)} own resources, {sum(map(len, ov.dropped.values()))} drops")


if __name__ == "__main__":
    main()
