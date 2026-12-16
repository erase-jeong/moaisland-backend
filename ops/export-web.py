"""Extract the current Expo build from a previously deployed all-in-one JAR."""
from pathlib import Path
from zipfile import ZipFile
import sys

target = Path('web').resolve()
with ZipFile(sys.argv[1]) as archive:
    prefix = 'BOOT-INF/classes/static/'
    for member in archive.namelist():
        if not member.startswith(prefix) or member.endswith('/'):
            continue
        path = (target / member[len(prefix):]).resolve()
        if not path.is_relative_to(target):
            raise ValueError('Unexpected path')
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(archive.read(member))
if 'moa-api' not in (target / 'index.html').read_text():
    raise ValueError('Missing Spring web build')
