"""Collect VideoLAN source/license materials for release; does not execute media/tests."""
from pathlib import Path
import hashlib
import shutil
import time
import urllib.request
import zipfile

version = '3.6.5'
root = Path('output/VideoLAN-source-materials')
root.mkdir(parents=True, exist_ok=True)
base = f'https://repo.maven.apache.org/maven2/org/videolan/android/libvlc-all/{version}'
urls = {
    f'libvlc-all-{version}.pom': f'{base}/libvlc-all-{version}.pom',
    f'libvlc-all-{version}-sources.jar': f'{base}/libvlc-all-{version}-sources.jar',
}
for name, url in urls.items():
    for attempt in range(3):
        try:
            with urllib.request.urlopen(url, timeout=90) as response, (root/name).open('wb') as output:
                shutil.copyfileobj(response, output)
            break
        except Exception:
            if attempt == 2:
                raise
            time.sleep(15)
assets = Path('composeApp/src/androidMain/assets/licenses/libvlc')
for source in assets.iterdir():
    shutil.copyfile(source, root/source.name)
(root/'BUILD_AND_SOURCE.txt').write_text('''Pinned official dependency: org.videolan.android:libvlc-all:3.6.5 (unmodified).
The Maven POM and published Java source archive accompany this release, with LGPL/GPL texts and an offer for corresponding covered source.

Upstream native source and build scripts:
https://code.videolan.org/videolan/libvlcjni/-/tree/3.6.5
https://code.videolan.org/videolan/vlc
https://code.videolan.org/videolan/libvlcjni/-/blob/3.6.5/README.md

Use the release's upstream build scripts, Android NDK/SDK versions and pinned VLC revision/contrib recipes. Build libvlc for aarch64 with contrib sources (not just prebuilt contrib binaries), retain the upstream module/license configuration and build scripts, then publish a replacement AAR to a local Maven repository or change the composeApp dependency to your rebuilt AAR. The matching Nuvio source archive contains the integration and Gradle build recipe. Release APK is ARM64 only; the native ELF and APK 16KB checks run during packaging. No codec/native library has been patched to fake alignment or bypass ABI checks.

Signing: your own key/package can be used for a modified application; the distributor's private signing key is not required to relink the library. See NOTICE.txt for source/relinking rights and the standing corresponding-source offer, including covered native/contrib source not present in the Java-only Maven sources.jar. This package is not represented as the entire native/contrib source tree.
''')
(root/'SHA256SUMS.txt').write_text(''.join(f'{hashlib.sha256(p.read_bytes()).hexdigest()}  {p.name}\n' for p in sorted(root.iterdir()) if p.is_file()))
with zipfile.ZipFile('output/VideoLAN-LibVLC-3.6.5-source-materials.zip', 'w', zipfile.ZIP_DEFLATED) as archive:
    for source in sorted(root.iterdir()):
        if source.is_file():
            archive.write(source, source.name)
print('Packaged official published sources/POM, licensing, build instructions and corresponding-source offer.')
