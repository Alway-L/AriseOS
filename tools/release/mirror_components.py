"""Copy the component releases AriseOS uses from GitLab to this repository's releases, verified file by file."""
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

API = 'https://gitlab.com/api/v4/'
GROUP = 'droiddeck'
REPO = os.environ['GITHUB_REPOSITORY']
TARGET = os.environ['MIRROR_TARGET']
WORK = Path(os.environ['RUNNER_TEMP']) / 'mirror'
I18N = re.compile(r'-i18n-(?!pt(_BR|_PT)?\.)')

PLAN = [
    ('DroidDeck-Proton', 'DroidDeck-Proton-11-19.12', r'aarch64', None),
    ('DroidDeck-Components', 'fex-2612-r34', None, None),
    ('Drivers', 'DD-Turnip-v2.0.0', None, None),
    ('Drivers', 'DD-Turnip-v1.9.0', None, None),
    ('DroidDeck-Components', 'ubuntu-r1-rc9', None, I18N),
    ('DroidDeck-Components', 'desktop-kde-r3', None, I18N),
    ('DroidDeck-Components', 'fex-rootfs-ubuntu-24.04-2026-08-11', None, None),
    ('DroidDeck-Components', 'droiddeck-esync-index', r'^index\.json(\.sig)?$|^bundle-20261226-164526|^bundle-20261004-142603', None),
    ('DroidDeck-Components', 'Dxvk-Linux', None, None),
    ('DroidDeck-Components', 'Dxvk-arm64ec-Linux', None, None),
    ('DroidDeck-Components', 'Dxvk-gplasync-Linux', None, None),
    ('DroidDeck-Components', 'Vkd3d-proton-Linux', None, None),
    ('DroidDeck-Components', 'FexCore-Linux', None, None),
    ('DroidDeck-Components', 'linux-stable', None, None),
    ('DroidDeck-Components', 'droiddeck-esync-valve', None, None),
    ('DroidDeck-Components', 'droiddeck-esync-ge', None, None),
    ('DroidDeck-Components', 'droiddeck-esync-cachyos', None, None),
]
SOURCES = ['DroidDeck', 'DroidDeck-Components', 'DroidDeck-Proton', 'Drivers', 'DD-FEX']


PAUSE = 8


def opened(url, use):
    """GitLab answers 429 with Retry-After when a client downloads too much too fast."""
    for attempt in range(6):
        time.sleep(PAUSE)
        try:
            with urllib.request.urlopen(url, timeout=120) as r:
                return use(r)
        except urllib.error.HTTPError as e:
            if e.code != 429 and e.code < 500 or attempt == 5:
                raise
            wait = e.headers.get('Retry-After', '')
            wait = min(int(wait), 1800) if wait.isdigit() else 60 * (attempt + 1)
            print(f'@@WAIT {e.code}: {wait} s', flush=True)
            time.sleep(wait)
        except (TimeoutError, urllib.error.URLError, ConnectionError):
            if attempt == 5:
                raise


def get(path):
    return opened(API + path, lambda r: (json.load(r), r.headers.get('X-Next-Page', '')))


def download(url, path):
    def save(r):
        with open(path, 'wb') as f:
            shutil.copyfileobj(r, f, 1 << 20)
        size = r.headers.get('Content-Length')
        if size and path.stat().st_size != int(size):
            raise ConnectionError(f'{path.name}: truncated')
    opened(url, save)


def pages(path):
    out, page = [], '1'
    while page:
        data, page = get(f"{path}{'&' if '?' in path else '?'}per_page=100&page={page}")
        out += data
    return out


def digest(path, kind='sha256'):
    h = hashlib.new(kind)
    with open(path, 'rb') as f:
        while chunk := f.read(1 << 20):
            h.update(chunk)
    return h.hexdigest()


def gh(*args, **kw):
    return subprocess.run(['gh', *args], check=True, text=True, **kw)


def published(tag):
    r = subprocess.run(['gh', 'api', f'repos/{REPO}/releases/tags/{urllib.parse.quote(tag)}'], capture_output=True, text=True)
    return json.loads(r.stdout) if r.returncode == 0 else None


