#!/usr/bin/env python3
"""Builds the keyboard's word list (assets/words_en.txt) and how names are written (assets/casing_en.txt).

Sources, kept as derived files in tools/lexicon/ so a build needs neither download:
  wordfreq_en.tsv           word<TAB>zipf, from wordfreq's "large" English list (frozen since 2024;
                            CC BY-SA 4.0). Exported once with --wordfreq (needs `pip install wordfreq`).
  wiktionary_casing_en.tsv  how names, places, brands and abbreviations are written, from Wiktionary
                            via kaikki.org's English extracts (CC BY-SA 4.0): proper names, phrases and
                            adjectives for written forms, nouns and adverbs for abbreviations, and every
                            part's lowercase entries to tell an ordinary word from a name.
                            Fetched with --wiktionary, and by --refresh when older than its limit.
  casing_overrides.txt      our own, over Wiktionary's: "Canadian" (as Wiktionary's, only where the
                            lowercase form isn't an ordinary word), "!I'm" (always), "-ok" (kept lowercase).
  sources.json              what was used, and when.

The word list keeps the keyboard's 0-255 frequency scale (about 47.6 a power of ten: 47.649 * zipf
- 113.388, fitted to the scale words_en.txt has always had; autocorrect's thresholds are tuned to it). wordfreq's rarer words (zipf 1.5 to 2.35) join only when the
spelling list, Wiktionary's names or our modern list vouch for them (the tail also holds
misspellings, "agian"), at frequencies 1 to 10: swipeable and completable, never overruling a typed word.

  scripts/build-lexicon.py --wordfreq      export wordfreq (once), then merge
  scripts/build-lexicon.py --wiktionary    fetch Wiktionary's extracts, then merge
  scripts/build-lexicon.py --merge         rebuild the assets from tools/lexicon/
  scripts/build-lexicon.py --refresh 90    fetch and merge only if Wiktionary's data is over 90 days old
                                           (what a release build runs; never fails the build)
"""
import argparse
import datetime
import gzip
import json
import re
import shutil
import sys
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
LEX = ROOT / "tools/lexicon"
ASSETS = ROOT / "app/src/main/assets"
CACHE = ROOT / "build/lexicon-cache"
WORDFREQ = LEX / "wordfreq_en.tsv"
WIKTIONARY = LEX / "wiktionary_casing_en.tsv"
OVERRIDES = LEX / "casing_overrides.txt"
SOURCES = LEX / "sources.json"
KAIKKI = "https://kaikki.org/dictionary/English/pos-{pos}/kaikki.org-dictionary-English-by-pos-{pos}.jsonl.gz"
KAIKKI_PARTS = ("name", "phrase", "adj", "noun", "adv")
AGENT = "voicebar-lexicon-build"

TAIL_ZIPF = 1.5          # the rarest wordfreq words kept at all
SCALE_ZIPF = 2.38        # where the 0-255 scale starts (SCALE * zipf + OFFSET = 0)
SCALE, OFFSET = 47.649, -113.388  # the scale words_en.txt has always had (fitted: 97% exact, all within 1)
WORD = re.compile(r"^[a-z]+(?:'[a-z]+)?$")
CASED = re.compile(r"^[A-Za-z]+(?:'[A-Za-z]+)?$")
SHORT_FORMS = {"initialism", "abbreviation", "acronym"}


def today():
    return datetime.date.today().isoformat()


def sources():
    return json.loads(SOURCES.read_text()) if SOURCES.exists() else {}


def save_sources(s):
    SOURCES.write_text(json.dumps(s, indent=2, sort_keys=True) + "\n")


