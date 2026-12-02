"""Writes THIRD-PARTY-NOTICES: the license texts and notices of everything Droiduin's release
packages ship besides Droiduin's own code. Run through packaging/third-party.sh, which documents
the arguments. Deterministic: the same checkout, Cargo.lock and framework build give the same
bytes (sorted everywhere, no dates).

Sections:
  1. Droiduin's NOTICE, verbatim.
  2. Skia and the libraries built into the prebuilt Skia (texts in skia/, see skia/SOURCES).
  3. Every crate linked into the release binaries: the normal (not build or dev) dependency
     graph of the binary packages for x86_64 Linux, from `cargo tree`, with each crate's
     license files from its source in the Cargo registry (top level, plus license files of
     vendored code up to three directories down). Crates without any get upstream's (crates/),
     else their declared license's standard text with their Cargo.toml authors.
  4. The bundled fonts' and 5. hyphenation patterns' license files, from the framework build.
  6. Other code and data in the framework and binaries, with the notices their files carry.
  7. The bundled Java runtime: a pointer to its own legal/ directory.
  8. Full texts referred to above (Apache-2.0 once instead of hundreds of copies; LGPL-2.1).
"""

import json
import os
import re
import struct
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
RULE = "=" * 78
SUBRULE = "-" * 78

# The packages whose binaries the release ships, and the target they are built for.
BINARY_PACKAGES = ["droiduin", "system", "webview", "speech", "hub"]
TARGET = "x86_64-unknown-linux-gnu"

LICENSE_NAME = re.compile(
    r"^(licen[cs]e|copying|copyright|notice|unlicense|ftl)([-._ ][^/]*)?$|_licen[cs]e(\.txt)?$",
    re.I,
)
TEXT_EXT = re.compile(r"(\.(txt|md|rst|apache|mit|bsd|lib|lgpl|gpl|unicode|zlib|isc))?$", re.I)
SKIP_DIRS = {"tests", "test", "examples", "benches", "target", ".git", "fuzz", "doc", "docs"}
# License files of vendored code that are needed although their directory is otherwise skipped.
EXTRA_FILES = {"freetype-sys": ["freetype2/docs/FTL.TXT"]}

MIT_TEXT = """Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
"""


def die(msg):
    sys.stderr.write(f"third-party: {msg}\n")
    sys.exit(1)


def read(path):
    with open(path, encoding="utf-8", errors="replace") as f:
        return f.read().replace("\r\n", "\n").replace("\r", "\n")


def norm(text):
    return re.sub(r"\s+", " ", text).strip().lower()


def is_apache2(text):
    n = norm(text)
    return (
        "apache license" in n
        and "version 2.0, january 2004" in n
        and "terms and conditions for use, reproduction, and distribution" in n
    )


# Copyright statements in an Apache-2.0 license file, outside the template's placeholders.
COPYRIGHT_LINE = re.compile(r"^\s*(copyright|\(c\)|©)\s*(\(c\)|©)?\s*[0-9]", re.I)


def apache_copyrights(text):
    out = []
    for line in text.split("\n"):
        if COPYRIGHT_LINE.match(line) and "[yyyy]" not in line and "{yyyy}" not in line:
            out.append(line.strip())
    return out


class Out:
    def __init__(self):
        self.parts = []

    def w(self, s=""):
        self.parts.append(s + "\n")

    def section(self, n, title):
        self.w()
        self.w(RULE)
        self.w(f"{n}. {title}")
        self.w(RULE)
        self.w()

    def entry(self, title, lines=()):
        self.w(SUBRULE)
        self.w(title)
        for line in lines:
            self.w(line)
        self.w()

    def text(self, label, body):
        """A license file: Apache-2.0 texts become a reference plus their copyright lines."""
        if is_apache2(body):
            head = body.split("Apache License", 1)[0].strip()
            self.w(f"[{label}] Apache License, Version 2.0: full text in section 8.")
            if head and not is_apache2(head):
                self.w(head)
            for c in apache_copyrights(body.split("END OF TERMS AND CONDITIONS", 1)[-1]):
                self.w(c)
            self.w()
            return
        self.w(f"[{label}]")
        self.w(body.strip("\n"))
        self.w()


def cargo(root, args):
    r = subprocess.run(
        ["cargo", *args], cwd=root, capture_output=True, text=True, check=False
    )
    if r.returncode != 0:
        die(f"cargo {' '.join(args)} failed:\n{r.stderr}")
    return r.stdout


