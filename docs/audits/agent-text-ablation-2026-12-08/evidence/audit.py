#!/usr/bin/env python3
"""Leak and usage audit over replicate stream-json transcripts. Writes audit.json and prints a summary."""
import collections, json, re
from pathlib import Path

A = Path("<scratch>/ablation")
TEXT = re.compile(r"(AGENTS\.md|CLAUDE\.md|DESIGN\.md|\.claude/rules/[\w.-]+|\.agents/skills/[\w-]+|\.claude/skills/[\w-]+"
                  r"|\.github/skills/[\w-]+|\.claude/agents/[\w.-]+|\.codex/agents/[\w.-]+|docs/[\w./-]+\.md)")
import sys
RUN = sys.argv[1] if len(sys.argv) > 1 else ""
runs = json.load(open(A / f"mapping{RUN}.json"))
OUTD = A / f"out{RUN}"
report = {}
for r in runs:
    f = OUTD / r["id"] / "stream.jsonl"
    opened, skills, leaks, subagents = collections.Counter(), [], [], []
    cost = turns = None
    tools = collections.Counter()
    sys_skills = None
    skill_dirs = set(re.findall(r"Base directory for this skill: ([^\\\"]+)", f.read_text(errors="ignore"))) if f.exists() else set()
    leaks += [d for d in skill_dirs if d.startswith("<repo>")]
    listed_agents = None
    if f.exists():
        for line in f.open(errors="ignore"):
            try:
                o = json.loads(line)
            except json.JSONDecodeError:
                continue
            if o.get("type") == "system" and o.get("subtype") == "init":
                sys_skills = len(o.get("skills", []) or o.get("slash_commands", [])); listed_agents = len(o.get("agents", []))
            if o.get("type") == "result":
                cost = max(cost or 0, o.get("total_cost_usd") or 0); turns = (turns or 0) + (o.get("num_turns") or 0)
            msg = o.get("message")
            for b in (msg.get("content") or [] if isinstance(msg, dict) else []):
                if not isinstance(b, dict) or b.get("type") != "tool_use":
                    continue
                name, inp = b.get("name"), b.get("input", {})
                tools[name] += 1
                s = json.dumps(inp)
                if name == "Skill":
                    skills.append(inp.get("skill"))
                if name in ("Agent", "Task"):
                    subagents.append(inp.get("subagent_type"))
                if "<repo>" in s:
                    leaks.append(s[:200])
                if name in ("Read", "Bash", "Grep", "Glob"):
                    for m in set(TEXT.findall(s)):
                        opened[m.replace(".claude/skills/", ".agents/skills/").replace(".github/skills/", ".agents/skills/")] += 1
    report[r["id"]] = dict(task=r["task"], cond=r["cond"], rep=r["rep"], cost=cost, turns=turns, skills=skills,
                           subagents=subagents, opened=dict(opened), leaks=leaks, tools=dict(tools), listed_skills=sys_skills, listed_agents=listed_agents, skill_dirs=sorted(skill_dirs))
json.dump(report, open(A / f"audit{RUN}.json", "w"), indent=1)
for k, v in sorted(report.items(), key=lambda kv: (kv[1]["task"], kv[1]["cond"], kv[1]["rep"])):
    print(v["task"], v["cond"], v["rep"], k, f"cost={v['cost']}", f"turns={v['turns']}", "skills=", v["skills"],
          "sub=", v["subagents"], "leaks=", len(v["leaks"]), "listed=", v["listed_skills"], v["listed_agents"], "opened=", sorted(v["opened"]))
