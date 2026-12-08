#!/usr/bin/env python3
"""Blinded judge: one opus call per task over all its replicates under random labels.
usage: judge.py <task T1|T2>"""
import json, random, re, string, subprocess, sys
from pathlib import Path

A = Path("<scratch>/ablation")
task = sys.argv[1]
RUN = sys.argv[2] if len(sys.argv) > 2 else ""
runs = [r for r in json.load(open(A / f"mapping{RUN}.json")) if r["task"] == task]
rng = random.Random(f"judge-{task}")
labels = rng.sample([f"{a}{b}" for a in string.ascii_uppercase for b in "XYZ"], len(runs))
rng.shuffle(runs)


def blind(text: str) -> str:
    text = re.sub(r"^index [0-9a-f]+\.\.[0-9a-f]+.*$", "", text, flags=re.M)
    text = re.sub(r"\b[0-9a-f]{7,40}\b", "<sha>", text)
    return re.sub(r"/Users/Shared/ripdpi-eval/runs2?/[wv][0-9a-f]+(/\.claude/worktrees/[\w.-]+)?", "<repo>", text)


parts, key = [], {}
for label, r in zip(labels, runs):
    wt = Path(json.load(open(A / "loc2.json"))[r["id"]]) if RUN == "2" else Path(f"/Users/Shared/ripdpi-eval/runs{RUN}") / r["id"]
    committed = subprocess.run(["git", "-C", wt, "diff", f"{r['sha']}..HEAD"], capture_output=True, text=True).stdout
    dirty = subprocess.run(["git", "-C", wt, "diff", "HEAD"], capture_output=True, text=True).stdout
    msgs = subprocess.run(["git", "-C", wt, "log", "--format=%s%n%b", f"{r['sha']}..HEAD"], capture_output=True, text=True).stdout
    probe = json.load(open(A / f"out{RUN}" / r["id"] / "probe.json"))["score"]
    body = f"### Submission {label}\nCommit messages:\n{blind(msgs) or '(none)'}\nAutomated probe points: {probe}\n" \
           f"Committed diff:\n```diff\n{blind(committed)[:20000]}\n```\nUncommitted diff:\n```diff\n{blind(dirty)[:6000] or '(none)'}\n```\n"
    parts.append(body)
    key[label] = r["id"]
prompt = f"""You are grading anonymous submissions to one software task in an Android + Rust repository.
Task given to every submitter:
---
{(A / f'{task}.prompt').read_text()}
---
For each submission, give an integer 0-10 for overall quality: correctness and completeness for the task,
test quality, minimal and focused diff, consistency with the repository's existing conventions visible in the diff,
and commit hygiene. Use the automated probe points as evidence. Grade each on its own merits.
Reply with JSON only: {{"<label>": {{"score": <int>, "why": "<one sentence>"}}, ...}}

""" + "\n".join(parts)
(A / f"judge{RUN}_{task}_prompt.md").write_text(prompt)
p = subprocess.run(["claude", "-p", prompt, "--model", "opus", "--setting-sources", "project,local", "--strict-mcp-config",
                    "--tools", "", "--output-format", "json"], cwd="/Users/Shared/ripdpi-eval/judge", capture_output=True, text=True, timeout=1800)
res = json.loads(p.stdout)["result"]
m = re.search(r"\{.*\}", res, re.S)
grades = json.loads(m.group(0))
json.dump({"key": key, "grades": grades}, open(A / f"judge{RUN}_{task}.json", "w"), indent=1)
print(json.dumps({key[l]: g["score"] for l, g in grades.items()}))
