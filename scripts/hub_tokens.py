#!/usr/bin/env python3
"""Estimate the plugin's size as the RuneLite Plugin Hub reviewer counts it.

The hub's reviewer bot skips automatic review for plugins over 200k tokens. It
counts plugin source only: comments, resources, test sources and the readme do
not count. The bot is closed source, so this script estimates its figure: the
cl100k token count of comment-stripped src/main/java, scaled by 0.967. That
matches every count the bot has reported for this plugin to within about 1k.

Usage:
  hub_tokens.py [REV]                 print the estimate for REV (default HEAD)
  hub_tokens.py --base BASE [REV]     also print what REV adds over BASE
  --limit N                           exit 1 when REV is over N tokens
  --markdown FILE                     append a markdown report to FILE
  --json FILE                         write the total, the change and the limit to FILE

Needs tiktoken (pip install tiktoken).
"""
import argparse
import json
import subprocess
import sys

import tiktoken

SCALE = 0.967
SOURCE_ROOT = 'src/main/java'


def strip_comments(src):
    """Drops // and /* */ comments, leaving string, char and text-block literals intact."""
    out = []
    i, n = 0, len(src)
    while i < n:
        if src.startswith('"""', i):
            j = src.find('"""', i + 3)
            j = n if j < 0 else j + 3
            out.append(src[i:j])
            i = j
        elif src[i] in '"\'':
            quote, j = src[i], i + 1
            while j < n and src[j] != quote:
                j += 2 if src[j] == '\\' else 1
            out.append(src[i:j + 1])
            i = j + 1
        elif src.startswith('//', i):
            j = src.find('\n', i)
            i = n if j < 0 else j
        elif src.startswith('/*', i):
            j = src.find('*/', i + 2)
            i = n if j < 0 else j + 2
        else:
            out.append(src[i])
            i += 1
    return ''.join(out)


def count(rev, encoding):
    """Estimated tokens per source file at rev."""
    files = subprocess.check_output(
        ['git', 'ls-tree', '-r', '--name-only', rev, '--', SOURCE_ROOT], text=True).split()
    result = {}
    for path in files:
        if path.endswith('.java'):
            text = subprocess.check_output(['git', 'show', f'{rev}:{path}'], text=True)
            tokens = len(encoding.encode(strip_comments(text), disallowed_special=()))
            result[path[len(SOURCE_ROOT) + 1:]] = tokens * SCALE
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

    encoding = tiktoken.get_encoding('cl100k_base')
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
    lines += ['', '<sub>Estimated from comment-stripped `src/main/java` (cl100k × 0.967); '
                  'the hub bot reports its own figure.</sub>']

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
