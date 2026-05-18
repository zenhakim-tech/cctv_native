import zipfile
from pathlib import Path

zip_path = Path('gradle-8.4-bin.zip')
if not zip_path.exists():
    raise FileNotFoundError(f"Missing {zip_path}")

wrapper_dir = Path('gradle/wrapper')
wrapper_dir.mkdir(parents=True, exist_ok=True)

with zipfile.ZipFile(zip_path, 'r') as z:
    members = [m for m in z.namelist() if m.endswith('gradle-wrapper.jar')]
    if not members:
        raise RuntimeError('gradle-wrapper.jar not found in archive')
    target = wrapper_dir / 'gradle-wrapper.jar'
    with z.open(members[0]) as src, target.open('wb') as dst:
        dst.write(src.read())

print('EXTRACT_OK', target.exists())
