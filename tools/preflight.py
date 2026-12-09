#!/usr/bin/env python3
"""Checks the project is ready to turn into a jar: metadata, icon, required files. Run: python3 tools/preflight.py"""
import json, os, re, struct, sys

root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
problems = []

def need(path):
    if not os.path.exists(os.path.join(root, path)):
        problems.append(f"missing file: {path}")
        return False
    return True

for f in ["build.gradle", "settings.gradle", "gradle.properties", "LICENSE", "README.md", "SETUP.md", "FIRST_TEST.md",
          "HOW_TO_MAKE_THE_JAR.md", "build-jar.bat", "build-jar.sh", ".github/workflows/build.yml",
          "src/main/resources/fabric.mod.json", "src/main/resources/assets/botbrain/icon.png", "docs/thumbnail.png",
          "src/main/java/dev/mcbot/BotBrain.java", "brain/wrangler.toml", "brain/src/index.js"]:
    need(f)

props = {}
if need("gradle.properties"):
    for line in open(os.path.join(root, "gradle.properties"), encoding="utf-8"):
        line = line.strip()
        if line and not line.startswith("#") and "=" in line:
            k, v = line.split("=", 1)
            props[k.strip()] = v.strip()
    for k in ["minecraft_version", "loader_version", "loom_version", "fabric_version", "mod_version", "maven_group", "archives_base_name"]:
        if not props.get(k):
            problems.append(f"gradle.properties is missing {k}")

meta = None
mod_json = os.path.join(root, "src/main/resources/fabric.mod.json")
if os.path.exists(mod_json):
    text = open(mod_json, encoding="utf-8").read()
    # do what Gradle's processResources does, then make sure it is still valid JSON
    subs = {"version": props.get("mod_version", ""), "minecraft_version": props.get("minecraft_version", ""),
            "loader_version": props.get("loader_version", "")}
    for k, v in subs.items():
        text = text.replace("${" + k + "}", v)
    if "${" in text:
        problems.append("fabric.mod.json has an unknown ${placeholder}")
    try:
        meta = json.loads(text)
    except ValueError as e:
        problems.append(f"fabric.mod.json is not valid JSON after substitution: {e}")

if meta:
    for k in ["id", "version", "name", "description", "license", "icon", "entrypoints", "depends"]:
        if not meta.get(k):
            problems.append(f"fabric.mod.json is missing '{k}'")
    if not re.fullmatch(r"[a-z][a-z0-9_]{1,63}", str(meta.get("id", ""))):
        problems.append("mod id must be lowercase letters, digits and underscores")
    if "fabric-api" not in meta.get("depends", {}):
        problems.append("fabric.mod.json should depend on fabric-api")
    if len(str(meta.get("description", ""))) < 20:
        problems.append("the description is too short")
    icon = meta.get("icon")
    if isinstance(icon, str):
        path = os.path.join(root, "src/main/resources", icon)
        if not os.path.exists(path):
            problems.append(f"icon file not found: {icon}")
        else:
            data = open(path, "rb").read()
            if data[:8] != b"\x89PNG\r\n\x1a\n":
                problems.append("icon is not a PNG")
            else:
                w, h = struct.unpack(">II", data[16:24])
                if (w, h) != (128, 128):
                    problems.append(f"icon should be 128x128, found {w}x{h}")
    for cls in meta.get("entrypoints", {}).get("main", []):
        if not os.path.exists(os.path.join(root, "src/main/java", cls.replace(".", "/") + ".java")):
            problems.append(f"entrypoint class not found: {cls}")

# every Java file declares the right package
java_dir = os.path.join(root, "src/main/java/dev/mcbot")
count = 0
if os.path.isdir(java_dir):
    for name in sorted(os.listdir(java_dir)):
        if name.endswith(".java"):
            count += 1
            if "package dev.mcbot;" not in open(os.path.join(java_dir, name), encoding="utf-8").read():
                problems.append(f"{name} is missing 'package dev.mcbot;'")
if count == 0:
    problems.append("no Java sources found")

# stray files that should not be shipped
for name in os.listdir(root):
    if re.fullmatch(r"javac.*\.args", name) or name.endswith((".class", ".log")):
        problems.append(f"stray file in project root: {name}")

if problems:
    print("PREFLIGHT FAILED:")
    for p in problems:
        print("  -", p)
    sys.exit(1)
print(f"PREFLIGHT OK: {meta['name']} {props['mod_version']} for Minecraft {props['minecraft_version']}, {count} Java files, icon 128x128")
