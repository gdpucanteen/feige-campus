#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""V2 限流台架压测：对本地 staging 后端 captcha 档位（3/s）做真实并发压测。
记录吞吐、P50/P95、429 触发与 Retry-After、窗口恢复。不写业务数据。"""
import json, time, statistics, urllib.request, urllib.error
from concurrent.futures import ThreadPoolExecutor

URL = "http://127.0.0.1:8082/api/v2/auth/captcha"
N = 15
CONC = 8

def one(i):
    req = urllib.request.Request(URL, headers={"X-Client-Version": "2.0.0"})
    t0 = time.perf_counter()
    try:
        with urllib.request.urlopen(req, timeout=10) as r:
            body = r.read()
            return {"i": i, "status": r.status, "ms": (time.perf_counter()-t0)*1000,
                    "retry_after": r.headers.get("Retry-After"), "bytes": len(body)}
    except urllib.error.HTTPError as e:
        body = e.read()[:200].decode("utf-8", "replace")
        return {"i": i, "status": e.code, "ms": (time.perf_counter()-t0)*1000,
                "retry_after": e.headers.get("Retry-After"), "body": body}
    except Exception as e:
        return {"i": i, "status": "ERR", "ms": (time.perf_counter()-t0)*1000, "err": str(e)}

print(f"=== burst N={N} conc={CONC} ===")
t0 = time.perf_counter()
with ThreadPoolExecutor(max_workers=CONC) as ex:
    results = list(ex.map(one, range(N)))
wall = time.perf_counter() - t0

lats = sorted(r["ms"] for r in results)
def pct(p):
    k = max(0, min(len(lats)-1, int(round((p/100)*(len(lats)-1)))))
    return lats[k]
statuses = {}
for r in results:
    statuses[str(r["status"])] = statuses.get(str(r["status"]), 0) + 1
ra = [r["retry_after"] for r in results if r.get("retry_after")]
summary = {
    "wall_seconds": round(wall, 3),
    "throughput_req_per_s": round(N/wall, 2),
    "p50_ms": round(pct(50), 1), "p95_ms": round(pct(95), 1),
    "status_counts": statuses,
    "retry_after_samples": ra[:5],
    "per_request": results,
}
print(json.dumps(summary, ensure_ascii=False, indent=1))

print("=== immediate follow-up (expect 429 while bucket hot) ===")
r2 = one(100)
print(json.dumps(r2, ensure_ascii=False))

print("=== wait 65s for window recovery ===")
time.sleep(65)
r3 = one(101)
print(json.dumps(r3, ensure_ascii=False))