def release_crates(root):
    """(name, version) of every non-workspace crate in the binaries' normal dependency graph."""
    found = set()
    for pkg in BINARY_PACKAGES:
        out = cargo(
            root,
            ["tree", "--locked", "-p", pkg, "-e", "normal", "--target", TARGET,
             "--prefix", "none", "-f", "{p}"],
        )
        for line in out.splitlines():
            m = re.match(r"^(\S+) v(\S+)( \(([^)]*)\))?", line)
            if not m:
                continue
            src = m.group(4) or ""
            if src.startswith("/"):  # a workspace crate: Droiduin's own
                continue
            found.add((m.group(1), m.group(2)))
    return found


def license_files(d, name):
    files = []
    for top, dirs, names in os.walk(d):
        rel = os.path.relpath(top, d)
        depth = 0 if rel == "." else rel.count("/") + 1
        dirs[:] = sorted(
            x for x in dirs
            if depth < 3 and x not in SKIP_DIRS and "test" not in x.lower()
        )
        for n in sorted(names):
            if LICENSE_NAME.search(n) and TEXT_EXT.search(n) and not n.endswith((".svg", ".rs", ".py")):
                files.append(n if rel == "." else f"{rel}/{n}")
    for extra in EXTRA_FILES.get(name, []):
        if os.path.isfile(os.path.join(d, extra)) and extra not in files:
            files.append(extra)
    return sorted(files)


def load_sources(path):
    rows = []
    for line in read(path).splitlines():
        if line and not line.startswith("#"):
            rows.append(line.split("|"))
    return rows


def first_line_comment_block(path, stop):
    """The leading license comment of a source file, up to the first line matching `stop`."""
    lines = []
    for line in read(path).splitlines():
        if re.match(stop, line):
            break
        lines.append(re.sub(r"^\s*(/\*+|\*+/|\*+|//)\s?", "", line).rstrip())
    return re.sub(r"\n{3,}", "\n\n", "\n".join(lines)).strip("\n")


def font_copyright(path):
    """The copyright notice (name ID 0, Windows English) of a font file's first face."""
    with open(path, "rb") as f:
        d = f.read()
    o = 0
    if d[:4] == b"ttcf":
        o = struct.unpack(">I", d[12:16])[0]
    (tables,) = struct.unpack(">H", d[o + 4 : o + 6])
    for i in range(tables):
        tag, _, off, _ = struct.unpack(">4sIII", d[o + 12 + 16 * i : o + 28 + 16 * i])
        if tag != b"name":
            continue
        _, count, strings = struct.unpack(">HHH", d[off : off + 6])
        for j in range(count):
            pid, _, lang, nid, length, so = struct.unpack(">6H", d[off + 6 + 12 * j : off + 18 + 12 * j])
            if nid == 0 and pid == 3 and lang == 0x409:
                start = off + strings + so
                return d[start : start + length].decode("utf-16-be").strip()
    return ""


