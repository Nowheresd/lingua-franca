# -*- coding: utf-8 -*-
from PIL import Image

p = r"C:\Users\54428\Desktop\mzkf\dist\icon.png"
img = Image.open(p).convert("RGBA")
w, h = img.size
px = img.load()

# 去掉贴着透明区域的浅色描边（抗锯齿残留）
remove = []
for y in range(h):
    for x in range(w):
        r, g, b, a = px[x, y]
        if a == 0:
            continue
        lo, hi = min(r, g, b), max(r, g, b)
        if lo < 200 or (hi - lo) > 25:
            continue
        for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            nx, ny = x + dx, y + dy
            if 0 <= nx < w and 0 <= ny < h and px[nx, ny][3] == 0:
                remove.append((x, y))
                break

for x, y in remove:
    px[x, y] = (0, 0, 0, 0)

img.save(p)
small = img.resize((128, 128), Image.LANCZOS)
small.save(r"C:\Users\54428\Desktop\mzkf\mod\resources\assets\lingua-franca\icon.png")
print("trimmed", len(remove))
