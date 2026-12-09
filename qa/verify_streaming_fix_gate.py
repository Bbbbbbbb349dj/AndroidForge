#!/usr/bin/env python3
"""Bounded streaming-fix gate: real API36 debug/release-D8 + focused download tests.

Does not claim the unrelated, broader full Downloads UI certification. Does not bypass
that gate for other releases; this is explicitly selected by a validation run input.
"""
import argparse
import json
import os
from pathlib import Path
import subprocess


def run(*args):
    return subprocess.check_output(args, text=True).strip()


def api(path):
    return json.loads(run('gh', 'api', path))


def verify(run_id):
    assert str(run_id).isdigit(), 'Validation run ID required'
    repository = os.environ['GITHUB_REPOSITORY']
    workflow = api(f'repos/{repository}/actions/runs/{run_id}')
    assert workflow['path'] == '.github/workflows/playback-renderer-fixtures.yml'
    assert workflow['head_branch'] == 'arena/3ce57ebf-androidforge'
    assert workflow['status'] == 'completed' and workflow['conclusion'] == 'success', 'Runtime/host validation incomplete or failed'
    source = workflow['head_sha']
    checks = api(f'repos/{repository}/commits/{source}/check-runs?filter=all&per_page=100')['check_runs']
    verified = []
    for variant in ('debug', 'playbackRegression'):
        name = 'source-switch-api36-' + variant
        check = next(c for c in checks if c['name'] == name)
        assert check['conclusion'] == 'success', f'{name} failed'
        evidence = json.loads(check['output']['text'])
        assert evidence['api'] == 36 and evidence['source_sha'] == source and evidence['variant'] == variant
        assert evidence['crash_evidence'] == 'No fatal Kotlin/Java or native crash observed'
        assert 'OK (1 test)' in evidence['instrumentation']
        assert 'OK (1 test)' in evidence['screen_instrumentation']
        assert 'OK (1 test)' in evidence['title_instrumentation']
        verified.append(dict(variant=variant, check_id=check['id'], evidence=evidence))
    # The debug job also executes the pure policy and focused batch/resume/recovery host suite.
    jobs = api(f'repos/{repository}/actions/runs/{run_id}/jobs?per_page=100')['jobs']
    host = [s for j in jobs for s in j['steps'] if s['name'] == 'Targeted batch download recovery and null-resume policy regressions' and s['conclusion'] == 'success']
    assert host, 'Focused download and null-resume policy regressions not passed'
    subprocess.run(['git', 'fetch', '--no-tags', '--depth=1', 'origin', source], check=True)
    production = ['composeApp/src', 'androidApp/src', 'composeApp/build.gradle.kts', 'androidApp/build.gradle.kts', 'gradle/libs.versions.toml', 'native']
    changed = run('git', 'diff', '--name-only', source, 'HEAD', '--', *production)
    assert not changed, 'Application/test sources changed since validated revision: ' + changed
    report = dict(validation_run=int(run_id), validated_source=source, release_source=run('git', 'rev-parse', 'HEAD'),
                  status='passed', api=36, focused_host_regressions='passed', runtime=verified,
                  limitations=['Synthetic HTTP fixtures on headless x86_64 API36, not the user ARM64 Motorola device.',
                               'User supplied the actual build344 Java crash trace. Emulator baseline tests did not reproduce it.',
                               'This scoped streaming-fix gate does not certify every provider, codec or full Downloads UI scenario.'])
    output = Path('output/STREAMING_FIX_VALIDATION.json')
    output.parent.mkdir(exist_ok=True)
    output.write_text(json.dumps(report, indent=2)+'\n')
    print('Verified matching production sources, API36 debug/release-D8 entry regressions and focused batch/resume/recovery tests')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--run', required=True)
    verify(parser.parse_args().run)
