#!/usr/bin/env python3
"""Disposable CI only. Child process groups are the only processes terminated.

Layered Block Slopes join check: proves, on a real dedicated server and a real client that joins
it over the network, that the client's rendered geometry and its collision shape at a sloped test
cell agree with the server's collision shape, on the first join AND after a disconnect and
reconnect. Slopes have one switch, the SERVER config key `enableSlantedSlopes`, which NeoForge
syncs to every client; this check is what shows that sync really carries it (the earlier COMMON
registration of this key let a dedicated server collide against slopes while clients rendered
flat: see SlantedSlopesConfig's class doc and layered-blocks PR #7).

Each process gets its own set of mod jars, so one scenario can pair, for example, a server running
this branch's Layered Blocks plus the Layered Block Slopes add-on with a client running an older
Layered Blocks release. Both run the CI-only probe mod in tools/client-smoke/join-probe/ (a
standalone Gradle build that is never part of Layered Blocks' own build or release).

Usage (from the Layered Blocks repository root, under a display such as xvfb-run):
  join_check.py --scenario NAME --server-jars A.jar[,B.jar] --client-jars C.jar[,D.jar]
                --expect-slopes true|false [--server-config true|false]

Where the value lives: NeoForge 21.1 keeps SERVER configs in the server's `config/` folder
(`config/layeredslopes-server.toml`) and uses `<world>/serverconfig/layeredslopes-server.toml` as
a per-world override when that file exists. `--server-config` pre-writes `enableSlantedSlopes`
before the server first starts, i.e. an existing install that already has a value; with
`--server-config-location instance` (default) into `config/`, with `world` into the per-world
override. Without `--server-config` the install is fresh and NeoForge creates
`config/layeredslopes-server.toml` with the key's default. Either way the check also asserts the
file that applies still holds the expected value after the run (Layered Blocks never rewrites it).

A jar argument of `old` means the oldest supported Layered Blocks client release (OLD_CLIENT
below), downloaded and verified by sha512. The probe always compiles against that release.

The Layered Block Slopes add-on repo runs this same script from its checkout of Layered Blocks for
the add-on scenarios; the comparison logic lives in evaluate() and is unit tested in
tools/client-smoke/test_join_check.py.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import signal
import subprocess
import sys
import time
import urllib.request

ROOT = Path(__file__).resolve().parents[2]
PROBE = ROOT / 'tools' / 'client-smoke' / 'join-probe'
LEVEL = 'joincheck'
FLAT_TOP = 4 / 16
EPSILON = 1.0e-4

# The oldest Layered Blocks release a client may still run (no Layered Block Slopes API). Pinned
# by sha512, verified after download.
OLD_CLIENT = {
    'version': '0.7.0',
    'url': 'https://github.com/brooswit-minecraft/layered-blocks/releases/download/v0.7.0/layeredslopes-0.7.0.jar',
    'sha512': '57bb9901a9e06410321625acdff573cebe36ad439fcbb30f90e249d579ffdb8bf8bd8ea78e0b6137e2812f1c6c87335483c2a9565b4e39c65e21ce98665147e4',
}


class JoinCheckError(RuntimeError):
    """The run cannot prove that render and collision agree."""


def parse_bool(value):
    if value not in ('true', 'false'):
        raise argparse.ArgumentTypeError(f'expected true or false, got {value!r}')
    return value == 'true'


def sloped(top):
    return top > FLAT_TOP + EPSILON


def config_value(text):
    """The `enableSlantedSlopes` value in a server config file's text, or None if absent."""
    match = re.search(r'^\s*enableSlantedSlopes\s*=\s*(true|false)\s*$', text, re.MULTILINE)
    return None if match is None else match.group(1) == 'true'


