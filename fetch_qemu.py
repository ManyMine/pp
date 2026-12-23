import io, os, shutil, subprocess, tempfile, urllib.request, zipfile
BASE = "https://packages.termux.dev/apt/termux-main/"
idx = urllib.request.urlopen(BASE + "dists/stable/main/binary-aarch64/Packages").read().decode()
pk = {}
for block in idx.split("\n\n"):
    d = dict(l.split(": ", 1) for l in block.splitlines() if ": " in l and l[0] != " ")
    if "Package" in d: pk[d["Package"]] = d
roots = [next(n for n in names if n in pk) for names in (
    ("qemu-system-x86-64-headless", "qemu-system-x86_64-headless"), ("qemu-system-aarch64-headless",), ("qemu-system-ppc-headless",),
    ("qemu-system-i386-headless",), ("qemu-system-arm-headless",), ("qemu-system-riscv64-headless",))]
todo, done, tmp = roots, set(), tempfile.mkdtemp()
while todo:
    n = todo.pop()
    if n in done or n not in pk: continue
    done.add(n)
    for dep in pk[n].get("Depends", "").split(","):
        if dep.strip(): todo.append(dep.split("|")[0].split("(")[0].strip())
    urllib.request.urlretrieve(BASE + pk[n]["Filename"], tmp + "/p.deb")
    subprocess.run(["dpkg-deb", "-x", tmp + "/p.deb", tmp + "/root"], check=True)
usr = tmp + "/root/data/data/com.termux/files/usr/"
os.makedirs("app/src/main/assets", exist_ok=True)
with zipfile.ZipFile("app/src/main/assets/qemu.zip", "w", zipfile.ZIP_DEFLATED) as z:
    for a in ("x86_64", "aarch64", "ppc", "i386", "arm", "riscv64"):
        z.write(usr + "bin/qemu-system-" + a, "bin/qemu-system-" + a)
    for sub in ("lib", "share/qemu"):
        for path, _, files in os.walk(usr + sub):
            for f in files:
                full = os.path.join(path, f)
                if sub == "lib" and ".so" not in f: continue
                if os.path.isfile(full):  # segue links simbólicos válidos
                    z.write(full, os.path.relpath(full, usr))
print(len(done), "pacotes incluídos")
