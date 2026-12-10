"""Recover bounded text evidence through GitHub checks when artifact blob downloads
are unavailable to the agent. Runs on Actions, never executes artifact contents.
Only this session branch's completed exploratory artifacts are accepted.
"""
import json
import os
from pathlib import Path
import subprocess
import tempfile


def gh(*args):
    return subprocess.check_output(['gh', *args], text=True, timeout=180)


def relevant(text, tokens, limit=18000):
    return '\n'.join(line for line in text.splitlines() if any(t.lower() in line.lower() for t in tokens))[-limit:]


def player_logs(text):
    lines = text.splitlines()
    selected = set()
    for index, line in enumerate(lines):
        if any(token in line for token in ('PlaybackPerf', 'RenderGeometry', 'ParentalGuide',
                'firstFrame', 'droppedFrames', 'severe playback lag', 'video_output_stalled')):
            selected.add(index)
        if any(token in line for token in ('FATAL EXCEPTION', 'Fatal signal',
                'WATCHDOG KILLING SYSTEM PROCESS', 'system_server_crash', 'system_server_watchdog')):
            selected.update(range(max(0, index-3), min(len(lines), index+65)))
    return '\n'.join(lines[i] for i in sorted(selected))[-22000:]


def main():
    run = os.environ['EVIDENCE_RUN']
    if not run.isdigit():
        raise ValueError('Expected an actual workflow run number')
    repo = os.environ['GITHUB_REPOSITORY']
    source = json.loads(gh('api', f'repos/{repo}/actions/runs/{run}'))
    if source['head_branch'] != 'arena/3ce57ebf-androidforge' or source['status'] != 'completed':
        raise ValueError('Only completed evidence from this session branch is allowed')
    sections = [f'Source workflow {run}, infrastructure {source["head_sha"]}. Raw readback, NOT acceptance.']
    with tempfile.TemporaryDirectory() as directory:
        gh('run', 'download', run, '--repo', repo, '--name', f'exploratory-{run}-evidence', '--dir', directory)
        root = Path(directory)
        for path in sorted(root.rglob('*')):
            if not path.is_file() or path.stat().st_size > 30_000_000:
                continue
            relative = str(path.relative_to(root))
            if path.name in ('source-sha.txt', 'qa-session.log'):
                text = path.read_text(errors='replace')[-9000:]
            elif path.name == 'sf-timestats.txt':
                text = relevant(path.read_text(errors='replace'), ('statsStart','statsEnd','Duration','layerName',
                    'packageName','uid =','totalFrames','droppedFrames','averageFPS','frameRate ='), 10000)
            elif path.name == 'logcat.txt' and path.parent.name.startswith('continuous-'):
                text = player_logs(path.read_text(errors='replace'))
            elif path.name == 'report.json':
                report = json.loads(path.read_text())
                text = json.dumps({k: v for k, v in report.items() if k in ('package','sampling_elapsed_seconds',
                    'fixture_sha256','errors','requested_seconds','screenshot_or_uiautomator_during_interval')}, indent=2)
            else:
                continue
            if text.strip():
                sections.append(relative + '\n' + text)
    text = '\n\n'.join(sections)
    Path('runtime-evidence-recovered.txt').write_text(text)
    for index, start in enumerate(range(0, len(text), 48000)):
        record = dict(name=f'runtime-evidence-recovery-{run}-{index}', head_sha=os.environ['GITHUB_SHA'],
            status='completed', conclusion='neutral', output=dict(title=f'Actual runtime evidence from {run}, part {index}',
            summary='Read-only raw counters/diagnostics. No feature pass/fail inferred.', text=text[start:start+48000]))
        subprocess.run(['gh', 'api', '--method', 'POST', f'repos/{repo}/check-runs', '--input', '-'],
            input=json.dumps(record), text=True, check=True, stdout=subprocess.DEVNULL, timeout=30)
    print(f'Recovered {len(text)} characters from run {run}')


if __name__ == '__main__':
    main()
