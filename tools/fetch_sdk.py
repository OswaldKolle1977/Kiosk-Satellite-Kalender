#!/usr/bin/env python3
"""Fetch the Kiosk Satellite plugin SDK and build tools at a pinned commit.

The SDK interfaces (sdk/) and the build tools (tools/build.py and its helpers) come from
https://github.com/jxlarrea/kiosk-satellite-plugins under Apache-2.0. They are fetched instead of copied
into this repository. Raise COMMIT to build against a newer SDK.
"""
from pathlib import Path
import shutil
import subprocess
import tempfile

REPOSITORY = 'https://github.com/jxlarrea/kiosk-satellite-plugins.git'
COMMIT = 'ba0f4560a27fecfccc6ea98f28417d5b800b9272'
TOOLS = ['android_sdk.py', 'build.py', 'check-sdk.py', 'plugin_assets.py', 'plugin_manifest.py']

root = Path(__file__).resolve().parents[1]
with tempfile.TemporaryDirectory(prefix='ks-sdk-') as temp:
    upstream = Path(temp) / 'upstream'
    subprocess.run(['git', 'init', '-q', str(upstream)], check=True)
    subprocess.run(['git', '-C', str(upstream), 'fetch', '-q', '--depth', '1', REPOSITORY, COMMIT], check=True)
    subprocess.run(['git', '-C', str(upstream), 'checkout', '-q', 'FETCH_HEAD'], check=True)
    shutil.rmtree(root / 'sdk', ignore_errors=True)
    shutil.copytree(upstream / 'sdk', root / 'sdk')
    for name in TOOLS:
        shutil.copy2(upstream / 'tools' / name, root / 'tools' / name)
    (root / 'LICENSES').mkdir(exist_ok=True)
    shutil.copy2(upstream / 'LICENSE', root / 'LICENSES' / 'Apache-2.0.txt')
print(f'SDK and build tools from {REPOSITORY} at {COMMIT[:12]}')
