# -*- coding: utf-8 -*-
"""Risultati di riferimento della versione desktop (src/app/app.py) per il test di parita'
del port Kotlin (android/core/src/test/.../ParityTest.kt).

Uso:  PII_MODEL_DIR=<cartella modello> python android/parity/reference.py <out.json>

Per ogni testo del corpus (android/parity/corpus.json + tests/fixtures_economico_giuridiche.jsonl)
salva, con offset in CODE POINT (gli indici di Python):
  - regex:  detect_regex(text)
  - model:  detect_model(text)  (span grezze del modello, prima della fusione)
  - analyze con nessun tag escluso e con AMOUNT/DATE/TIME esclusi:
            testo anonimizzato + entita' finali (label, start, end, placeholder)
"""
import json
import os
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "src" / "app"))
os.environ.setdefault("PII_BACKEND", "onnx")

import app  # noqa: E402  (carica il modello)

CONFIGS = {"all": [], "keep_amount_date_time": ["AMOUNT", "DATE", "TIME"]}


def texts():
    out = json.loads((ROOT / "android" / "parity" / "corpus.json").read_text(encoding="utf-8"))
    fx = ROOT / "tests" / "fixtures_economico_giuridiche.jsonl"
    if fx.is_file():
        for line in fx.read_text(encoding="utf-8").splitlines():
            if line.strip():
                out.append(json.loads(line)["source_text"])
    return out


def spans_of(result, text):
    ents, pos = [], 0
    for seg in result["segments"]:
        if "label" in seg:
            n = len(seg["t"])
            ents.append({"label": seg["label"], "start": pos, "end": pos + n, "ph": seg["ph"]})
            pos += n
        else:
            pos += len(seg["t"])
    assert pos == len(text)
    return ents


def main(out_path):
    cases = []
    for text in texts():
        case = {
            "text": text,
            "regex": [{"label": e["label"], "start": e["start"], "end": e["end"],
                       "validated": e["validated"]} for e in app.detect_regex(text)],
            "model": [{"label": e["label"], "start": e["start"], "end": e["end"]}
                      for e in app.detect_model(text)[0]],
            "analyze": {},
        }
        for name, excl in CONFIGS.items():
            r = app.analyze(text, excluded=excl, mapping_enabled=True)
            case["analyze"][name] = {
                "excluded": excl,
                "anonymized_text": r["anonymized_text"],
                "entities": spans_of(r, text),
            }
        cases.append(case)
    Path(out_path).write_text(json.dumps(cases, ensure_ascii=False, indent=1), encoding="utf-8")
    print(f"{len(cases)} casi scritti in {out_path}")


if __name__ == "__main__":
    main(sys.argv[1])
