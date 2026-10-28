#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Test quality audit: scan Java + frontend test files for anti-patterns."""
import os, re, json, sys
from pathlib import Path

ROOT = Path(r"C:\Users\Admin\Desktop\feige-campus")

# ---------- collect files ----------
java_tests = []
for p in (ROOT / "server-v2").rglob("*Test.java"):
    if "node_modules" in p.parts or "/target/" in p.as_posix():
        continue
    java_tests.append(p)
for p in (ROOT / "server-v2").rglob("*IT.java"):
    java_tests.append(p)
for p in (ROOT / "server-v2").rglob("*Tests.java"):
    java_tests.append(p)

front_tests = []
for ext in ("*.spec.ts","*.spec.tsx","*.test.ts","*.test.tsx","*.spec.js","*.test.js"):
    for base in (ROOT/"apps", ROOT/"packages"):
        if not base.exists(): continue
        for p in base.rglob(ext):
            if "node_modules" in p.parts or "/dist/" in p.as_posix():
                continue
            front_tests.append(p)

print(f"Java test files: {len(java_tests)}")
print(f"Frontend test files: {len(front_tests)}")

# ---------- Java analysis ----------
java_issues = []

ASSERT_PATTERNS = [
    r"assertTrue\s*\(\s*true\s*\)",
    r"assertFalse\s*\(\s*false\s*\)",
    r"assertEquals\s*\(\s*true\s*,\s*true\s*\)",
    r"assertEquals\s*\(\s*false\s*,\s*false\s*\)",
    r"assertNotNull\s*\(\s*null\s*\)",  # nonsensical
    r"assertSame\s*\(\s*null\s*,\s*null\s*\)",
]

for p in java_tests:
    try:
        txt = p.read_text(encoding="utf-8", errors="replace")
    except Exception as e:
        java_issues.append({"file": str(p.relative_to(ROOT)), "issue": f"READ_ERROR: {e}", "line": 0})
        continue
    rel = str(p.relative_to(ROOT))
    lines = txt.split("\n")

    # @Disabled at class or method
    for i, line in enumerate(lines, 1):
        if re.search(r"@Disabled", line):
            java_issues.append({"file": rel, "issue": "@Disabled", "line": i, "snippet": line.strip()[:120]})

    # trivial assertions
    for pat in ASSERT_PATTERNS:
        for m in re.finditer(pat, txt):
            ln = txt[:m.start()].count("\n")+1
            java_issues.append({"file": rel, "issue": "trivial_assertion", "line": ln, "snippet": lines[ln-1].strip()[:120]})

    # test methods with no assertion: parse @Test methods
    # Find @Test blocks; a method block = from @Test line to matching closing brace
    # Simple approach: split by method declarations
    method_re = re.compile(r"@Test[^\n]*\n\s*(?:@\w+[^\n]*\n\s*)*(?:public|private|protected)?\s*(?:void|[A-Z]\w*)\s+(\w+)\s*\([^)]*\)\s*(?:throws[^{]+)?\{")
    for m in method_re.finditer(txt):
        start = m.end()-1  # at '{'
        # find matching close brace
        depth = 0
        j = start
        while j < len(txt):
            if txt[j] == '{': depth += 1
            elif txt[j] == '}':
                depth -= 1
                if depth == 0: break
            j += 1
        body = txt[start:j+1]
        name = m.group(1)
        # check for any assertion/verification vocabulary
        # covers: JUnit asserts, AssertJ assertThat, Mockito verify, MockMvc andExpect,
        # Awaitility, JUnit5 assertThrows (already covered), Spring Boot AssertableVerifications,
        # Hamcrest assertThat, JSONassert, restdocs, BDD assertions
        has_assert = re.search(
            r"\b(assert\w*|verify\w*|then\s*\(|assertThat|expect\w*|andExpect|andReturn|"
            r"jsonPath\s*\(|status\s*\(\s*\)|content\s*\(\s*\)|header\s*\(\s*\)|cookie\s*\(\s*\)|"
            r"await\s*\(\s*\)|\.until\s*\(|fail\s*\(|failNow\s*\(|with\s*\(\s*\)|"
            r"SoftAssertions|BDDAssertions|assertj|Assertions\s*\.\s*assertThat|"
            r"assertNoNullElements|assertAll|assertDoesNotThrow|assertTimeout|"
            r"ArgumentCaptor|capture\s*\(|verifyNoMoreInteractions|verifyZeroInteractions)\s*[\(\.]",
            body, re.S)
        # expectException patterns
        has_assert_throws = re.search(r"assertThrows|assertThatThrownBy|assertException|@Test\s*\([^)]*expected\s*=", body, re.S)
        if not has_assert and not has_assert_throws:
            ln = txt[:m.start()].count("\n")+1
            # ignore empty test that is just a comment / TODO
            stripped = re.sub(r"//.*|/\*.*?\*/", "", body, flags=re.S).strip()
            if len(stripped) <= 2:
                java_issues.append({"file": rel, "issue": "empty_test_body", "line": ln, "snippet": name})
            else:
                java_issues.append({"file": rel, "issue": "no_assertion", "line": ln, "snippet": name})

    # whole-file commented out (e.g., /* class ... */)
    # count lines that are commented out @Test
    for i, line in enumerate(lines, 1):
        if re.match(r"\s*//\s*@Test", line):
            java_issues.append({"file": rel, "issue": "commented_out_test", "line": i, "snippet": line.strip()[:120]})

    # Mockito: @Mock on the class under test itself? Heuristic: if class name ends with Test, the SUT field should NOT be @Mock
    # Skip this heuristic as it's noisy.

