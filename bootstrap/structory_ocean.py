"""Build the ocean-server overlay from a locally owned, pinned Structory ZIP.

Old hanging entities have absolute author-world coordinates. Omit those only
from the server's background templates. SAVE4 imports finished decorations
with their own relocated anchors. The client pack stays unchanged.
"""
import gzip
import hashlib
import io
import json
from pathlib import Path
import sys
import zipfile

import nbtlib


def build(source, target):
    digest = ("ac7d415d2000b531b82f3dc15eec598e13756f8c7d4de02bda02d40c85ef86e4"
              "5da0f39a64500ad76952b20333e0d34765c99e3e23c172f089385bd206843fa6")
    data = source.read_bytes()
    if hashlib.sha512(data).hexdigest() != digest:
        raise SystemExit("Unsupported Structory version")
    changed = {}
    with zipfile.ZipFile(io.BytesIO(data)) as archive:
        for name in archive.namelist():
            if not name.startswith("data/structory/structure/") or not name.endswith(".nbt"):
                continue
            raw = gzip.decompress(archive.read(name))
            if b"TileX" not in raw:
                continue
            root = nbtlib.File.parse(io.BytesIO(raw))
            entities = root["entities"]
            stale = [i for i, entry in enumerate(entities)
                     if "TileX" in entry["nbt"] and entry["nbt"].get("id") in
                     {"minecraft:item_frame", "minecraft:glow_item_frame", "minecraft:painting"}]
            if not stale:
                continue
            for i in reversed(stale):
                del entities[i]
            buf = io.BytesIO()
            root.write(buf)
            changed[name] = gzip.compress(buf.getvalue(), mtime=0)
    if not changed:
        raise SystemExit("No legacy anchors found")
    pack = {"description": "Archipelago | Structory ocean compatibility",
            "min_format": [107, 1], "max_format": [107, 1]}
    with zipfile.ZipFile(target, "x") as archive:
        archive.writestr(zipfile.ZipInfo("pack.mcmeta"), json.dumps({"pack": pack}))
        for name, payload in sorted(changed.items()):
            archive.writestr(zipfile.ZipInfo(name), payload)
    print("Adapted templates", len(changed))


if __name__ == "__main__":
    if len(sys.argv) != 3:
        raise SystemExit("python structory_ocean.py <structory.zip> <output.zip>")
    build(Path(sys.argv[1]), Path(sys.argv[2]))
