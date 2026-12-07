# -*- coding: utf-8 -*-
"""把给定的图做成透明背景的模组图标。"""
import os
from collections import deque
from PIL import Image

SRC = r"C:\Users\54428\.dsh\attachments\v1\objects\77\7710b216d4af99060523b2c3c193019e41a3cbafa440822ee358859e6b8b14e9"
ROOT = r"C:\Users\54428\Desktop\mzkf"

img = Image.open(SRC).convert("RGBA")
w, h = img.size
px = img.load()


def light(p):
    r, g, b, a = p
    return min(r, g, b) > 195 and (max(r, g, b) - min(r, g, b)) < 45


visited = bytearray(w * h)
q = deque()
for x in range(w):
    for y in (0, h - 1):
        if light(px[x, y]) and not visited[y * w + x]:
            visited[y * w + x] = 1
            q.append((x, y))
for y in range(h):
    for x in (0, w - 1):
        if light(px[x, y]) and not visited[y * w + x]:
            visited[y * w + x] = 1
            q.append((x, y))

while q:
    x, y = q.popleft()
    for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
        nx, ny = x + dx, y + dy
        if 0 <= nx < w and 0 <= ny < h and not visited[ny * w + nx] and light(px[nx, ny]):
            visited[ny * w + nx] = 1
            q.append((nx, ny))

out = Image.new("RGBA", (w, h))
op = out.load()
for y in range(h):
    for x in range(w):
        if visited[y * w + x]:
            op[x, y] = (0, 0, 0, 0)
            continue
        r, g, b, a = px[x, y]
        lo, hi = min(r, g, b), max(r, g, b)
        # 封闭在图案内部的棋格背景：235~249 的中性灰白，纯白气泡内部是 250+
        if 232 <= lo <= 249 and (hi - lo) <= 10:
            op[x, y] = (0, 0, 0, 0)
        else:
            op[x, y] = (r, g, b, 255)

bbox = out.getbbox()
out = out.crop(bbox)
side = max(out.size)
pad = int(side * 0.06)
canvas = Image.new("RGBA", (side + pad * 2, side + pad * 2), (0, 0, 0, 0))
canvas.paste(out, ((canvas.width - out.width) // 2, (canvas.height - out.height) // 2), out)

big = canvas.resize((512, 512), Image.LANCZOS)
small = canvas.resize((128, 128), Image.LANCZOS)

res = os.path.join(ROOT, "mod", "resources", "assets", "lingua-franca")
os.makedirs(res, exist_ok=True)
small.save(os.path.join(res, "icon.png"))
dist = os.path.join(ROOT, "dist")
os.makedirs(dist, exist_ok=True)
big.save(os.path.join(dist, "icon.png"))
print("saved")