def export_wordfreq():
    import wordfreq  # only this step needs it
    rows = []
    for w in wordfreq.iter_wordlist("en", wordlist="large"):
        if not WORD.match(w):
            continue
        z = wordfreq.zipf_frequency(w, "en", wordlist="large")
        if z < TAIL_ZIPF:
            break
        rows.append(f"{w}\t{z:.2f}")
    LEX.mkdir(parents=True, exist_ok=True)
    WORDFREQ.write_text("\n".join(rows) + "\n")
    s = sources()
    s["wordfreq"] = {"list": "en large", "min_zipf": TAIL_ZIPF, "exported": today(), "words": len(rows),
                     "license": "CC BY-SA 4.0", "url": "https://github.com/rspeer/wordfreq"}
    save_sources(s)
    print(f"wordfreq: {len(rows)} words -> {WORDFREQ.relative_to(ROOT)}")


def fetch_wiktionary(cached=False):
    CACHE.mkdir(parents=True, exist_ok=True)
    fetched = {}
    for pos in KAIKKI_PARTS:
        if cached and (CACHE / f"{pos}.jsonl.gz").exists():
            continue
        url = KAIKKI.format(pos=pos)
        req = urllib.request.Request(url, headers={"User-Agent": AGENT})
        part = CACHE / f"{pos}.jsonl.gz.part"
        with urllib.request.urlopen(req, timeout=120) as r, open(part, "wb") as out:
            shutil.copyfileobj(r, out, 1 << 20)
            fetched[pos] = r.headers.get("Last-Modified", "")
        part.replace(CACHE / f"{pos}.jsonl.gz")  # only a whole file replaces the one we had
    # Each written form's weight, summed over Wiktionary's entries for it: its senses, a given name
    # or surname one more (so "Eric", not the acronym "ERIC"), capitals breaking a tie ("NASA" over
    # "Nasa"). Names, phrases and adjectives give every capitalized form ("London", "FYI", "British");
    # nouns and adverbs only their abbreviations ("ASAP", "HTML"). Every part's lowercase entries
    # count against a capital: a word whose lowercase senses are as many is ordinary ("carb", "bro").
    forms = {}
    lower = {}
    for pos in KAIKKI_PARTS:
        every_capital = pos in ("name", "phrase", "adj")
        with gzip.open(CACHE / f"{pos}.jsonl.gz", "rt", encoding="utf-8") as f:
            for line in f:
                e = json.loads(line)
                w = e.get("word", "")
                if len(w) < 2 or not CASED.match(w):
                    continue
                senses = e.get("senses", [])
                if w.islower():
                    lower[w] = lower.get(w, 0) + len(senses)
                    continue
                short = any(SHORT_FORMS & set(sense.get("tags", [])) for sense in senses)
                if not every_capital and not short:
                    continue
                named = any("given name" in g or "surname" in g for sense in senses for g in sense.get("glosses", []))
                score = len(senses) + (1 if named else 0) + (0.5 if short and w.isupper() else 0)
                ws = forms.setdefault(w.lower(), {})
                ws[w] = ws.get(w, 0) + score
    best = {}
    for key, ws in forms.items():
        form, score = max(ws.items(), key=lambda kv: (kv[1], kv[0].isupper()))
        if lower.get(key, 0) < score:
            best[key] = form
    LEX.mkdir(parents=True, exist_ok=True)
    WIKTIONARY.write_text("\n".join(sorted(best.values())) + "\n")
    s = sources()
    s["wiktionary"] = {"via": "kaikki.org", "parts": list(KAIKKI_PARTS), "fetched": today(), "last_modified": fetched,
                       "forms": len(best), "license": "CC BY-SA 4.0", "url": "https://kaikki.org/dictionary/English/"}
    save_sources(s)
    print(f"wiktionary: {len(best)} written forms -> {WIKTIONARY.relative_to(ROOT)}")