# ---------- Frontend analysis ----------
front_issues = []

SKIP_PATTERNS = [
    (r"\b(?:it|test|describe)\s*\.\s*only\b", ".only"),
    (r"\b(?:it|test|describe)\s*\.\s*skip\b", ".skip"),
    (r"^\s*(?:xit|xdescribe|xcontext)\s*\(", "xit/xdescribe"),
    (r"\btodo\s*\(\s*['\"]", "it.todo (placeholder)"),
]

TRIVIAL_ASSERT = [
    r"expect\s*\(\s*true\s*\)\s*\.\s*toBe\s*\(\s*true\s*\)",
    r"expect\s*\(\s*true\s*\)\s*\.\s*toBeTruthy\s*\(\s*\)",
    r"expect\s*\(\s*false\s*\)\s*\.\s*toBe\s*\(\s*false\s*\)",
    r"expect\s*\(\s*\d+\s*\)\s*\.\s*toBe\s*\(\s*\d+\s*\)",  # constant comparison - noisy, skip
]

for p in front_tests:
    try:
        txt = p.read_text(encoding="utf-8", errors="replace")
    except Exception as e:
        front_issues.append({"file": str(p.relative_to(ROOT)), "issue": f"READ_ERROR: {e}", "line": 0})
        continue
    rel = str(p.relative_to(ROOT))
    lines = txt.split("\n")

    for pat, label in SKIP_PATTERNS:
        for m in re.finditer(pat, txt, re.M):
            ln = txt[:m.start()].count("\n")+1
            front_issues.append({"file": rel, "issue": label, "line": ln, "snippet": lines[ln-1].strip()[:120]})

    # trivial expect(true).toBe(true)
    for pat in TRIVIAL_ASSERT[:3]:
        for m in re.finditer(pat, txt):
            ln = txt[:m.start()].count("\n")+1
            front_issues.append({"file": rel, "issue": "trivial_assertion", "line": ln, "snippet": lines[ln-1].strip()[:120]})

    # it/test blocks with empty body or no expect
    # Match it('...', () => { ... })  or  it('...', async () => { ... })
    block_re = re.compile(r"\b(?:it|test)\s*\(\s*['\"`]([^'\"`]+)['\"`]\s*,\s*(?:async\s*)?(?:\([^)]*\)|function)?\s*(?:=>)?\s*\{")
    for m in block_re.finditer(txt):
        start = m.end()-1
        depth = 0
        j = start
        while j < len(txt):
            if txt[j] == '{': depth += 1
            elif txt[j] == '}':
                depth -= 1
                if depth == 0: break
            j += 1
        body = txt[start:j+1]
        name = m.group(1)
        has_expect = re.search(r"\bexpect\s*\(", body)
        has_await_expect = re.search(r"\bawait\s+expect\s*\(", body)
        # if it's a todo / pending
        if re.search(r"\.\s*todo\s*\(", m.group(0)): continue
        if not has_expect:
            ln = txt[:m.start()].count("\n")+1
            stripped = re.sub(r"//.*|/\*.*?\*/", "", body, flags=re.S).strip()
            # check for console-only / done() only
            if len(stripped) <= 2:
                front_issues.append({"file": rel, "issue": "empty_test_body", "line": ln, "snippet": name[:80]})
            else:
                front_issues.append({"file": rel, "issue": "no_expect", "line": ln, "snippet": name[:80]})

    # commented out tests
    for i, line in enumerate(lines, 1):
        if re.match(r"\s*//\s*(?:it|test|describe)\s*\(", line):
            front_issues.append({"file": rel, "issue": "commented_out_test", "line": i, "snippet": line.strip()[:120]})

# ---------- write raw output ----------
out = {
    "java_files_scanned": len(java_tests),
    "front_files_scanned": len(front_tests),
    "java_issues": java_issues,
    "front_issues": front_issues,
}
outpath = ROOT / "audit-evidence" / "_test-quality-raw.json"
outpath.write_text(json.dumps(out, ensure_ascii=False, indent=2), encoding="utf-8")

print(f"Java issues: {len(java_issues)}")
print(f"Front issues: {len(front_issues)}")
print(f"Raw -> {outpath}")

# summary by issue type
from collections import Counter
print("\n-- Java issue types --")
for k,v in Counter(i["issue"] for i in java_issues).most_common():
    print(f"  {k}: {v}")
print("\n-- Front issue types --")
for k,v in Counter(i["issue"] for i in front_issues).most_common():
    print(f"  {k}: {v}")
