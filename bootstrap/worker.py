"""Install the private Fabric runtime next to Paper. Never copies client configuration."""
import argparse
import hashlib
import json
from pathlib import Path
import shutil
import tempfile
import urllib.request
import zipfile

HERE = Path(__file__).resolve().parent


def digest(path):
    with path.open('rb') as src:
        return hashlib.file_digest(src, 'sha256').hexdigest()


def install(args):
    dst = args.server.resolve() / 'arch-fabric'
    if dst.exists():
        raise SystemExit(f'Move {dst} aside before upgrading the generator')
    lock = json.loads((HERE / 'fabric-runtime.json').read_text())
    with tempfile.TemporaryDirectory(dir=dst.parent) as tmp:
        base = Path(tmp)
        stage = base / 'runtime'
        lib = stage / 'lib'
        mods = stage / 'mods'
        lib.mkdir(parents=True)
        mods.mkdir()
        for name, (kind, expected, url) in lock.items():
            if kind == 'dnt' and args.dnt is None:
                continue
            path = (args.dnt if kind == 'dnt' else args.cache) / name
            if not path.is_file():
                if not url or args.offline:
                    raise SystemExit(f'Missing {path}')
                path = base / name
                print('Fetching', name)
                with urllib.request.urlopen(url, timeout=90) as response, path.open('xb') as f:
                    shutil.copyfileobj(response, f)
            if digest(path) != expected:
                raise SystemExit(f'Unexpected SHA-256 for {path}')
            if kind == 'bundle':
                with zipfile.ZipFile(path) as archive:
                    for entry in archive.namelist():
                        if entry.endswith('.jar') and entry.startswith(('META-INF/libraries/', 'META-INF/versions/')):
                            with archive.open(entry) as src, (lib / Path(entry).name).open('xb') as out:
                                shutil.copyfileobj(src, out)
            else:
                shutil.copyfile(path, (lib if kind == 'lib' else mods) / name)
        worker = HERE.parent / 'dist' / 'ArchipelagoGenerator-26.2.jar'
        shutil.copyfile(worker, mods / worker.name)
        (stage / 'profile').write_text('dnt' if args.dnt else 'base')
        files = sorted(stage.glob('*/*.jar'))
        (stage / 'SHA256SUMS').write_text(''.join(
            digest(p) + '  ' + p.relative_to(stage).as_posix() + '\n' for p in files))
        stage.rename(dst)
        print(f'Fabric 26.2 installed in {dst}')


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('server', type=Path)
    parser.add_argument('--cache', type=Path, default=Path('cache'))
    parser.add_argument('--dnt', type=Path, help='Local directory containing the two pinned DnT mod jars')
    parser.add_argument('--offline', action='store_true')
    install(parser.parse_args())