def evaluate(server_records, client_samples, expect_slopes, file_value, joins=2):
    """Checks one scenario's evidence; returns a summary dict or raises JoinCheckError.

    server_records: one dict per login, from the server probe (joinprobe-server.jsonl).
    client_samples: one dict per join, from the client probe (joinprobe-client.json).
    file_value: `enableSlantedSlopes` in the world's server config after the run.
    """
    problems = []
    if file_value is not expect_slopes:
        problems.append(f'server config file holds enableSlantedSlopes={file_value}, expected {expect_slopes}')
    if len(server_records) < joins:
        problems.append(f'server saw {len(server_records)} logins, expected at least {joins}')
    if len(client_samples) != joins:
        problems.append(f'client reported {len(client_samples)} joins, expected {joins}')
    for record in server_records:
        tag = f'server login {record.get("login")}'
        if record.get('enabled') is not expect_slopes or record.get('configured') is not expect_slopes:
            problems.append(f'{tag}: enabled={record.get("enabled")} configured={record.get("configured")}, '
                            f'expected {expect_slopes}')
        if sloped(record.get('collisionTop', -1.0)) is not expect_slopes:
            problems.append(f'{tag}: collision top {record.get("collisionTop")} does not match slopes={expect_slopes}')
    for index, sample in enumerate(client_samples):
        tag = f'client join {sample.get("join", index + 1)}'
        server = server_records[min(index, len(server_records) - 1)] if server_records else {}
        if sample.get('configured') is not expect_slopes:
            problems.append(f'{tag}: synced enableSlantedSlopes={sample.get("configured")}, expected {expect_slopes}')
        if sample.get('enabled') is not expect_slopes:
            problems.append(f'{tag}: effective state {sample.get("enabled")}, expected {expect_slopes}')
        if sample.get('quads', 0) <= 0:
            problems.append(f'{tag}: the block model produced no quads')
        if sloped(sample.get('renderTop', -1.0)) is not expect_slopes:
            problems.append(f'{tag}: rendered top {sample.get("renderTop")} does not match slopes={expect_slopes}')
        if sloped(sample.get('collisionTop', -1.0)) is not expect_slopes:
            problems.append(f'{tag}: client collision top {sample.get("collisionTop")} does not match '
                            f'slopes={expect_slopes}')
        if server and sample.get('collision') != server.get('collision'):
            problems.append(f'{tag}: client collision {sample.get("collision")!r} differs from the server\'s '
                            f'{server.get("collision")!r}')
        if server and sample.get('block') != server.get('block'):
            problems.append(f'{tag}: client block {sample.get("block")!r} differs from the server\'s '
                            f'{server.get("block")!r}')
    if problems:
        raise JoinCheckError('; '.join(problems))
    return {
        'passed': True,
        'slopes': expect_slopes,
        'joins': len(client_samples),
        'server_collision': server_records[0]['collision'],
        'client_render_tops': [sample['renderTop'] for sample in client_samples],
    }


def fetch_old_client(cache):
    target = cache / f'layeredslopes-{OLD_CLIENT["version"]}.jar'
    if not target.exists():
        cache.mkdir(parents=True, exist_ok=True)
        partial = target.with_suffix('.part')
        with urllib.request.urlopen(OLD_CLIENT['url'], timeout=120) as response:
            partial.write_bytes(response.read())
        partial.rename(target)
    actual = hashlib.sha512(target.read_bytes()).hexdigest()
    if actual != OLD_CLIENT['sha512']:
        target.unlink()
        raise JoinCheckError(f'Layered Blocks {OLD_CLIENT["version"]} sha512 mismatch: {actual}')
    return target


def resolve_jars(spec, old_jar):
    jars = []
    for item in spec.split(','):
        item = item.strip()
        if not item:
            continue
        path = old_jar if item == 'old' else Path(item).resolve()
        if not path.is_file():
            raise JoinCheckError(f'mod jar not found: {path}')
        jars.append(path)
    if not jars:
        raise JoinCheckError('every process needs at least one Layered Blocks jar')
    return jars


