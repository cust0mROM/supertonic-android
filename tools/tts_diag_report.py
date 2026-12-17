#!/usr/bin/env python3
"""Find words the system TTS engine dropped or garbled.

Transcribes each recorded line and compares it with the text the engine was given.

  pip install faster-whisper
  python tts_diag_report.py tts_diag/

Writes report.csv next to log.jsonl, worst lines first.
"""
import argparse
import csv
import difflib
import json
import re
import unicodedata
from pathlib import Path

NO_SPACES = {"ja"}  # Compared character by character.


def tokens(text, lang):
    text = unicodedata.normalize("NFKC", text).lower().replace("\u2019", "'")
    text = re.sub(r"(?<=\w)'(?=\w)", "", text)  # don't -> dont
    if lang in NO_SPACES:
        return [c for c in text if c.isalnum()]
    return re.findall(r"\w+", text)


def compare(expected, heard, lang):
    """Return (missing, extra, swapped, share of expected tokens that were wrong)."""
    a, b = tokens(expected, lang), tokens(heard, lang)
    sep = "" if lang in NO_SPACES else " "
    missing, extra, swapped, wrong = [], [], [], 0
    for op, i1, i2, j1, j2 in difflib.SequenceMatcher(None, a, b, autojunk=False).get_opcodes():
        if op == "delete":
            missing.append(sep.join(a[i1:i2]))
            wrong += i2 - i1
        elif op == "insert":
            extra.append(sep.join(b[j1:j2]))
        elif op == "replace":
            swapped.append(f"{sep.join(a[i1:i2])} -> {sep.join(b[j1:j2])}")
            wrong += i2 - i1
    return missing, extra, swapped, wrong / max(1, len(a))


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("folder", type=Path)
    ap.add_argument("--model", default="small", help="Whisper model (default: small)")
    ap.add_argument("--device", default="cpu", choices=["cpu", "cuda"])
    ap.add_argument("--which", default="1x", choices=["1x", "out"],
                    help="1x: what the model said. out: what you heard, after the speed change")
    args = ap.parse_args()

    from faster_whisper import WhisperModel

    model = WhisperModel(args.model, device=args.device,
                         compute_type="float16" if args.device == "cuda" else "int8")
    rows = []
    with open(args.folder / "log.jsonl", encoding="utf-8") as log:
        entries = [json.loads(line) for line in log if line.strip()]
    for e in entries:
        row = {"id": e["id"], "status": e["status"], "error": "", "missing": "", "swapped": "", "extra": "",
               "chars": e["chars"], "speed": round(e["speed"], 2), "steps": e["steps"], "lang": e["lang"],
               "synth_ms": e["synth_ms"], "rtf_1x": round(e["rtf_1x"], 3) if e["rtf_1x"] else "",
               "expected": e["spoken_text"], "heard": ""}
        wav = args.folder / f"{e['id']}_{args.which}.wav"
        if e["status"] == "ok" and wav.exists():
            segments, _ = model.transcribe(str(wav), language=e["lang"], beam_size=5,
                                           condition_on_previous_text=False)
            heard = " ".join(s.text.strip() for s in segments)
            missing, extra, swapped, error = compare(e["spoken_text"], heard, e["lang"])
            row.update(error=round(error, 3), missing=" | ".join(missing), extra=" | ".join(extra),
                       swapped=" | ".join(swapped), heard=heard)
        elif e["status"] == "no_audio":
            row.update(error=1.0, missing=e["spoken_text"])
        rows.append(row)

    if not rows:
        raise SystemExit("log.jsonl is empty")
    rows.sort(key=lambda r: r["error"] if r["error"] != "" else -1, reverse=True)
    out = args.folder / "report.csv"
    with open(out, "w", newline="", encoding="utf-8-sig") as f:
        writer = csv.DictWriter(f, fieldnames=rows[0].keys())
        writer.writeheader()
        writer.writerows(rows)

    checked = [r for r in rows if r["error"] != ""]
    if checked:
        bad = [r for r in checked if r["missing"]]
        print(f"{len(checked)} lines checked, {len(bad)} with missing words")
        for r in bad[:10]:
            print(f"  {r['id']}  {r['chars']} chars  missing: {r['missing'][:100]}")
    print(f"Full report: {out}")


if __name__ == "__main__":
    main()
