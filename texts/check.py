#!/usr/bin/env python3
"""Stops the build when a text of the app has no translation: python3 texts/check.py

It reads app/src/main/assets/texts.txt and compares it with the string literals of the Kotlin sources and of the C++ core.
What is no text for people stands in texts/ignore.txt, one literal per line."""
import glob, os, re, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
LANGUAGES = ['en', 'sk', 'cs', 'de', 'fr']
FORMS = {'sk': 3, 'cs': 3, 'de': 2, 'fr': 2}
HOLE = re.compile(r'\{\d\}')

def literals(s, kotlin):
    """(start, end, parts) of the string literals, also of those inside the values of others; a value in a literal is None in parts"""
    out = []
    char = re.compile(r"'(\\u[0-9a-fA-F]{4}|\\.|[^\\'])'")
    def string(i):
        start, parts = i, ['']
        i += 1
        while s[i] != '"':
            if s[i] == '\\': parts[-1] += s[i:i + 2]; i += 2
            elif kotlin and s.startswith('${', i):
                i, depth = i + 2, 1
                while depth:
                    if s[i] == '"': i = string(i); continue
                    m = char.match(s, i)
                    if m: i = m.end(); continue
                    depth += (s[i] == '{') - (s[i] == '}'); i += 1
                parts += [None, '']
            elif kotlin and s[i] == '$' and re.match(r'[A-Za-z_]', s[i + 1]):
                i += 1 + re.match(r'\w+', s[i + 1:]).end(); parts += [None, '']
            else: parts[-1] += s[i]; i += 1
        out.append((start, i + 1, parts))
        return i + 1
    i = 0
    while i < len(s):
        if s.startswith('//', i): i = s.find('\n', i) % (len(s) + 1)
        elif s.startswith('/*', i): i = s.index('*/', i) + 2
        elif kotlin and s.startswith('"""', i): i = s.index('"""', i + 3) + 3
        elif not kotlin and s.startswith('R"(', i): i = s.index(')"', i) + 2
        elif s[i] == '"': i = string(i)
        else:
            m = char.match(s, i)
            i = m.end() if m else i + 1
    return sorted(out, key=lambda x: x[0])

def plain(text): return re.sub(r'\\(.)', lambda m: {'n': '\n', 't': '\t', 'r': '\r', 'x': ' '}.get(m[1], m[1]), text)
def line(text): return re.sub(r'\s+', ' ', text).strip()
def read(path):
    with open(path, encoding='utf-8') as f: return f.read()

def main():
    wrong = []
    rows, core, section = {}, {}, ''
    for n, row in enumerate(read(ROOT + '/app/src/main/assets/texts.txt').splitlines(), 1):
        if row.startswith('#') or not row: section = row or section; continue
        cells = row.split(' | ')
        def bad(why): wrong.append(f'texts.txt:{n}: {why}: {row[:100]}')
        if len(cells) != len(LANGUAGES) or any(c != c.strip() or not c for c in cells): bad('needs a text for each of ' + ', '.join(LANGUAGES)); continue
        into = core if section.startswith('# core') else rows
        if cells[0] in into: bad('is there twice')
        into[cells[0]] = n
        holes = set(HOLE.findall(cells[0]))
        for code, cell in list(zip(LANGUAGES, cells))[1:]:
            forms = cell.split(' ~ ')
            if len(forms) not in (1, FORMS[code]): bad(f'{code} needs {FORMS[code]} forms')
            if any(set(HOLE.findall(f)) != holes for f in forms): bad(f'{code} has other values than English')
    ignored = set(read(ROOT + '/texts/ignore.txt').splitlines())
    names = {k.replace('@tree', '') for k in rows}
    said = {k.replace('@tree', '') for k in core}
    seen, used = set(), set()

    for path in sorted(glob.glob(ROOT + '/app/src/main/java/**/*.kt', recursive=True)):
        s, file = read(path), os.path.basename(path)
        for a, _, parts in literals(s, True):
            text = plain('{}'.join(p for p in parts if p is not None))
            used.add(text)
            if text in names or text in said or line(text) in ignored: continue
            # what looks like a text: a capital letter or several words. A first argument of tr() always is one.
            if s[max(0, a - 3):a] != 'tr(' and not re.search(r'[A-Z]|[a-z] [a-z]', text) or not re.search(r'[A-Za-z]{2}', text): continue
            if re.search(r'(trace|Suppress|SuppressLint)\($', s[max(0, a - 14):a]): continue
            wrong.append(f'{file}:{s.count(chr(10), 0, a) + 1}: has no translation: {line(text)}')

    version = re.search(r'versionName = "([^"]+)"', read(ROOT + '/app/build.gradle.kts'))[1]
    if f'"{version}" to listOf(' not in read(ROOT + '/app/src/main/java/io/github/g4uc/tabcad/kt/News.kt'):
        wrong.append(f'News.kt: does not say what is new in version {version}')

    whole = '\n'.join(said)
    for path in sorted(glob.glob(ROOT + '/core/**/*.cpp', recursive=True)):
        s, file = read(path), os.path.basename(path)
        if file in ('Export.cpp', 'Page.cpp', 'ShapeIO.cpp', 'Trace.cpp'): continue # they only write files
        for a, _, parts in literals(s, False):
            text = plain(parts[0]); seen.add(text)
            if text in said or line(text) in ignored or s[s.rfind('\n', 0, a) + 1:a].startswith('#include'): continue
            if not re.search(r'[A-Z][a-z]|[a-z]{2} [a-z]|[a-z]{2} $', text): continue
            if all(piece in whole for piece in re.split(r'%[.\d]*[a-z]', text)): continue
            wrong.append(f'{file}:{s.count(chr(10), 0, a) + 1}: the core says what has no translation: {line(text)}')

    if '-u' in sys.argv: # rows that nothing seems to use
        for k in rows:
            if k.replace('@tree', '') not in used: print('not in the code:', k)
        for k in core:
            if k.replace('@tree', '') not in seen | used and '{' not in k: print('not in the core:', k)
    for w in wrong: print(w, file=sys.stderr)
    print(f'{len(rows)} texts and {len(core)} messages of the core in {len(LANGUAGES)} languages, {len(wrong)} problems')
    return 1 if wrong else 0

if __name__ == '__main__': sys.exit(main())
