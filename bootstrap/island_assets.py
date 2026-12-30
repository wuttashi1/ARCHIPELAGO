"""Build passive server data from two locally installed, pinned mod archives."""
import hashlib
import io
import json
from pathlib import Path
import re
import sys
import zipfile

SOURCES = {
    "dungeons-and-taverns-5.3.2.jar":
        "7a1abeacfd6b973d9753928889d765e4002a086f4cb23756d8586e7d347d4bba",
    "dungeons-and-taverns-ancient-city-overhaul-3.4.jar":
        "cb9ab36725edbedcd9b8c250be6fd4215f27821561bc86b0c7c77ffbd95a18b9",
}
KINDS = {"loot_table", "trial_spawner", "predicate", "enchantment", "item_modifier"}


def extract(data, files):
    with zipfile.ZipFile(io.BytesIO(data)) as archive:
        for name in archive.namelist():
            if not name.startswith("data/") or not name.endswith(".json") or name.count("/") < 3:
                continue
            namespace, kind, group = name.split("/")[1:4]
            tag = kind == "tags" and group not in {"worldgen", "function", "villager_trade"}
            if not ((namespace == "nova_structures" and (kind in KINDS or tag))
                    or (namespace == "minecraft" and kind == "loot_table")):
                continue
            text = archive.read(name).decode("utf-8-sig")
            if "run_function" in text and kind == "enchantment":
                rule = json.loads(text)
                rule["effects"] = {k: v for k, v in rule.get("effects", {}).items()
                                   if "run_function" not in str(v)}
                text = json.dumps(rule)
            if re.search("run_command|click_event|minecraft:command_block|run_function", text):
                raise ValueError(f"Active content in {name}")
            files[name] = text


def build(mods, target):
    files = {}
    for filename, digest in SOURCES.items():
        data = (mods / filename).read_bytes()
        if hashlib.sha256(data).hexdigest() != digest:
            raise SystemExit(f"Unsupported pack {filename}")
        extract(data, files)
    # Both quests depend on functions or worldgen that are not installed.
    for key in ("predicate/quest/in_taverns", "loot_table/villagers/tavern_quest"):
        files.pop(f"data/nova_structures/{key}.json")
    meta = {"pack": {"description": "Archipelago | loot and spawners",
                     "min_format": [107, 1], "max_format": [107, 1]}}
    with zipfile.ZipFile(target, "x", zipfile.ZIP_DEFLATED) as out:
        out.writestr(zipfile.ZipInfo("pack.mcmeta"), json.dumps(meta))
        for name, text in sorted(files.items()):
            out.writestr(zipfile.ZipInfo(name), text, compress_type=zipfile.ZIP_DEFLATED)
    print(f"{len(files)} entries in {target}")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        raise SystemExit("python island_assets.py <mods> <output.zip>")
    build(Path(sys.argv[1]), Path(sys.argv[2]))