def merge():
    spelling = {l.strip().lower() for l in (ASSETS / "spelling_en.txt").read_text().splitlines() if l.strip()}
    zipf = {}
    for l in WORDFREQ.read_text().splitlines():
        w, z = l.split("\t")
        zipf[w] = float(z)
    modern = {}
    for l in (ASSETS / "words_modern_en.txt").read_text().splitlines():
        if "\t" in l:
            w, f = l.split("\t")
            modern[w.lower()] = (w, int(f))
    # how words are written: Wiktionary's, where the lowercase form isn't an ordinary word too,
    # then our overrides on top (they win, ordinary word or not)
    cased = {}
    forced = set()  # "!" forms: written so even where the lowercase is an ordinary word (marked "!" in the asset too)
    if WIKTIONARY.exists():
        for form in WIKTIONARY.read_text().splitlines():
            k = form.lower()
            # short words ("de", "ll", "op") are too often something else: only our overrides write those
            if form and len(k) >= 4 and k not in spelling and (k in zipf or k in modern):
                cased[k] = form
    for line in OVERRIDES.read_text().splitlines():
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        if line.startswith("-"):
            cased.pop(line[1:].lower(), None)
        elif line.startswith("!"):
            cased[line[1:].lower()] = line[1:]
            forced.add(line[1:].lower())
        elif line.lower() not in spelling:
            cased[line.lower()] = line
    rows = []
    for w, z in zipf.items():
        if z >= SCALE_ZIPF:
            f = max(1, min(255, round(SCALE * z + OFFSET)))
        elif w in spelling or w in cased or w in modern:
            f = 1 + round(9 * (z - TAIL_ZIPF) / (SCALE_ZIPF - TAIL_ZIPF))
        else:
            continue
        if w in modern:
            f = max(f, modern[w][1])
        rows.append((cased.get(w, w), f))
    seen = {w.lower() for w, _ in rows}
    rows += [(form, f) for k, (form, f) in modern.items() if k not in seen]
    (ASSETS / "words_en.txt").write_text("".join(f"{w}\t{f}\n" for w, f in rows))
    header = ("# How a word is written when typed in lowercase: names, places, brands and abbreviations.\n"
              "# Built by scripts/build-lexicon.py from Wiktionary (via kaikki.org, CC BY-SA 4.0) and\n"
              "# tools/lexicon/casing_overrides.txt. Used only when the lowercase form isn't an ordinary word too,\n"
              "# except a form marked \"!\", used always.\n")
    listed = {w.lower() for w, _ in rows}
    (ASSETS / "casing_en.txt").write_text(header + "".join(("!" if k in forced else "") + f + "\n" for k, f in sorted(cased.items()) if k in listed))
    print(f"merged: {len(rows)} words -> assets/words_en.txt, {sum(1 for k in cased if k in listed)} written forms -> assets/casing_en.txt")


def stale(days):
    fetched = sources().get("wiktionary", {}).get("fetched")
    if not fetched or not WIKTIONARY.exists():
        return True
    return (datetime.date.today() - datetime.date.fromisoformat(fetched)).days > days


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--wordfreq", action="store_true")
    p.add_argument("--wiktionary", action="store_true")
    p.add_argument("--merge", action="store_true")
    p.add_argument("--cached", action="store_true", help="with --wiktionary: use extracts already in build/lexicon-cache")
    p.add_argument("--refresh", type=int, metavar="DAYS")
    a = p.parse_args()
    if a.refresh is not None:
        if not stale(a.refresh):
            print(f"lexicon: Wiktionary's names fetched {sources()['wiktionary']['fetched']}, under {a.refresh} days old")
            return
        try:
            fetch_wiktionary()
            merge()
        except Exception as e:  # a release build goes on with the names it has
            print(f"lexicon: couldn't refresh Wiktionary's names ({e}); keeping the current ones", file=sys.stderr)
        return
    if a.wordfreq:
        export_wordfreq()
    if a.wiktionary:
        fetch_wiktionary(cached=a.cached)
    if a.wordfreq or a.wiktionary or a.merge:
        merge()
    else:
        p.print_help()


if __name__ == "__main__":
    main()
