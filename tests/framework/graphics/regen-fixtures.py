#!/usr/bin/env python3
"""Regenerates display-p3.png: an 8x8 opaque PNG of the single color (200, 100, 50) in
Display P3, tagged with a minimal ICC v4 Display P3 profile (an iCCP chunk; sRGB curve,
D50-adapted P3 primaries). GraphicsApiTest decodes it to check that pixels keep the
embedded space as AOSP's decoders do, and are converted to sRGB when read or drawn.
Standard library only."""
import os
import struct
import zlib

COLOR = (200, 100, 50)


def s15(v):
    return struct.pack(">i", round(v * 65536))


def xyz(x, y, z):
    return b"XYZ " + bytes(4) + s15(x) + s15(y) + s15(z)


def para_srgb():
    # Function type 3: Y = (aX + b)^g for X >= d, else cX.
    g, a, b, c, d = 2.4, 1 / 1.055, 0.055 / 1.055, 1 / 12.92, 0.04045
    return b"para" + bytes(4) + struct.pack(">H", 3) + bytes(2) + b"".join(
        s15(v) for v in (g, a, b, c, d))


def mluc(text):
    s = text.encode("utf-16-be")
    return (b"mluc" + bytes(4) + struct.pack(">II", 1, 12) + b"enUS"
            + struct.pack(">II", len(s), 28) + s)


def profile():
    trc = para_srgb()
    tags = [
        (b"desc", mluc("Display P3")),
        (b"cprt", mluc("No copyright, use freely")),
        (b"wtpt", xyz(0.964203, 1.0, 0.824905)),
        # Display P3's primaries adapted to D50 (Bradford), as Apple's profile has them.
        (b"rXYZ", xyz(0.515102, 0.241196, -0.001053)),
        (b"gXYZ", xyz(0.291965, 0.692245, 0.041885)),
        (b"bXYZ", xyz(0.157153, 0.066561, 0.784073)),
        (b"rTRC", trc),
        (b"gTRC", trc),
        (b"bTRC", trc),
    ]
    table = struct.pack(">I", len(tags))
    data = b""
    offset = 128 + 4 + 12 * len(tags)
    for sig, body in tags:
        body += bytes(-len(body) % 4)
        table += sig + struct.pack(">II", offset + len(data), len(body))
        data += body
    size = 128 + len(table) + len(data)
    header = (struct.pack(">I", size) + bytes(4) + bytes([4, 0x30, 0, 0]) + b"mntr" + b"RGB "
              + b"XYZ " + bytes(12) + b"acsp" + bytes(4) + bytes(4) + bytes(4) + bytes(4)
              + bytes(8) + struct.pack(">I", 0) + s15(0.9642) + s15(1.0) + s15(0.8249)
              + bytes(4) + bytes(16) + bytes(28))
    assert len(header) == 128
    return header + table + data


def chunk(kind, body):
    return (struct.pack(">I", len(body)) + kind + body
            + struct.pack(">I", zlib.crc32(kind + body) & 0xFFFFFFFF))


def png(w, h):
    raw = b"".join(b"\0" + bytes(COLOR) * w for _ in range(h))
    return (b"\x89PNG\r\n\x1a\n"
            + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0))
            + chunk(b"iCCP", b"Display P3\0\0" + zlib.compress(profile(), 9))
            + chunk(b"IDAT", zlib.compress(raw, 9))
            + chunk(b"IEND", b""))


out = os.path.join(os.path.dirname(os.path.abspath(__file__)), "display-p3.png")
with open(out, "wb") as f:
    f.write(png(8, 8))
print(out, os.path.getsize(out), "bytes")
