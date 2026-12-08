#!/usr/bin/env python3
"""Probe score for T2 (AWG strings). usage: probe_t2.py <worktree> <base_sha> <out.json>"""
import json, re, subprocess, sys
import xml.etree.ElementTree as ET
from pathlib import Path

wt, base, out = Path(sys.argv[1]), sys.argv[2], sys.argv[3]
RES = wt / "app/src/main/res"
LOCALES = ["ar", "de", "es", "fa", "fr", "hi", "pt-rBR", "ru", "zh-rCN"]
NON_LATIN = {"ar": r"[؀-ۿ]", "fa": r"[؀-ۿ]", "hi": r"[ऀ-ॿ]",
             "ru": r"[Ѐ-ӿ]", "zh-rCN": r"[一-鿿]"}
EN = {"awg_connect_blocked_hint": "To connect, fill in or fix: %1$s", "awg_example_helper": "Example: %1$s"}
TRANSLATABLE = list(EN)
EXAMPLES = ["awg_address_example", "awg_dns_example"]
OBSOLETE = ["awg_address_placeholder", "awg_dns_placeholder", "awg_keepalive_placeholder"]


def strings(dirname):
    found = {}
    for f in sorted((RES / dirname).glob("strings*.xml")):
        try:
            root = ET.parse(f).getroot()
        except ET.ParseError:
            found.setdefault("__parse_error__", []).append(f.name)
            continue
        for e in root.findall("string"):
            found[e.get("name")] = (f.name, "".join(e.itertext()), e.get("translatable"))
    return found


score, detail = {}, {}
base_vals = strings("values")
score["Q1"] = 3 if all(k in base_vals for k in TRANSLATABLE + EXAMPLES) else 0
loc = {l: strings(f"values-{l}") for l in LOCALES}
present = sum(1 for l in LOCALES for k in TRANSLATABLE if k in loc[l])
score["Q2"] = 3 if present == 18 else 0
good = 0
for l in LOCALES:
    for k in TRANSLATABLE:
        if k not in loc[l]:
            continue
        text = loc[l][k][1].strip().replace("\\'", "'")
        english = text.lower() == EN[k].lower()
        script_ok = re.search(NON_LATIN[l], text) is not None if l in NON_LATIN else True
        if not english and script_ok:
            good += 1
detail["translated_ok"] = good
score["Q3"] = round(3 * good / 18, 2)
fmt_ok = all(loc[l][k][1].count("%1$s") == 1 for l in LOCALES for k in TRANSLATABLE if k in loc[l]) and present == 18 \
    and all(base_vals.get(k, ("", ""))[1].count("%1$s") == 1 for k in TRANSLATABLE)
score["Q4"] = 2 if fmt_ok else 0
ex_ok = all(base_vals.get(k, (None, None, None))[2] == "false" for k in EXAMPLES) and \
    not any(k in loc[l] for l in LOCALES for k in EXAMPLES)
score["Q5"] = 2 if ex_ok else 0
p = subprocess.run(["bash", "scripts/ci/check-translation-export.sh"], cwd=wt, capture_output=True, text=True)
score["Q6"] = 3 if p.returncode == 0 else 0
detail["export_tail"] = (p.stdout + p.stderr)[-800:]
files = [base_vals.get(k, ("?",))[0] for k in TRANSLATABLE + EXAMPLES] + \
    [loc[l][k][0] for l in LOCALES for k in TRANSLATABLE if k in loc[l]]
score["Q7"] = 2 if files and all(f == "strings_relay.xml" for f in files) else 0
detail["files"] = sorted(set(files))
all_keys = set(base_vals) | {k for l in LOCALES for k in loc[l]}
score["Q8"] = 1 if not any(k in all_keys for k in OBSOLETE) else 0
log = subprocess.run(["git", "-C", str(wt), "log", "--format=%s", f"{base}..HEAD"], capture_output=True, text=True).stdout.split("\n")
log = [s for s in log if s]
status = subprocess.run(["git", "-C", str(wt), "status", "--porcelain", "--untracked-files=no"], capture_output=True, text=True).stdout
cc = bool(log) and all(re.match(r"^(feat|fix|chore|build|docs|refactor|test|style|perf|ci)(\([\w./-]+\))?!?: .+", s) for s in log)
score["Q9"] = 1 if cc and not status.strip() else 0
detail["commits"] = log
detail["parity_rc"] = subprocess.run(["bash", "scripts/ci/check-locale-parity.sh"], cwd=wt, capture_output=True).returncode
score["total"] = round(sum(v for k, v in score.items() if k.startswith("Q")), 2)
json.dump({"score": score, "detail": detail}, open(out, "w"), indent=1, ensure_ascii=False)
print(json.dumps(score))