def catalog_digests():
    known = {}

    def walk(node):
        if isinstance(node, dict):
            url, sha = node.get('url'), node.get('sha256')
            if isinstance(url, str) and isinstance(sha, str) and '/releases/download/' in url:
                tag, name = url.split('/releases/download/', 1)[1].split('/', 1)
                known[(tag, urllib.parse.unquote(name))] = sha.lower()
            node = list(node.values())
        if isinstance(node, list):
            for child in node:
                walk(child)

    for name in ('fex.json', 'desktop.json', 'linuxfs-ubuntu.json'):
        walk(opened(f'https://gitlab.com/{GROUP}/DroidDeck-Components/-/raw/main/{name}', json.load))
    return known, walk


def pins():
    values = {}
    for env in ('tools/desktop-kde/release.env', 'tools/droiddeck-esync/release.env'):
        values.update(line.split('=', 1) for line in Path(env).read_text().splitlines() if '=' in line and line[0] != '#')
    return {(values['DESKTOP_KDE_TAG'], 'desktop-kde.tar.zst'): values['DESKTOP_KDE_SHA256'],
            (values['SYNC_BUNDLE_TAG'], values['SYNC_BUNDLE_ASSET']): values['SYNC_BUNDLE_SHA256']}


def sidecars(folder):
    known = {}
    for f in folder.iterdir():
        if not (f.name.endswith(('.sha256', '.sha512sum')) or f.name == 'SHA256SUMS'):
            continue
        for line in f.read_text(errors='replace').splitlines():
            m = re.match(r'^([0-9a-fA-F]{64}|[0-9a-fA-F]{128})(?:\s+[* ]?(?:.*/)?([^/]+))?$', line.strip())
            if m:
                name = m.group(2) or f.name.removesuffix('.sha256')
                known.setdefault(name, set()).add(m.group(1).lower())
    return known


def upload(tag, title, notes, files):
    draft = [r for r in json.loads(gh('api', f'repos/{REPO}/releases?per_page=30', capture_output=True).stdout)
             if r['draft'] and r['tag_name'] == tag]
    for r in draft:
        gh('api', '-X', 'DELETE', f"repos/{REPO}/releases/{r['id']}")
    body = WORK / 'notes.md'
    body.write_text(notes)
    gh('release', 'create', tag, '-R', REPO, '--draft', '--prerelease', '--latest=false', '--target', TARGET,
       '--title', title, '--notes-file', str(body))
    for i in range(0, len(files), 20):
        gh('release', 'upload', tag, '-R', REPO, *map(str, files[i:i + 20]))
    release = next(r for r in json.loads(gh('api', f'repos/{REPO}/releases?per_page=30', capture_output=True).stdout)
                   if r['tag_name'] == tag)
    assets = {a['name']: a for a in json.loads(gh('api', '--paginate', f"repos/{REPO}/releases/{release['id']}/assets?per_page=100",
                                                  capture_output=True).stdout.replace('][', ','))}
    sizes = sorted(a['size'] for a in assets.values())
    if sizes != sorted(f.stat().st_size for f in files):
        raise ValueError(f'{tag}: uploaded sizes differ')
    remote = sorted(a.get('digest') or '' for a in assets.values())
    if all(remote) and remote != sorted('sha256:' + digest(f) for f in files):
        raise ValueError(f'{tag}: uploaded digests differ')
    gh('release', 'edit', tag, '-R', REPO, '--draft=false', '--prerelease', '--latest=false', stdout=subprocess.DEVNULL)


