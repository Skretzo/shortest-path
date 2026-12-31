#!/usr/bin/env python3
"""Estimate the plugin's size as the RuneLite Plugin Hub reviewer counts it.

The hub's reviewer bot skips automatic review for plugins over 200k tokens. It
counts plugin source only: comments, resources, test sources and the readme do
not count. This script estimates its figure: each .java file under
src/main/java is reprinted by JavaParser without comments (HubFormat.java does
this), then counted with o200k_base along with a short header naming the file.
That came within about 0.3% of the bot's last reported count for this plugin.

Usage:
  hub_tokens.py [REV]                 print the estimate for REV (default HEAD)
  hub_tokens.py --base BASE [REV]     also print what REV adds over BASE
  --limit N                           exit 1 when REV is over N tokens
  --markdown FILE                     append a markdown report to FILE
  --json FILE                         write the total, the change and the limit to FILE

Needs tiktoken (pip install tiktoken) and Java 11 or newer on the PATH. The
JavaParser jar is downloaded from Maven Central on first use.
"""
import argparse
import hashlib
import io
import json
import os
import subprocess
import sys
import tarfile
import tempfile
import urllib.request

import tiktoken

SOURCE_ROOT = 'src/main/java'
# Allowance for a per-file header, on top of the path and a newline.
HEADER_TOKENS = 6
SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
JAVAPARSER_VERSION = '3.26.4'
JAVAPARSER_SHA256 = '3b2d6c4451b2c675d4f4be10784c5681049529d11f3c4e5936f08ba90dd45c27'
JAVAPARSER_URL = ('https://repo1.maven.org/maven2/com/github/javaparser/javaparser-core/'
                  f'{JAVAPARSER_VERSION}/javaparser-core-{JAVAPARSER_VERSION}.jar')


def javaparser_jar():
    """Path to the JavaParser jar, downloading and checking it on first use."""
    cache = os.path.join(os.environ.get('XDG_CACHE_HOME', os.path.expanduser('~/.cache')), 'hub-tokens')
    jar = os.path.join(cache, f'javaparser-core-{JAVAPARSER_VERSION}.jar')
    if not os.path.exists(jar):
        data = urllib.request.urlopen(JAVAPARSER_URL).read()
        if hashlib.sha256(data).hexdigest() != JAVAPARSER_SHA256:
            sys.exit(f'Checksum mismatch for {JAVAPARSER_URL}')
        os.makedirs(cache, exist_ok=True)
        with open(jar + '.tmp', 'wb') as out:
            out.write(data)
        os.replace(jar + '.tmp', jar)
    return jar


def count(rev, encoding):
    """Estimated tokens per source file at rev."""
    files = [path[len(SOURCE_ROOT) + 1:] for path in subprocess.check_output(
        ['git', 'ls-tree', '-r', '--name-only', rev, '--', SOURCE_ROOT], text=True).split()
        if path.endswith('.java')]
    with tempfile.TemporaryDirectory() as tmp:
        archive = subprocess.check_output(['git', 'archive', rev, SOURCE_ROOT])
        with tarfile.open(fileobj=io.BytesIO(archive)) as tar:
            tar.extractall(os.path.join(tmp, 'in'), filter='data')
        source = os.path.join(tmp, 'in', SOURCE_ROOT)
        printed = os.path.join(tmp, 'out')
        subprocess.check_call(['java', '-cp', javaparser_jar(),
                               os.path.join(SCRIPT_DIR, 'HubFormat.java'), source, printed] + files)
        result = {}
        for path in files:
            with open(os.path.join(printed, path), encoding='utf-8') as f:
                text = f'{path}\n' + f.read()
            result[path] = len(encoding.encode(text, disallowed_special=())) + HEADER_TOKENS
        return result


def k(tokens):
    return f'{tokens / 1000:.1f}k'


def signed_k(tokens):
    return ('+' if tokens >= 0 else '−') + k(abs(tokens))


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('rev', nargs='?', default='HEAD')
    parser.add_argument('--base')
    parser.add_argument('--limit', type=int)
    parser.add_argument('--markdown')
    parser.add_argument('--json')
    args = parser.parse_args()

    encoding = tiktoken.get_encoding('o200k_base')
    head = count(args.rev, encoding)
    total = sum(head.values())
    lines = ['## Plugin Hub token estimate', '']
    if args.limit and total <= args.limit:
        lines.append(f'**{k(total)}** of the {k(args.limit)} limit for automatic review '
                     f'({k(args.limit - total)} left).')
    elif args.limit:
        lines.append(f'**{k(total)}**, over the {k(args.limit)} limit for automatic review.')
    else:
        lines.append(f'**{k(total)}** tokens.')

    change = None
    if args.base:
        base = count(args.base, encoding)
        change = total - sum(base.values())
        lines += ['', f'This change: **{signed_k(change)}** (base {k(sum(base.values()))}).']
        deltas = sorted(((head.get(f, 0) - base.get(f, 0), f) for f in set(head) | set(base)),
                        key=lambda d: -abs(d[0]))
        deltas = [d for d in deltas if abs(d[0]) >= 50][:15]
        if deltas:
            lines += ['', '| File | Change |', '|---|---|']
            lines += [f'| `{f}` | {signed_k(d)} |' for d, f in deltas]

    if args.limit and total > args.limit:
        lines += ['', f'Over the limit by {k(total - args.limit)}: the Plugin Hub will not review this '
                      'automatically.']
    lines += ['', '<sub>Estimated from `src/main/java` reprinted by JavaParser without comments '
                  '(o200k); the hub bot reports its own figure.</sub>']

    report = '\n'.join(lines) + '\n'
    print(report)
    if args.markdown:
        with open(args.markdown, 'a') as out:
            out.write(report)
    if args.json:
        with open(args.json, 'w') as out:
            json.dump({'total': round(total), 'change': None if change is None else round(change),
                       'limit': args.limit}, out)
    if args.limit and total > args.limit:
        sys.exit(1)


if __name__ == '__main__':
    main()
