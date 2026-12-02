"""Checks the Play Console "What's new" texts in a release notes file: every language present, each under 500 characters.

Usage: python docs/release-notes/check_lengths.py docs/release-notes/2.1.0.md
"""
import re
import sys

PLAY_LIMIT = 500
LANGUAGES = ["en-US", "tr-TR", "de-DE", "es-ES", "fr-FR", "it-IT"]


def main(path: str) -> int:
    text = open(path, encoding="utf-8").read()
    block = text.split("<!-- play-notes:start -->", 1)[1].split("<!-- play-notes:end -->", 1)[0]
    found = dict(re.findall(r"<([a-z]{2}-[A-Z]{2})>\n(.*?)\n</\1>", block, re.S))
    ok = True
    for lang in LANGUAGES:
        note = found.get(lang)
        if note is None:
            print(f"{lang}: MISSING")
            ok = False
            continue
        print(f"{lang}: {len(note)} characters")
        if len(note) > PLAY_LIMIT:
            print(f"  over the {PLAY_LIMIT}-character limit by {len(note) - PLAY_LIMIT}")
            ok = False
    extra = sorted(set(found) - set(LANGUAGES))
    if extra:
        print(f"unexpected languages: {extra}")
        ok = False
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1]))
