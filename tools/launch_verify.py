# -*- coding: utf-8 -*-
"""Launch the real (version-isolated) instance with the mod self-test enabled."""
import json, os, shutil, subprocess, sys, time, zipfile

ROOT = r"D:\klpqdq\.minecraft"
VER = "fabric-loader-0.20.1-26.3"
GAMEDIR = os.path.join(ROOT, "versions", VER, "game")
JAVA = r"C:\Program Files\Zulu\zulu-26\bin\java.exe"
LOG = os.path.join(GAMEDIR, "logs", "latest.log")


def load(name):
    with open(os.path.join(ROOT, "versions", name, name + ".json"), encoding="utf-8") as f:
        return json.load(f)


child = load(VER)
parent = load(child["inheritsFrom"])
libs = list(child.get("libraries") or []) + list(parent.get("libraries") or [])


def maven_path(name):
    p = name.split(":")
    g, a, v = p[0], p[1], p[2]
    c = p[3] if len(p) > 3 else None
    fn = a + "-" + v + ("-" + c if c else "") + ".jar"
    return os.path.join(ROOT, "libraries", *g.split("."), a, v, fn)


natives = os.path.join(ROOT, "natives-verify")
shutil.rmtree(natives, ignore_errors=True)
for sub in ("java", "lwjgl", "netty", "jna"):
    os.makedirs(os.path.join(natives, sub), exist_ok=True)

cp, seen, missing = [], set(), []
for lib in libs:
    name = lib.get("name")
    if not name:
        continue
    key = ":".join(name.split(":")[:4])
    if key in seen:
        continue
    seen.add(key)
    path = maven_path(name)
    if not os.path.exists(path):
        missing.append(name)
        continue
    cp.append(path)
    if "natives-windows" in name and "arm64" not in name:
        sub = "lwjgl" if "lwjgl" in name else ("netty" if "netty" in name else ("jna" if "jna" in name else "java"))
        with zipfile.ZipFile(path) as z:
            for n in z.namelist():
                if n.endswith((".dll", ".so", ".dylib")):
                    with open(os.path.join(natives, sub, os.path.basename(n)), "wb") as out:
                        out.write(z.read(n))

client_jar = os.path.join(ROOT, "versions", "26.3", "26.3.jar")
cp = [client_jar] + [p for p in cp if p != client_jar]


def allowed(rules):
    if not rules:
        return True
    allow = False
    for r in rules:
        o = r.get("os") or {}
        ok = not ("name" in o and o["name"] != "windows") and not ("arch" in o and o["arch"] != "x86_64")
        if ok:
            allow = r.get("action") == "allow"
    return allow


jvm = []
for arg in parent.get("arguments", {}).get("jvm", []):
    if isinstance(arg, str):
        jvm.append(arg)
    elif isinstance(arg, dict) and allowed(arg.get("rules")):
        v = arg.get("value")
        jvm.extend(v if isinstance(v, list) else [v])

repl = {"natives_directory": natives, "launcher_name": "dsh", "launcher_version": "1",
        "classpath": ";".join(cp), "classpath_separator": ";"}
for k, v in repl.items():
    jvm = [a.replace("${" + k + "}", v) for a in jvm]
jvm += ["-Xmx3G", "-Dfile.encoding=UTF-8", "-Dmzkf.selftest=1"]

if os.path.exists(LOG):
    try:
        shutil.copy2(LOG, LOG + ".before-verify")
        os.remove(LOG)
    except OSError:
        pass

cmd = [JAVA] + jvm + [child["mainClass"],
       "--username", "TestPlayer", "--version", VER, "--gameDir", GAMEDIR,
       "--assetsDir", os.path.join(ROOT, "assets"), "--assetIndex", "34",
       "--uuid", "00000000000000000000000000000001", "--accessToken", "0",
       "--userType", "legacy", "--versionType", "release",
       "--width", "480", "--height", "320"]

out = open(os.path.join(ROOT, "verify.log"), "wb")
proc = subprocess.Popen(cmd, cwd=GAMEDIR, stdout=out, stderr=subprocess.STDOUT)
print("pid", proc.pid, "missing", len(missing))

deadline = time.time() + 160
state = "timeout"
while time.time() < deadline:
    if proc.poll() is not None:
        state = "exited %s" % proc.returncode
        break
    if os.path.exists(LOG):
        text = open(LOG, encoding="utf-8", errors="replace").read()
        if "selftest result" in text:
            state = "selftest-done"
            time.sleep(3)
            break
        if "mzkf" in text and "ready:" in text and "backend=none" in text:
            state = "no-backend"
            break
    time.sleep(2)

try:
    proc.terminate()
    proc.wait(timeout=20)
except Exception:
    proc.kill()
out.close()
print("state:", state)

text = open(LOG, encoding="utf-8", errors="replace").read() if os.path.exists(LOG) else ""
for line in text.splitlines():
    if "mzkf" in line.lower() or "deepseek" in line.lower():
        print(line[:240])
