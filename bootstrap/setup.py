"""Run from the stopped server root. Never modifies an existing dimension."""
import argparse, hashlib, io, json, os, re, shutil, sqlite3, subprocess, sys
import tempfile, time, zipfile
from pathlib import Path
import javaproperties, nbtlib
from ruamel.yaml import YAML

HERE = Path(__file__).resolve().parent
INSTALLER = HERE/'Worldgen.jar'
CONFIG = Path('plugins/Archipelago')
Y = YAML()
Y.preserve_quotes = True

def check(ok, text):
    if not ok:
        raise ValueError(text)

def atomic(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as out:
        out.write(data)
        out.flush()
        os.fsync(out.fileno())
    os.replace(out.name, path)

def yaml_bytes(tree):
    text = io.StringIO()
    Y.dump(tree, text)
    return text.getvalue().encode()

def tree(path):
    return Y.load(path) or {} if path.exists() else {}

def backup(paths):
    dest = Path('arch-backups')/str(time.time_ns())
    dest.mkdir(parents=True)
    for n, src in enumerate(paths):
        if not src.exists():
            continue
        target = dest/(str(n)+'-'+src.name)
        if src.is_dir():
            shutil.copytree(src, target, symlinks=True)
        else:
            shutil.copy2(src, target)
        for f in (src.rglob('*') if src.is_dir() else [src]):
            if not f.is_file() or f.is_symlink():
                continue
            g = target/f.relative_to(src) if src.is_dir() else target
            def digest(p):
                with p.open('rb') as stream:
                    return hashlib.file_digest(stream, 'sha256').digest()
            check(digest(f)==digest(g), 'Backup verification failed '+str(g))
    print('Verified backup', dest.resolve())
    return dest

def inspect(worlds, ids, strict):
    seeds = set()
    settings = 0
    for root in worlds:
        if not root.exists():
            continue
        level = root/'level.dat'
        if level.exists():
            data = nbtlib.load(level)['Data']
            enabled = list(map(str, data['DataPacks']['Enabled']))
            print(level, 'Enabled', enabled)
            if strict:
                check(int(data['DataVersion'])==4903 and all(i in enabled for i in ids)
                      and [i for i in enabled if i in ids]==ids
                      and not set(ids).intersection(data['DataPacks']['Disabled']),
                      f'{level} incompatible or disabled datapacks')
        for file in root.rglob('world_gen_settings.dat'):
            gen = nbtlib.load(file)['data']
            seeds.add(int(gen['seed']))
            settings += 1
            print(file, 'seed', gen['seed'])
            for dim, name in [('overworld','overworld'),('the_nether','nether'),('the_end','end')]:
                d = gen['dimensions'].get('minecraft:'+dim,{})
                g = d.get('generator',{})
                print(dim, g.get('type'), g.get('settings'))
                if strict:
                    check(gen['generate_structures'] and g.get('type')=='minecraft:noise'
                          and g.get('settings')=='minecraft:'+name and d.get('type')=='minecraft:'+dim,
                          f'{file} incompatible {dim}')
        for region in root.rglob('region'):
            print(region, 'region files', len(list(region.glob('*.mca'))))
    if strict:
        check(len(seeds)==1 and settings>=2, 'Missing or inconsistent dimension settings')

def migrate(old):
    dest = CONFIG/'registry.db'
    check(not dest.exists(), 'Target registry exists')
    source = old/'registry.db'
    check(source.is_file(), 'Missing source registry')
    backup([old, CONFIG])
    with tempfile.TemporaryDirectory(dir=CONFIG) as temp:
        path = Path(temp)/'registry.db'
        with sqlite3.connect(source.as_uri()+'?mode=ro', uri=True) as db, sqlite3.connect(path) as out:
            db.backup(out)
            check(out.execute('pragma integrity_check').fetchone()==('ok',), 'Registry corrupt')
            check(out.execute('pragma user_version').fetchone()[0] in (1,2), 'Unknown schema')
            tables = {r[0] for r in out.execute("select name from sqlite_master where type='table'")}
            for name in ['binding','islands','requests','assets','descriptions','members','surveys','harbor','scan_jobs','scan_queue','tiles','realms']:
                if name in tables:
                    out.execute('create table history_'+name+' as select * from '+name)
                    out.execute('delete from '+name)
            if 'journeys' in tables:
                out.execute("update journeys set island=null,tracking=0")
            out.commit()
        db.close()
        out.close()
        os.replace(path,dest)

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('jar',type=Path)
    parser.add_argument('--world-container','--universe','-W',default='.')
    parser.add_argument('--world','--level-name','-w')
    parser.add_argument('--cache',type=Path,default=Path('arch-cache'))
    parser.add_argument('--import-profiles',type=Path)
    for k in ['offline','run','backup','inspect','repair']:
        parser.add_argument('--'+k, action='store_true')
    a = parser.parse_args()
    with zipfile.ZipFile(a.jar) as jar:
        versions=jar.read('META-INF/versions.list').decode()
        check('\t26.2\t' in versions or '*spigot-26.2-R' in versions, 'Expected Paper/Spigot 26.2')
    with zipfile.ZipFile(INSTALLER) as jar:
        raw = jar.read('worldgen.lock.json')
        lock = json.loads(raw)
    fingerprint = lock.pop('fingerprint')
    check(hashlib.sha256(json.dumps(lock,sort_keys=True).encode()).hexdigest()==fingerprint,'Lock mismatch')
    ids = ['file/'+e['file'] for e in lock['packs']]
    prop = Path('server.properties')
    config = CONFIG/'config.yml'
    bukkit = Path('bukkit.yml')
    cfg, bk = tree(config), tree(bukkit)
    props = javaproperties.PropertiesFile.loads(prop.read_text('utf8') if prop.exists() else '')
    name = a.world or props.get('level-name') or cfg.get('world',{}).get('name') or 'archipelago'
    check(re.fullmatch('[a-zA-Z0-9_-]{1,48}',name),'Invalid level-name')
    container = Path(a.world_container).resolve()
    worlds = [container/(name+s) for s in ('','_nether','_the_end')]
    w = worlds[0]
    print('cwd',Path.cwd(),'world',w,'lock',fingerprint,flush=True)
    paths = [prop,bukkit,CONFIG,Path('spigot.yml'),Path('config'),*worlds]
    marker = w/'.arch-profile'
    existing = any((root/'level.dat').exists() or any((root/k).exists() for k in
        ('region','entities','dimensions','DIM-1','DIM1','data','players','session.lock')) or
        any(root.rglob('*.mca')) for root in worlds)
    locks=[]
    for root in worlds:
        lockfile=root/'session.lock'
        if lockfile.exists() and not a.inspect:
            stream=lockfile.open('r+b')
            if os.name=='nt':
                import msvcrt
                msvcrt.locking(stream.fileno(),msvcrt.LK_NBLCK,1)
            else:
                import fcntl
                fcntl.lockf(stream,fcntl.LOCK_EX|fcntl.LOCK_NB)
            locks.append(stream)
    if a.inspect or a.backup:
        if a.backup:
            check(not a.inspect, 'Use --backup separately from --inspect')
            backup(paths)
        inspect(worlds,ids,False)
        return
    if not existing:
        for folder in worlds:
            if folder.exists():
                for child in folder.iterdir():
                    check(folder==w and (child.name in ('datapacks','.arch-profile','.arch-ocean') or child.name.endswith('.tmp')),
                          'Unknown existing world content '+str(child))
    if existing:
        check((CONFIG/'worldgen.lock.json').is_file() and (CONFIG/'worldgen.lock.json').read_bytes()==raw, 'Installed worldgen.lock.json differs')
        check(marker.exists() and marker.read_text().strip()==fingerprint and (w/'level.dat').exists(),
              'Existing/partial or legacy save. Use --backup and a separate installation.')
        check((CONFIG/'registry.db').exists(), 'Missing bound registry')
        inspect(worlds,ids,True)
    elif (CONFIG/'registry.db').exists():
        with sqlite3.connect((CONFIG/'registry.db').resolve().as_uri()+'?mode=ro',uri=True) as db:
            check(not db.execute('select * from binding').fetchone(),'Legacy registry. Use --import-profiles in a new directory.')
    plugins=list(Path('plugins').glob('*.jar'))
    arch=[]
    for f in plugins:
        with zipfile.ZipFile(f) as z:
            if 'arch/server/Archipelago.class' in z.namelist():
                check(z.read('worldgen.lock.json')==raw,'Plugin lock mismatch')
                arch.append(f)
    check(len(arch)==1,'Install exactly one matching Archipelago plugin in plugins/')
    for mods in Path('mods').glob('*.jar'):
        check(not re.search('tectonic|geophilic|structory|diabolical',mods.name,re.I),'Duplicate mod '+str(mods))
    legacy_pack = 'diabolical-islands-26.2.zip'
    check(not (w/'datapacks'/legacy_pack).exists(), 'Vanilla Nether requires moving '+legacy_pack+' outside datapacks')
    for f in (w/'datapacks').glob('*'):
        if 'file/'+f.name in ids or f.name.endswith('.tmp'):
            continue
        names = zipfile.ZipFile(f).namelist() if f.suffix=='.zip' else [k.as_posix() for k in f.rglob('*')]
        check(not any(re.search(r'/((worldgen|dimension|dimension_type)/|tags/worldgen/)',n) for n in names),
              'Unverified worldgen '+str(f))
    for key in ('initial-enabled-packs','initial-disabled-packs'):
        enabled = key=='initial-enabled-packs'
        original = props.get(key,'vanilla' if enabled else '').split(',')
        other = [v.strip() for v in original if v.strip() and v.strip() not in ids and v.strip() != 'file/'+legacy_pack]
        if enabled and 'vanilla' not in other:
            other.insert(0,'vanilla')
        if not enabled:
            other = [v for v in other if v != 'vanilla']
        # Server-only data, with the ocean overlay above the base Structory pack.
        extra = ['file/'+f for f in ('archipelago-dnt.zip', 'archipelago-structory-ocean.zip')
                 if (w/'datapacks'/f).is_file()]
        other = [v for v in other if v not in extra]
        props[key] = ','.join(other + (ids + extra if enabled else []))
    for key,val in {'level-name':name,'level-type':'minecraft:normal','generate-structures':'true','enable-nether':'true','allow-nether':'true'}.items():
        props[key]=val
    rewrite_bukkit = False
    if (bk.get('settings') or {}).get('allow-nether') is False:
        bk['settings']['allow-nether']=True
        rewrite_bukkit=True
    for key in (name,name+'_nether'):
        entry = (bk.get('worlds') or {}).get(key) or {}
        if str(entry.get('generator','')).lower()=='archipelago':
            del entry['generator']
            rewrite_bukkit=True
        check(not entry.get('generator') and not entry.get('biome-provider'),'Conflicting generator '+key)
    with zipfile.ZipFile(arch[0]) as z:
        defaults=Y.load(z.read('config.yml').decode())
    def merge(current, missing):
        for k,v in missing.items():
            if k not in current:
                current[k]=v
            elif isinstance(v,dict):
                merge(current[k],v)
    merge(cfg,defaults)
    cfg['protection']['water-buffer']=300
    cfg['transfer']['ring-clearance']=max(640,cfg['transfer'].get('ring-clearance',640))
    cfg.setdefault('world',{})['name']=name
    cfg.setdefault('generation',{}).update({'mode':'datapack','auto-setup':True,'require-all-packs':True,'auto-update':False})
    cfg['generation']['nether']['profile']='vanilla'
    out={prop:props.dumps().encode(),config:yaml_bytes(cfg),CONFIG/'worldgen.lock.json':raw}
    if not existing and not cfg.get("transfer",{}).get("natural-claims",False):
        with zipfile.ZipFile(arch[0]) as z:
            # Internal class names change when the distribution is obfuscated.
            check("trial-keys.txt" in z.namelist() and "archipelago.transfer.trusted" in z.read("plugin.yml").decode(),
                  "Install the matching ocean plugin")
        out[w/'.arch-ocean']=b''
        props['spawn-protection']='0'
        out[prop]=props.dumps().encode()
    if rewrite_bukkit:
        out[bukkit]=yaml_bytes(bk)
    if prop.exists() and dict(javaproperties.PropertiesFile.loads(prop.read_text('utf8')))==dict(props):
        del out[prop]
    if config.exists() and tree(config)==cfg:
        del out[config]
    changed={p:b for p,b in out.items() if not p.exists() or p.read_bytes()!=b}
    if changed or not marker.exists() or a.repair:
        backup(paths)
    if a.import_profiles:
        check(not existing, 'Import requires new world')
        CONFIG.mkdir(exist_ok=True)
        migrate(a.import_profiles.resolve())
    subprocess.run(['java','-jar',INSTALLER,'verify' if existing and not a.repair else 'install',
                    w,a.cache,str(a.offline)],check=True)
    for path,b in changed.items():
        atomic(path,b)
    for stream in locks:
        stream.close()
    if a.run:
        cmd=['java','-jar',str(a.jar),'--universe',str(container),'--world',name,'nogui']
        if os.name=='nt':
            sys.exit(subprocess.call(cmd))
        os.execvp('java',cmd)

if __name__=='__main__':
    try:
        main()
    except Exception as exc:
        sys.exit('ARCH startup blocked: '+str(exc))