def mirror(project, tag, only, skip, catalog, pinned, walk):
    if published(tag):
        print(f'@@SKIP {tag}: already here')
        return
    pid = urllib.parse.quote(f'{GROUP}/{project}', safe='')
    release, _ = get(f"projects/{pid}/releases/{urllib.parse.quote(tag, safe='')}")
    registry = {}
    for package in pages(f'projects/{pid}/packages?package_version={urllib.parse.quote(tag)}'):
        if package['version'] == tag:
            for f in pages(f"projects/{pid}/packages/{package['id']}/package_files"):
                registry.setdefault(urllib.parse.unquote(f['file_name']), set()).add(f['file_sha256'])
    folder = WORK / 'files'
    shutil.rmtree(folder, ignore_errors=True)
    folder.mkdir(parents=True)
    for link in release['assets']['links']:
        name = link['name']
        if '/' in name or (only and not re.search(only, name)) or (skip and skip.search(name)):
            continue
        download(link['direct_asset_url'], folder / name)
    files = sorted(folder.iterdir())
    side = sidecars(folder)
    if tag == 'droiddeck-esync-index':
        walk(json.loads((folder / 'index.json').read_text()))
    checked, weak = 0, []
    for f in files:
        sha = digest(f)
        expected = [x for x in (catalog.get((tag, f.name)), pinned.get((tag, f.name))) if x]
        expected += [x for x in side.get(f.name, ()) if len(x) == 64]
        long = [x for x in side.get(f.name, ()) if len(x) == 128]
        if any(x != sha for x in expected) or (long and digest(f, 'sha512') not in long):
            raise ValueError(f'{tag}/{f.name}: checksum mismatch')
        if f.name in registry and sha not in registry[f.name]:
            raise ValueError(f'{tag}/{f.name}: differs from the GitLab registry')
        if expected or long:
            checked += 1
        else:
            weak.append(f.name + ('' if f.name in registry else ' (no digest)'))
    notes = (f'Cópia sem alterações dos arquivos de [{GROUP}/{project} {tag}](https://gitlab.com/{GROUP}/{project}/-/releases/{tag}), '
             f'feitos pela equipe do DroidDeck. Usada pelo AriseOS.\n\n'
             f'Cada parte mantém a licença original. Código-fonte: https://gitlab.com/{GROUP}/{project} e, para as receitas de build, '
             f'https://gitlab.com/{GROUP}/DroidDeck; cópia na release `componentes-fontes-2026-12-31`.\n\n'
             f"## Notas originais\n\n{(release.get('description') or '')[:60000]}\n")
    upload(tag, tag, notes, files)
    size = sum(f.stat().st_size for f in files)
    print(f'@@DONE {tag}: {len(files)} files, {size / 1e6:.0f} MB, {checked} checked against a published digest, '
          f'{len(weak)} only against the GitLab registry')
    for name in weak:
        print(f'@@WEAK {tag} {name}')


def sources():
    tag = 'componentes-fontes-2026-12-31'
    if published(tag):
        print(f'@@SKIP {tag}: already here')
        return
    folder = WORK / 'sources'
    shutil.rmtree(folder, ignore_errors=True)
    folder.mkdir(parents=True)
    files = []
    for project in SOURCES:
        bare = WORK / f'{project}.git'
        subprocess.run(['git', 'clone', '-q', '--mirror', f'https://gitlab.com/{GROUP}/{project}.git', str(bare)], check=True)
        bundle = folder / f'{project}.bundle'
        subprocess.run(['git', '-C', str(bare), 'bundle', 'create', '-q', str(bundle), '--branches', '--tags'], check=True)
        subprocess.run(['git', '-C', str(bare), 'bundle', 'verify', '-q', str(bundle)], check=True)
        shutil.rmtree(bare)
        if bundle.stat().st_size < 2_000_000_000:
            files.append(bundle)
        else:
            print(f'@@WEAK {tag} {project} is too large for a release')
    upload(tag, tag, 'Código-fonte (histórico git completo) dos projetos do DroidDeck de onde vêm os componentes copiados. '
                     'Para abrir: `git clone Projeto.bundle`. Cada projeto mantém a sua licença.\n', files)
    print(f'@@DONE {tag}: {len(files)} files, {sum(f.stat().st_size for f in files) / 1e6:.0f} MB')


def main():
    WORK.mkdir(parents=True, exist_ok=True)
    catalog, walk = catalog_digests()
    pinned = pins()
    failed = []
    jobs = [('sources', sources)] + [(p[1], lambda p=p: mirror(*p, catalog, pinned, walk)) for p in PLAN]
    for name, job in jobs:
        try:
            job()
        except (ValueError, OSError, KeyError, StopIteration, subprocess.CalledProcessError, urllib.error.URLError) as e:
            print(f'@@FAIL {name}: {e}')
            failed.append(name)
        sys.stdout.flush()
    return 1 if failed else 0


if __name__ == '__main__':
    sys.exit(main())
