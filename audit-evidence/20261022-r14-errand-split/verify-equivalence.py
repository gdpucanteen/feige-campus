#!/usr/bin/env python3
"""Static equivalence check for the R-14 Errand split (original backup vs new files)."""
import re
import sys
import os

APP = r"C:\Users\Admin\Desktop\feige-campus\server-v2\feige-commerce\src\main\java\com\feige\v2\commerce\application"
HERE = os.path.dirname(os.path.abspath(__file__))
ORIG = os.path.join(HERE, "before", "ErrandApplicationService.java")
NEW_FILES = ["ErrandApplicationService.java", "ErrandServiceSupport.java", "ErrandLifecycleService.java",
             "ErrandCompletionService.java", "ErrandDisputeService.java", "ErrandSettlementService.java",
             "ErrandReadModelService.java"]


def strip_comments_strings(lines):
    out, in_block = [], False
    for line in lines:
        buf, i = [], 0
        while i < len(line):
            if in_block:
                if line.startswith("*/", i):
                    in_block, i = False, i + 2
                else:
                    i += 1
                continue
            if line.startswith("//", i):
                break
            if line.startswith("/*", i):
                in_block, i = True, i + 2
                continue
            ch = line[i]
            if ch in ('"', "'"):
                q, i = ch, i + 1
                while i < len(line):
                    if line[i] == "\\":
                        i += 2
                        continue
                    if line[i] == q:
                        i += 1
                        break
                    i += 1
                continue
            buf.append(ch)
            i += 1
        out.append("".join(buf))
    return out


def parse(path):
    lines = open(path, encoding="utf-8").read().split("\n")
    code = strip_comments_strings(lines)
    n = len(lines)
    depth_before = [0] * n
    depth = 0
    for i, c in enumerate(code):
        depth_before[i] = depth
        depth += c.count("{") - c.count("}")
    cls = None
    for i, l in enumerate(lines):
        s = l.strip()
        if re.match(r"^(public\s+|abstract\s+|final\s+)?(abstract\s+)?class\s+\w+", s):
            cls = i
            break
    body_end = n - 1
    members, seg_start, i = [], (cls or 0) + 1, (cls or 0) + 1
    while i < body_end:
        if depth_before[i] != 1 or not code[i].strip():
            i += 1
            continue
        base_depth, running, saw = depth_before[i], depth_before[i], False
        j = i
        while j < body_end:
            running += code[j].count("{") - code[j].count("}")
            if "{" in code[j]:
                saw = True
            if saw:
                if running == base_depth:
                    break
            elif code[j].rstrip().endswith(";"):
                break
            j += 1
        members.append({"text": "\n".join(lines[seg_start:j + 1]),
                        "code": "\n".join(code[seg_start:j + 1]),
                        "line": i + 1})
        i, seg_start = j + 1, j + 1
    return members


def decl_lines(m):
    lines = [l.strip() for l in m["code"].split("\n") if l.strip()]
    while lines and lines[0].startswith("@"):
        lines.pop(0)
    return lines


def first_line(m):
    dl = decl_lines(m)
    return dl[0] if dl else ""


def name_of(m):
    first = first_line(m)
    rec = re.search(r"\b(record|enum)\s+(\w+)", first)
    if rec:
        return ("type", rec.group(2))
    if "(" not in first.split("=")[0]:
        ids = re.findall(r"(\w+)\s*(?:=|;)", first)
        return ("field", ids[0] if ids else first[:30])
    flat = re.sub(r"\s+", " ", m["code"])
    mm = re.search(r"([A-Za-z_]\w*)\s*\(", flat)
    return ("method", mm.group(1) if mm else "?")


def flatten_sig(m):
    sig = " ".join(decl_lines(m))
    brace = sig.find("{")
    return re.sub(r"\s+", " ", (sig[:brace] if brace >= 0 else sig)).strip()


def norm_body(m):
    t = m["text"]
    t = t.replace("owner.metrics.", "metrics.").replace("owner.campusZones", "this.campusZones")
    t = t.replace("owner.slaTasks", "slaTasks")
    return re.sub(r"\s+", " ", t).strip()


def vis_removed(sig):
    return re.sub(r"^(public|private|protected|static|final)\s+", "", sig)


def main():
    orig = parse(ORIG)
    new = {}
    for f in NEW_FILES:
        for m in parse(APP + "\\" + f):
            new.setdefault(name_of(m), []).append((f, m))
    problems = []
    checked = 0
    for m in orig:
        kind, name = name_of(m)
        if kind == "field":
            continue
        if kind == "method" and ("ErrandApplicationService(" in m["code"]):
            continue
        if kind == "method" and name == "ErrandServiceSupport":
            continue
        candidates = new.get((kind, name), [])
        if not candidates:
            problems.append(f"missing {kind} {name}")
            continue
        checked += 1
        sig = flatten_sig(m)
        if kind == "method":
            if sig.startswith("public "):
                fac = [c for c in candidates if c[0] == "ErrandApplicationService.java"]
                if not fac:
                    problems.append(f"public {name} not delegated in facade")
                elif flatten_sig(fac[0][1]) != sig:
                    problems.append(f"facade signature changed: {name}\n   orig={sig}\n   new ={flatten_sig(fac[0][1])}")
            else:
                # helper: exactly one copy, body equal modulo visibility + owner refs
                expected = norm_body(m)
                expected = re.sub(r"\b(private|protected) ", "", expected)
                ok = False
                for f, c in candidates:
                    got = norm_body(c)
                    got = re.sub(r"\b(private|protected) ", "", got)
                    if got == expected:
                        ok = True
                        break
                if not ok:
                    problems.append(f"helper body changed: {name}")
        else:
            fac = [c for c in candidates if c[0] == "ErrandApplicationService.java"]
            if name != "CodeAttemptOutcome" and not fac:
                problems.append(f"{kind} {name} not kept in facade")
            def _t(x):
                return re.sub(r"\s+", " ", x.replace("private ErrandOrderRepository.AdminFilter toPort()", "ErrandOrderRepository.AdminFilter toPort()")).strip()
            if fac and _t(fac[0][1]["text"]) != _t(m["text"]):
                problems.append(f"{kind} {name} text changed")
    print(f"checked {checked} members; problems={len(problems)}")
    for p in problems[:25]:
        print("  -", p)
    sys.exit(1 if problems else 0)


if __name__ == "__main__":
    main()