def main(argv):
    parser = argparse.ArgumentParser()
    parser.add_argument('--scenario', required=True)
    parser.add_argument('--server-jars', required=True)
    parser.add_argument('--client-jars', required=True)
    parser.add_argument('--expect-slopes', required=True, type=parse_bool)
    parser.add_argument('--server-config', type=parse_bool)
    parser.add_argument('--server-config-location', choices=('instance', 'world'), default='instance')
    args = parser.parse_args(argv)
    if not re.fullmatch(r'[a-z0-9-]+', args.scenario):
        raise SystemExit('scenario names use lowercase letters, digits and dashes')

    work = ROOT / f'join-check-{args.scenario}'
    server_dir, client_dir = work / 'server', work / 'client'
    # Refuse to reuse a world/profile, including any prior failed attempt's state.
    work.mkdir(exist_ok=False)
    server_dir.mkdir()
    client_dir.mkdir()
    old_jar = fetch_old_client(ROOT / 'build' / 'join-check-cache')
    server_jars = resolve_jars(args.server_jars, old_jar)
    client_jars = resolve_jars(args.client_jars, old_jar)

    (server_dir / 'eula.txt').write_text('eula=true\n')
    (server_dir / 'server.properties').write_text(
        'server-ip=127.0.0.1\nserver-port=25565\nonline-mode=false\nenforce-secure-profile=false\n'
        f'level-name={LEVEL}\nlevel-type=minecraft:flat\ngamemode=creative\nspawn-protection=0\n'
        'view-distance=4\nsimulation-distance=4\nmax-players=1\n')
    instance_config = server_dir / 'config' / 'layeredslopes-server.toml'
    world_config = server_dir / LEVEL / 'serverconfig' / 'layeredslopes-server.toml'
    if args.server_config is not None:
        # An existing install that already has a value (written by an earlier start or by hand).
        target = instance_config if args.server_config_location == 'instance' else world_config
        target.parent.mkdir(parents=True)
        target.write_text(f'enableSlantedSlopes = {str(args.server_config).lower()}\ncollisionGridSize = 3\n')
    (client_dir / 'options.txt').write_text(
        'onboardAccessibility:false\nrenderDistance:4\nsimulationDistance:4\nmaxFps:30\npauseOnLostFocus:false\n')

    processes = []
    logs = []
    server_log = work / 'server-gradle.log'
    client_log = work / 'client-gradle.log'
    try:
        def start(task, log_path, game_dir, jars, *extra):
            log = open(log_path, 'w')
            logs.append(log)
            command = [str(ROOT / 'gradlew'), '-p', str(PROBE), task, '--no-daemon',
                       '-Dorg.gradle.jvmargs=-Xmx1G', f'-PprobeCompileJar={old_jar}',
                       f'-PprobeModJars={",".join(str(jar) for jar in jars)}', f'-PprobeGameDir={game_dir}', *extra]
            process = subprocess.Popen(command, cwd=ROOT, stdout=log, stderr=subprocess.STDOUT,
                                       start_new_session=True)
            processes.append(process)
            return process

        server = start('runServer', server_log, server_dir, server_jars)
        deadline = time.monotonic() + 420
        while time.monotonic() < deadline:
            text = server_log.read_text(errors='replace')
            if 'Done (' in text:
                break
            if server.poll() is not None:
                raise JoinCheckError('server exited before readiness')
            time.sleep(2)
        else:
            raise JoinCheckError('server startup timeout')
        if 'LAYERED_JOIN_PROBE_SERVER_READY' not in server_log.read_text(errors='replace'):
            raise JoinCheckError('server never built the probe test cell')

        client = start('runClient', client_log, client_dir, client_jars, '-PprobeConnect=127.0.0.1:25565')
        failure_file = client_dir / 'joinprobe-client-failure.txt'
        deadline = time.monotonic() + 720
        while client.poll() is None and time.monotonic() < deadline:
            if failure_file.exists():
                raise JoinCheckError('client probe failed: ' + failure_file.read_text())
            time.sleep(5)
        if client.poll() is None:
            raise JoinCheckError('client timeout')
        if failure_file.exists():
            raise JoinCheckError('client probe failed: ' + failure_file.read_text())
        result_file = client_dir / 'joinprobe-client.json'
        if not result_file.exists():
            raise JoinCheckError('client exited without a probe report')
        samples = json.loads(result_file.read_text())['samples']
        records_file = server_dir / 'joinprobe-server.jsonl'
        records = [json.loads(line) for line in records_file.read_text().splitlines() if line.strip()] \
            if records_file.exists() else []
        # The file NeoForge actually used: the per-world override if present, else config/.
        config_file = world_config if world_config.exists() else instance_config
        if args.server_config is None and world_config.exists():
            raise JoinCheckError(f'a fresh install should not have a per-world override at {world_config}')
        file_value = config_value(config_file.read_text()) if config_file.exists() else None
        summary = evaluate(records, samples, args.expect_slopes, file_value)
        summary['scenario'] = args.scenario
        summary['config_file'] = str(config_file.relative_to(server_dir))
        summary['server_jars'] = [jar.name for jar in server_jars]
        summary['client_jars'] = [jar.name for jar in client_jars]
        print('JOIN_CHECK_PASS ' + json.dumps(summary), flush=True)
    finally:
        for process in reversed(processes):
            if process.poll() is None:
                os.killpg(process.pid, signal.SIGTERM)
                try:
                    process.wait(timeout=20)
                except subprocess.TimeoutExpired:
                    os.killpg(process.pid, signal.SIGKILL)
                    process.wait()
        for log in logs:
            log.close()
        for path in (client_log, client_dir / 'logs' / 'latest.log', server_log, server_dir / 'joinprobe-server.jsonl',
                     client_dir / 'joinprobe-client.json', instance_config, world_config):
            if path.exists():
                print('JOIN_CHECK_DIAGNOSTIC ' + str(path), flush=True)
                print('\n'.join(path.read_text(errors='replace').splitlines()[-80:]), flush=True)
        server_latest = server_dir / 'logs' / 'latest.log'
        if server_latest.exists():
            print('JOIN_CHECK_DIAGNOSTIC server config lines', flush=True)
            for line in server_latest.read_text(errors='replace').splitlines():
                if 'layeredslopes-server' in line or 'Layered Block Slopes' in line:
                    print(line, flush=True)


if __name__ == '__main__':
    main(sys.argv[1:])
