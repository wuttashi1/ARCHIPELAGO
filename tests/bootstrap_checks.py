"""Integration checks with an actual server bundle, plugin and verified offline cache."""
from pathlib import Path
import tempfile, subprocess, sys, shutil, sqlite3, zipfile
import nbtlib
base=Path(__file__).resolve().parents[1]
server,cache,old,save=[Path(p).resolve() for p in sys.argv[1:]]
setup=base/'bootstrap/setup.py'
plugin=next((base/'dist').glob('*Paper*.jar'))

def run(*options,ok=True,jar=server,source=cache):
    result=subprocess.run([sys.executable,setup,jar,'--cache',source,'--offline',*options],
                          cwd=root,capture_output=True,text=True,errors='replace')
    if ok!=(result.returncode==0):
        raise AssertionError((result.stdout,result.stderr))
    print('PASS',options,('ready' if ok else result.stderr.splitlines()[-1])[:180])

with tempfile.TemporaryDirectory() as td:
    root=Path(td)
    (root/'plugins').mkdir()
    shutil.copy(plugin,root/'plugins')
    prop=root/'server.properties'
    prop.write_text('# custom\nmotd=Harbor\ninitial-enabled-packs=vanilla,example\ninitial-disabled-packs=old,vanilla,file/tectonic.zip,file/geophilic.zip,file/structory.zip,file/diabolical-islands-26.2.zip\n')
    bk=root/'bukkit.yml'
    bk.write_text('worlds:\n  archipelago:\n    generator: Archipelago\n  archipelago_nether:\n    generator: Archipelago\n  demo:\n    generator: Other\n')
    with zipfile.ZipFile(root/'bad.jar','w') as z:
        z.writestr('META-INF/versions.list','x\t26.3\ttest')
    run(ok=False,jar=root/'bad.jar')
    run(ok=False,source=root/'empty')
    for s in ['archipelago/region','archipelago_nether/region','archipelago/DIM-1/region','archipelago/entities']:
        marker=root/s/'r.0.0.mca'
        marker.parent.mkdir(parents=True)
        marker.write_bytes(b'legacy')
        run(ok=False)
        assert marker.read_bytes()==b'legacy'
        shutil.rmtree(root/s.split('/')[0])
    w=root/'archipelago'
    bad=w/'datapacks/conflict.zip'
    bad.parent.mkdir(parents=True,exist_ok=True)
    with zipfile.ZipFile(bad,'w') as z:
        z.writestr('data/minecraft/worldgen/noise_settings/nether.json','{}')
    run(ok=False)
    bad.unlink()
    run()
    import javaproperties
    settings=javaproperties.PropertiesFile.loads(prop.read_text('utf8'))
    assert settings['initial-disabled-packs']=='old'
    assert settings['initial-enabled-packs']=='vanilla,example,file/tectonic.zip,file/geophilic.zip,file/structory.zip'
    state=prop.read_bytes(),bk.read_bytes()
    assert b'motd=Harbor' in state[0] and b'example' in state[0] and b'generator: Other' in state[1] and b'generator: Archipelago' not in state[1]
    run()
    assert state==(prop.read_bytes(),bk.read_bytes())
    for name in ['tectonic.zip','structory.zip']:
        f=bad.parent/name
        f.unlink()
        run()
        assert f.exists()
        with zipfile.ZipFile(f,'w') as z:
            z.writestr('../escape','')
        run(ok=False)
        f.unlink()
        run()
    run('--import-profiles',old)
    db=root/'plugins/Archipelago/registry.db'
    with sqlite3.connect(db) as new,sqlite3.connect(old/'registry.db') as prior:
        assert new.execute('select * from players').fetchall()==prior.execute('select * from players').fetchall()
        assert new.execute('select count(*) from islands').fetchone()==(0,)
        assert new.execute('select count(*) from history_islands').fetchone()==prior.execute('select count(*) from islands').fetchone()
    new.close()
    prior.close()
    for f in [save/'level.dat',*save.rglob('world_gen_settings.dat')]:
        target=w/f.relative_to(save)
        target.parent.mkdir(parents=True,exist_ok=True)
        shutil.copy(f,target)
    run()
    f=w/'level.dat'
    n=nbtlib.load(f)
    n['Data']['DataPacks']['Enabled'].remove('file/geophilic.zip')
    n.save()
    run(ok=False)
    shutil.copy(save/'level.dat',f)
    settings=next(w.rglob('world_gen_settings.dat'))
    n=nbtlib.load(settings)
    n['data']['dimensions']['minecraft:the_nether']['generator']['settings']=nbtlib.String('minecraft:overworld')
    n.save()
    run(ok=False)
    shutil.copy(save/settings.relative_to(w),settings)
    bad=w/'datapacks/structory.zip'
    bad.unlink()
    run(ok=False)
    run('--repair')
    run('--backup')
    copy=sorted((root/'arch-backups').iterdir())[-1]
    restored=next(copy.rglob('registry.db'))
    assert restored.read_bytes()==db.read_bytes()
    restored_world=next(copy.rglob('level.dat'))
    assert restored_world.read_bytes()==f.read_bytes()
    print('PASS restoration bytes and SQLite')
