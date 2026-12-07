# -*- coding: utf-8 -*-
import os, struct, zlib

W = H = 64
px = [[(0, 0, 0, 0) for _ in range(W)] for _ in range(H)]

INK = (58, 38, 22, 255)
COVER = (126, 78, 44, 255)
COVER_DARK = (92, 54, 30, 255)
PAGES = (242, 226, 196, 255)
PAGE_LINE = (204, 182, 146, 255)
BUBBLE = (252, 246, 230, 255)
TEAL = (46, 190, 172, 255)
TEAL_DARK = (26, 120, 110, 255)

def put(x, y, c):
    if 0 <= x < W and 0 <= y < H:
        px[y][x] = c

def rect(x0, y0, x1, y1, c):
    for y in range(y0, y1 + 1):
        for x in range(x0, x1 + 1):
            put(x, y, c)

# book
rect(4, 22, 43, 59, INK)
rect(6, 24, 42, 58, COVER)
rect(6, 24, 11, 58, COVER_DARK)
rect(36, 24, 42, 58, PAGES)
for y in (30, 38, 46, 54):
    for x in range(36, 43):
        put(x, y, PAGE_LINE)
rect(24, 22, 27, 38, TEAL_DARK)
rect(24, 22, 25, 36, TEAL)

# bubble
rect(32, 4, 61, 25, INK)
rect(34, 6, 59, 23, BUBBLE)
for (x, y) in ((32, 4), (61, 4), (32, 25), (61, 25)):
    put(x, y, (0, 0, 0, 0))
for (x, y) in ((40, 25), (41, 25), (42, 25), (40, 26), (41, 26), (41, 27)):
    put(x, y, INK)

# 译 (14x14)
YI = [
    "0100011111110" + "0",
    "0110011111110" + "0",
    "0011001100011" + "0",
    "0000000111100" + "0",
    "0000000111100" + "0",
    "1110111101111" + "1",
    "0010110011000" + "0",
    "0010011111110" + "0",
    "0010011111110" + "0",
    "0010000011000" + "0",
    "0010011111111" + "1",
    "0011100001100" + "0",
    "0011000001100" + "0",
    "0010000001100" + "0",
]
for j, row in enumerate(YI):
    for i, ch in enumerate(row[:14]):
        if ch == "1":
            put(39 + i, 7 + j, INK)

def png_bytes(matrix, scale):
    w = len(matrix[0]) * scale
    h = len(matrix) * scale
    raw = bytearray()
    for y in range(h):
        raw.append(0)
        row = matrix[y // scale]
        for x in range(w):
            raw.extend(row[x // scale])
    def chunk(tag, data):
        c = struct.pack(">I", len(data)) + tag + data
        c += struct.pack(">I", zlib.crc32(tag + data) & 0xffffffff)
        return c
    out = b"\x89PNG\r\n\x1a\n"
    out += chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0))
    out += chunk(b"IDAT", zlib.compress(bytes(raw), 9))
    out += chunk(b"IEND", b"")
    return out

root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
res = os.path.join(root, "mod", "resources", "assets", "lingua-franca")
os.makedirs(res, exist_ok=True)
open(os.path.join(res, "icon.png"), "wb").write(png_bytes(px, 2))
dist = os.path.join(root, "dist")
os.makedirs(dist, exist_ok=True)
open(os.path.join(dist, "icon.png"), "wb").write(png_bytes(px, 4))
print("icon written")
