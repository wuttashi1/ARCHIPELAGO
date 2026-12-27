"""Read-only inventory of full 26.2 chunks in an offline test dimension."""
import io, sys, pathlib, zlib, nbtlib
from collections import Counter
import numpy as np

def chunks(root):
    for path in root.glob('*.mca'):
        with path.open('rb') as f:
            entries=f.read(4096)
            for i in range(0,4096,4):
                offset=int.from_bytes(entries[i:i+3])
                if not offset:
                    continue
                f.seek(offset*4096)
                length=int.from_bytes(f.read(4))
                codec=f.read(1)
                raw=f.read(length-1)
                if codec==b'\x02':
                    raw=zlib.decompress(raw)
                else:
                    raise ValueError(codec)
                yield nbtlib.File.parse(io.BytesIO(raw))

def inventory(root):
    names=Counter()
    biomes=set()
    structures=set()
    total=0
    for data in chunks(root/'region'):
        if data['Status']!='minecraft:full':
            continue
        total+=1
        for key,value in data['structures']['starts'].items():
            if value.get('id')!='INVALID':
                structures.add(key)
        for section in data['sections']:
            biomes.update(map(str,section.get('biomes',{}).get('palette',[])))
            states=section.get('block_states')
            if not states:
                continue
            palette=[str(v['Name'])[10:] for v in states['palette']]
            if len(palette)==1:
                names[palette[0]]+=4096
                continue
            bits=max(4,(len(palette)-1).bit_length())
            a=np.asarray(states['data'],dtype=np.uint64)
            indices=((a[:,None]>>np.arange(0,bits*(64//bits),bits,dtype=np.uint64))&((1<<bits)-1)).ravel()[:4096]
            for k,n in enumerate(np.bincount(indices.astype(int))):
                names[palette[k]]+=int(n)
    entities=Counter(str(e['id']) for data in chunks(root/'entities') for e in data['Entities'])
    print(root,'chunks',total,'biomes',sorted(biomes),'structures',sorted(structures))
    print({k:names[k] for k in ('lava','bedrock','ancient_debris','nether_gold_ore','nether_quartz_ore','nether_wart','netherrack','soul_sand','basalt','obsidian','nether_portal','spawner')})
    print(entities)
if __name__=='__main__':
    for arg in sys.argv[1:]:
        inventory(pathlib.Path(arg))
