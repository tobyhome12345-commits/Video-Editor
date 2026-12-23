#!/usr/bin/env python3
"""Collects the licences of everything inside the stabiliser into app/src/main/assets, for the credits screen.

Run it after changing native/Cargo.toml: python3 tools/make_licences.py
"""
import hashlib, json, pathlib, shutil, subprocess

root = pathlib.Path(__file__).resolve().parent.parent
meta = json.loads(subprocess.check_output(
    ["cargo", "metadata", "--locked", "--format-version", "1", "--filter-platform", "aarch64-linux-android"], cwd=root / "native"))
nodes = {n["id"]: n for n in meta["resolve"]["nodes"]}
used, queue = set(), [meta["resolve"]["root"]]
while queue:  # only what ends up in the app, not tools used to build or test it
    at = queue.pop()
    if at in used: continue
    used.add(at)
    queue += [d["pkg"] for d in nodes[at]["deps"] if any(k["kind"] is None for k in d["dep_kinds"])]
texts, missing = {}, []
for p in sorted((p for p in meta["packages"] if p["id"] in used and p["id"] != meta["resolve"]["root"]), key=lambda p: p["name"]):
    label = f'{p["name"]} {p["version"]} ({p["license"] or "see its repository"})'
    folder = pathlib.Path(p["manifest_path"]).parent
    files = [f for f in sorted(folder.iterdir()) if f.is_file() and f.name.upper().startswith(("LICENSE", "LICENCE", "COPYING", "NOTICE", "UNLICENSE"))]
    if p["name"] == "gyroflow-core": continue  # its licence is the app's own, LICENSE
    if not files: missing.append(label + " " + (p["repository"] or ""))
    for f in files:
        text = f.read_text(errors="replace").replace("\r", "").strip()
        texts.setdefault(hashlib.sha256(" ".join(text.split()).encode()).hexdigest(), (text, []))[1].append(label)
out = root / "app/src/main/assets"
out.mkdir(parents=True, exist_ok=True)
apache = next(t for t, _ in texts.values() if "Apache License" in t and "APPENDIX" in t)
parts = ["=" * 40 + "\nPARTS MADE BY OTHERS\n" + "=" * 40,
         "AndroidX (including Media3 and Jetpack Compose), Kotlin, kotlinx.coroutines, Guava: Apache License 2.0\n\n" + apache]
parts += ["-" * 40 + "\n" + "\n".join(sorted(set(names))) + "\n\n" + text for text, names in sorted(texts.values(), key=lambda x: x[1][0])]
if missing: parts.append("-" * 40 + "\nThese name their licence but don't include its text:\n" + "\n".join(missing))
(out / "licences.txt").write_text("\n\n".join(parts) + "\n")
shutil.copy(root / "LICENSE", out / "LICENSE")
print(len(used) - 1, "packages,", len(texts), "different texts,", len(missing), "without a text,", (out / "licences.txt").stat().st_size, "bytes")
