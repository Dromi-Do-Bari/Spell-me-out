"""Fetch the Tatoeba training samples. See corpus.md for sources and licensing."""

import argparse
import bz2
from hashlib import sha256
from pathlib import Path
import re
import unicodedata
from urllib.request import urlopen

SNAPSHOTS = {
    'rus': '181b90d39926bc991fb90c8cb616e09fb6f8d0157e5190d653752af0e59515e2',
    'eng': 'e6e5569bfd078aed816ad7670333e4241b59373014a39783a347d232e7b4d7f3',
}
ALPHABET = {
    'rus': re.compile(r"[а-яёА-ЯЁ ,.!?:;\-]+"),
    'eng': re.compile(r"[a-zA-Z ',.!?:;\-]+"),
}
# Avoid overrepresenting the placeholder names in translation exercises.
NAMES = re.compile(r"\b(?:Tom|Mary|Том(?:а|у|ом|е)?|Мэри)\b")


def prepare(lang, out, accept_update):
    source = out / f'{lang}-detail.bz2'
    url = f'https://downloads.tatoeba.org/exports/per_language/{lang}/{lang}_sentences_detailed.tsv.bz2'
    if not source.exists():
        with urlopen(url, timeout=120) as response:
            data = response.read()
        source.write_bytes(data)
    digest = sha256(source.read_bytes()).hexdigest()
    print(lang, digest, flush=True)
    if not accept_update and digest != SNAPSHOTS[lang]:
        raise ValueError(f'Check {source} against {url} before using a newer export.')
    authors = set()
    seen = set()
    base = out / f'spell-{lang[:2]}'
    tmp = base.with_suffix('.tmp')
    with bz2.open(source, 'rt', encoding='utf-8') as lines, tmp.open('w', encoding='utf-8') as sample:
        for record in lines:
            _, code, text, author, *_ = record.split('\t')
            if code != lang or author in ('', r'\N'):
                continue
            text = ' '.join(unicodedata.normalize('NFC', text).replace('’', "'").split())
            if not (5 <= len(text) <= 120 and ' ' in text and ALPHABET[lang].fullmatch(text)):
                continue
            if NAMES.search(text) or text.lower() in seen:
                continue
            seen.add(text.lower())
            authors.add(author)
            print(text, file=sample)
            if len(seen) == 300000:
                break
    tmp.replace(base.with_suffix('.txt'))
    base.with_suffix('.authors').write_text(', '.join(sorted(authors)) + '\n', encoding='utf-8')
    print(lang, len(seen), 'lines', len(authors), 'contributors', flush=True)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--out', type=Path, default=Path('/tmp'))
    parser.add_argument('--accept-update', action='store_true', help='Allow a newer Tatoeba dump')
    args = parser.parse_args()
    args.out.mkdir(exist_ok=True, parents=True)
    for language in SNAPSHOTS:
        prepare(language, args.out, args.accept_update)
