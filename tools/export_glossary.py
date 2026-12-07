# -*- coding: utf-8 -*-
"""把服务器缓存导出成可携带的词表包。"""
import io, os, re

GAME = r"D:\klpqdq\.minecraft\versions\fabric-loader-0.20.1-26.3\game"
src = os.path.join(GAME, "config", "cache", "translations-server-play.originrealms.com.tsv")
out_dir = r"C:\Users\54428\Desktop\mzkf\dist"
os.makedirs(out_dir, exist_ok=True)
out = os.path.join(out_dir, "lingua-franca-glossary.tsv")

rows = []
seen = set()
for line in io.open(src, encoding="utf-8", errors="replace"):
    parts = line.rstrip("\n").split("\t")
    if len(parts) < 2:
        continue
    en, zh = parts[0].strip(), parts[1].strip()
    if not en or not zh or en.startswith("out:"):
        continue
    if len(en) < 2 or len(en) > 120 or "\t" in en or "\t" in zh:
        continue
    key = en.lower()
    if key in seen:
        continue
    seen.add(key)
    rows.append((en, zh))

rows.sort(key=lambda r: r[0].lower())
with io.open(out, "w", encoding="utf-8", newline="\n") as f:
    f.write("# Lingua Franca 词表包：来自本机缓存的服务器文本，可直接分享\n")
    for en, zh in rows:
        f.write("%s\t%s\tserver\n" % (en, zh))

# 同时装进当前游戏配置，让它们立刻变成“词表命中”
cfg = os.path.join(GAME, "config", "lingua-franca-glossary.tsv")
with io.open(cfg, "w", encoding="utf-8", newline="\n") as f:
    f.write("# Lingua Franca 词表（自动导出，可继续手工追加）\n")
    for en, zh in rows:
        f.write("%s\t%s\n" % (en, zh))

print("exported", len(rows), "entries ->", out)
print("installed ->", cfg)