def main():
    if len(sys.argv) != 4:
        die("usage: notices.py <checkout> <framework build dir> <output file>")
    root, framework, output = sys.argv[1:4]
    root = os.path.abspath(root)
    fonts = os.path.join(framework, "fonts")
    hyphen = os.path.join(fonts, "hyphen-data")
    for p in (fonts, hyphen):
        if not os.path.isdir(p):
            die(f"{p} is missing: build the framework first (sh framework/build.sh)")

    meta = json.loads(
        cargo(root, ["metadata", "--locked", "--format-version", "1", "--filter-platform", TARGET])
    )
    version = next(p["version"] for p in meta["packages"] if p["name"] == "droiduin" and p["source"] is None)
    by_key = {(p["name"], p["version"]): p for p in meta["packages"] if p["source"] is not None}
    crates = sorted(release_crates(root))
    missing = [c for c in crates if c not in by_key]
    if missing:
        die(f"not in cargo metadata: {missing}")
    upstream = {row[0]: (row[1], row[2]) for row in load_sources(os.path.join(HERE, "crates", "SOURCES"))}

    o = Out()
    o.w(f"Droiduin {version}: third-party notices")
    o.w()
    o.w("Droiduin is licensed under the Apache License, Version 2.0 (LICENSE). This file lists")
    o.w("the third-party software and data this package contains, with their licenses and")
    o.w("notices. Generated by packaging/third-party.sh from the source tree it was built from.")
    o.w()
    o.w("  1. Droiduin's NOTICE")
    o.w("  2. Skia and the libraries built into it (in droiduin)")
    o.w(f"  3. Rust crates ({len(crates)}, in droiduin, droiduin-hub, droiduin-system,")
    o.w("     droiduin-webview and droiduin-speech)")
    o.w("  4. Fonts")
    o.w("  5. Hyphenation patterns")
    o.w("  6. Other code and data")
    o.w("  7. Java runtime")
    o.w("  8. License texts")

    # 1. NOTICE
    o.section(1, "Droiduin's NOTICE")
    o.w(read(os.path.join(root, "NOTICE")).rstrip("\n"))

    # 2. Skia
    o.section(2, "Skia and the libraries built into it")
    o.w("droiduin links the prebuilt Skia library of skia-bindings (rust-skia) statically. It")
    o.w("contains Skia and the libraries below. FreeType and fontconfig are the system's.")
    o.w()
    for file, name, lic, src in load_sources(os.path.join(HERE, "skia", "SOURCES")):
        o.entry(name, [f"License: {lic}", f"Source: {src}"])
        o.text(file, read(os.path.join(HERE, "skia", file)))

    # 3. Crates
    o.section(3, "Rust crates")
    o.w("Each crate is listed with its declared license (SPDX) and the license files of its")
    o.w("published source, as published. Where a crate offers a choice of licenses, Droiduin")
    o.w("uses it under a permissive one (never a GPL option).")
    o.w()
    fallback = []
    has_plasma = False
    for name, ver in crates:
        p = by_key[(name, ver)]
        d = os.path.dirname(p["manifest_path"])
        lines = [f"License: {p.get('license') or 'see below'}"]
        url = p.get("repository") or p.get("homepage")
        lines.append(f"Source: https://crates.io/crates/{name}/{ver}" + (f" ({url})" if url else ""))
        files = license_files(d, name)
        if p.get("license_file") and p["license_file"] not in files:
            files.append(p["license_file"])
        texts = [(f, read(os.path.join(d, f))) for f in files]
        if not texts and name in upstream:
            up, src = upstream[name]
            lines.append(f"The published crate has no license file; these are upstream's ({src}).")
            ud = os.path.join(HERE, "crates", up)
            texts = [(f, read(os.path.join(ud, f))) for f in sorted(os.listdir(ud))]
        if not texts:
            fallback.append(f"{name} {ver}")
            lic = p.get("license") or ""
            authors = ", ".join(a.split(" <")[0] for a in p.get("authors", [])) or f"the {name} authors"
            lines.append("The published crate has no license file: the standard text of its license,")
            lines.append("with the authors its Cargo.toml names.")
            if "MIT" in re.split(r"[ /()]+", lic):
                texts = [("MIT", f"Copyright (c) {authors}\n\n{MIT_TEXT}")]
            elif "Apache-2.0" in lic:
                texts = [("Apache-2.0", read(os.path.join(root, "LICENSE")))]
            else:
                die(f"{name} {ver}: no license file and no standard text for {lic!r}")
        if "MPL" in (p.get("license") or ""):
            lines.append("Used unmodified; its Source Code Form (MPL-2.0 section 3.2) is the crate")
            lines.append(f"source at https://crates.io/crates/{name}/{ver}.")
        o.entry(f"{name} {ver}", lines)
        for label, body in texts:
            o.text(label, body)
        if name == "wayland-protocols-plasma":
            has_plasma = True
            o.w("Note: droiduin-hub contains client code that wayland-scanner (wayland-backend)")
            o.w("generates from this crate's plasma-wayland-protocols/src/protocols/blur.xml")
            o.w("(org_kde_kwin_blur; SPDX-FileCopyrightText: 2015 Martin Gräßlin, 2015 Marco")
            o.w("Martin; SPDX-License-Identifier: LGPL-2.1-or-later), used by GPUI's Wayland")
            o.w("backend. The GNU Lesser General Public License, version 2.1, is in section 8.")
            o.w("The corresponding source is the crate above (crates.io) and plasma-wayland-")
            o.w("protocols (https://invent.kde.org/libraries/plasma-wayland-protocols); Droiduin's")
            o.w("complete source, from which droiduin-hub can be rebuilt with a modified copy, is")
            o.w("at https://github.com/allenguarnes/droiduin under the tag of this release.")
            o.w()

    # 4. Fonts
    o.section(4, "Fonts")
    o.w("The fonts in the framework's fonts directory are Android's (AOSP external/roboto-fonts,")
    o.w("frameworks/base data/fonts, external/google-fonts and external/noto-fonts at")
    o.w("android-15.0.0_r36; see NOTICE). Each font's copyright notice, from the font:")
    o.w()
    for n in sorted(os.listdir(fonts)):
        if n.endswith((".ttf", ".otf", ".ttc")):
            o.w(f"  {n}: {font_copyright(os.path.join(fonts, n)) or '(none in the font)'}")
    o.w()
    o.w("Their license files, as fetched with them (OFL-1.1 for Noto, Source Sans Pro, Cutive")
    o.w("Mono, Dancing Script and Carrois Gothic SC; Apache-2.0 for Roboto, Droid Sans Mono and")
    o.w("Coming Soon; the emoji font also under the Unicode license):")
    o.w()
    for n in sorted(os.listdir(fonts)):
        if n.startswith(("LICENSE", "NOTICE")):
            o.entry(n)
            o.text(n, read(os.path.join(fonts, n)))

    # 5. Hyphenation
    o.section(5, "Hyphenation patterns")
    o.w("Compiled from AOSP external/hyphenation-patterns (android-15.0.0_r36). Where a pattern")
    o.w("file offers a choice (MIT or LPPL), Droiduin uses it under the MIT license.")
    o.w()
    for n in sorted(os.listdir(hyphen)):
        if n.endswith(".lic.txt"):
            o.entry(n[: -len(".lic.txt")] + ".hyb")
            o.text(n, read(os.path.join(hyphen, n)))

    # 6. Other
    o.section(6, "Other code and data")
    o.entry(
        "Android Open Source Project",
        ["License: Apache-2.0", "Source: https://source.android.com (tag android-15.0.0_r36)"],
    )
    o.w("framework.jar, its optional libraries, framework-res.apk, the fonts.xml and parts of")
    o.w("the native code are derived from AOSP; NOTICE (section 1) lists the files.")
    o.w()
    o.text("Apache-2.0", read(os.path.join(root, "LICENSE")))
    others = [
        ("framework/src/android/text/format/TimeFormatter.java",
         "strftime (University of California, Berkeley), via AOSP TimeFormatter", r"^// Derived"),
        ("framework/src/droiduin/security/BcProvider.java",
         "Bouncy Castle (BcKeyStoreSpi, via AOSP external/bouncycastle)", r"^// Derived|^package "),
        ("crates/webview/src/cef/sys.rs",
         "Chromium Embedded Framework C API (bindings generated from its headers)", r"^//!|^$"),
    ]
    for path, title, stop in others:
        o.entry(title, [f"File: {path}"])
        o.text("notice", first_line_comment_block(os.path.join(root, path), stop))
    o.entry("XmlPull API", ["License: public domain", "Files: framework/src/org/xmlpull/v1/"])
    o.text("LICENSE", read(os.path.join(HERE, "extra", "xmlpull.txt")))
    o.entry(
        "Unicode CLDR and ICU data",
        ["License: Unicode-3.0",
         "Used: CLDR list, relative-time and number data and ICU time zone data in framework.jar"],
    )
    o.w("Under the Unicode License v3; its text is the first part of ICU's license in section 2.")
    o.w()
    o.entry(
        "Material Color Utilities and misaki",
        ["License: Apache-2.0 (full text in section 8)",
         "Source: https://github.com/material-foundation/material-color-utilities,",
         "        https://github.com/hexgrad/misaki"],
    )
    o.w("Ported code; NOTICE (section 1) lists the files.")
    o.w()

    # 7. JDK
    o.section(7, "Java runtime")
    o.w("The package bundles a Java runtime made with jlink from Eclipse Temurin 25")
    o.w("(https://adoptium.net), OpenJDK under the GNU General Public License, version 2, with")
    o.w("the Classpath Exception. Its license and the notices of the third-party code in it are")
    o.w("in the runtime's own legal/ directory (and its release file names the exact version);")
    o.w("the corresponding source is at https://github.com/adoptium/jdk25u under the tag of")
    o.w("that version.")

    # 8. Texts
    o.section(8, "License texts")
    o.entry("Apache License, Version 2.0")
    o.w(read(os.path.join(root, "LICENSE")).strip("\n"))
    o.w()
    if has_plasma:
        o.entry("GNU Lesser General Public License, version 2.1")
        o.w(read(os.path.join(HERE, "extra", "LGPL-2.1.txt")).strip("\n"))
        o.w()

    data = "".join(o.parts)
    tmp = output + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        f.write(data)
    os.replace(tmp, output)
    sys.stderr.write(
        f"third-party: {output}: {len(crates)} crates, {len(data)} bytes\n"
    )
    for c in fallback:
        sys.stderr.write(f"third-party: {c}: no license file; used the standard text\n")


main()
