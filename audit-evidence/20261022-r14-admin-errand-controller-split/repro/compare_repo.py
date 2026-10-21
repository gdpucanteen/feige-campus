# -*- coding: utf-8 -*-
"""对仓库中落盘后的 4 个新 Controller 复算端点清单，并与迁移前 JSON 做逐字段 diff。"""
import glob
import json
import os
import sys

TEMP = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, TEMP)
import r14_split as split  # noqa: E402

REPO = r'C:\Users\Admin\Desktop\feige-campus'
ADMIN = os.path.join(REPO, 'server-v2', 'feige-web', 'src', 'main', 'java', 'com', 'feige', 'v2', 'web', 'rest', 'admin')
EVIDENCE = os.path.join(REPO, 'audit-evidence', '20261022-r14-admin-errand-controller-split')

with open(os.path.join(EVIDENCE, 'endpoint-inventory-before.json'), encoding='utf-8') as handle:
    before = json.load(handle)

after = []
NEW_FILES = ['V2AdminErrandConfigController.java', 'V2AdminErrandOrderController.java',
             'V2AdminErrandRiderController.java', 'V2AdminErrandRiskController.java']
for name in NEW_FILES:
    path = os.path.join(ADMIN, name)
    endpoints = split.parse_endpoints(path)
    if not endpoints:
        problems_missing_file = f'{name} 解析出 0 个端点'
        raise SystemExit(problems_missing_file)
    after.append((name, endpoints))

flat_after = [entry for _, endpoints in after for entry in endpoints]
before_by_key = {(e['http'], e['path']): e for e in before}
after_by_key = {(e['http'], e['path']): e for e in flat_after}

problems = []
missing = sorted(set(before_by_key) - set(after_by_key))
extra = sorted(set(after_by_key) - set(before_by_key))
if missing:
    problems.append(f'缺失端点: {missing}')
if extra:
    problems.append(f'多出端点: {extra}')
fields = ['handler', 'response', 'request', 'signature', 'annotations', 'status',
          'idempotency', 'auditActions', 'gateKeys', 'wire', 'headers']
rows = []
for key in sorted(set(before_by_key) & set(after_by_key)):
    old = before_by_key[key]
    new = after_by_key[key]
    changed = {field: (old[field], new[field]) for field in fields if old[field] != new[field]}
    rows.append({'endpoint': f'{key[0]} {key[1]}', 'class': new['class'], 'changed': changed})
    if changed:
        problems.append(f'端点契约面变化 {key}: {changed}')

print(f'before={len(before)} after={len(flat_after)} endpoints-diff={sum(1 for r in rows if r["changed"])}')
print('per-file:')
for name, endpoints in after:
    print(f'  {name}: {len(endpoints)} endpoints')
print('owner map:')
for row in rows:
    print(f'  {row["endpoint"]} -> {row["class"]}')
if problems:
    print('PROBLEMS:')
    for problem in problems:
        print(' -', problem)
    sys.exit(1)
print('OK: 仓库落盘后的端点集合/注解/请求响应/幂等/审计/出参闸与迁移前逐字段一致（diff 为空）')
