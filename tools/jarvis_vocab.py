"""Checks Jarvis's command words against the offline speech model and writes jarvis-vocab.txt.

Usage: python tools/jarvis_vocab.py <path to model-en-us> <words.txt>
words.txt: one word per line (JarvisTest prints the grammar's words on failure; or dump them from
JarvisCatalog().words()). Words the model doesn't know are printed and left out, and then
JarvisTest.everyWordIsInTheSpeechModel fails until the phrase is reworded.
The model is vosk-model-small-en-us-0.15 (Apache-2.0), the one in com.alphacephei:vosk-model-en:0.3.32.
"""
import sys

import vosk


def main() -> int:
    model_dir, words_file = sys.argv[1], sys.argv[2]
    vosk.SetLogLevel(-1)
    model = vosk.Model(model_dir)
    words = sorted({w.strip() for w in open(words_file, encoding="utf-8") if w.strip()})
    known = [w for w in words if model.vosk_model_find_word(w) >= 0]
    for w in sorted(set(words) - set(known)):
        print("NOT IN MODEL:", w)
    out = "core/src/test/resources/jarvis-vocab.txt"
    with open(out, "w", encoding="utf-8") as f:
        f.write("\n".join(known) + "\n")
    print(f"{len(known)} of {len(words)} words known; wrote {out}")
    return 0 if len(known) == len(words) else 1


if __name__ == "__main__":
    raise SystemExit(main())
