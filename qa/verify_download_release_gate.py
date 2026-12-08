#!/usr/bin/env python3
"""Fail closed before signing a replacement-engine release without matching UI evidence."""
import argparse
import hashlib
import json
from pathlib import Path
import subprocess

ROOT = Path(__file__).resolve().parents[1]
REQUIRED = (
    'fullUiBatches', 'foregroundBackground', 'processDeath', 'networkRecovery',
    'rebootRecovery', 'expiredSourceRenewal', 'adaptiveOfflinePlayback',
    'pairedTrackOfflinePlayback', 'directMp4OfflinePlayback', 'mkvOfflinePlayback',
    'configuredConcurrency', 'storageCleanup', 'upgradePreservesDownloads',
)


def fingerprint():
    patterns = [
        'composeApp/src/*/kotlin/com/nuvio/app/features/downloads/*',
        'composeApp/src/*/kotlin/com/nuvio/app/thirdparty/cloudstream/*',
        'composeApp/src/commonMain/kotlin/com/nuvio/app/features/details/components/BatchDownload*',
        'composeApp/build.gradle.kts',
        'gradle/libs.versions.toml',
        'composeApp/src/androidMain/kotlin/com/nuvio/app/NuvioApplication.kt',
        'composeApp/src/androidMain/AndroidManifest.xml',
        'gradle.properties', 'iosApp/Configuration/Version.xcconfig',
    ]
    paths = subprocess.check_output(['git', 'ls-files', '-z', '--', *patterns], cwd=ROOT).split(b'\0')
    digest = hashlib.sha256()
    for encoded in sorted(path for path in paths if path):
        path = encoded.decode()
        if '/androidHostTest/' in path or '/commonTest/' in path: continue
        digest.update(encoded + b'\0' + hashlib.sha256((ROOT/path).read_bytes()).digest())
    return digest.hexdigest()


def verify(path):
    record = json.loads(path.read_text())
    assert record['status'] == 'passed', 'Full-app release gate has not passed'
    assert record['productionFingerprint'] == fingerprint(), 'Application changed after full-app validation'
    for name in REQUIRED:
        gate = record['gates'][name]
        assert gate['status'] == 'passed' and gate.get('evidence'), 'Missing actual evidence: '+name
    assert record['limitations'], 'Platform/test limitations must be disclosed'
    print('Matching full Downloads UI / API36 release evidence verified')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--fingerprint', action='store_true')
    args = parser.parse_args()
    if args.fingerprint: print(fingerprint())
    else: verify(ROOT/'docs/qa/API36_DOWNLOAD_ENGINE_VALIDATION.json')
