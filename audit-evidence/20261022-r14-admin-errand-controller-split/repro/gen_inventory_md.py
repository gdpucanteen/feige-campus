# -*- coding: utf-8 -*-
"""从迁移前/后端点快照生成证据用 Markdown 表（端点清单 + 归属映射 + diff 为空证明）。"""
import json
import os
import sys

TEMP = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, TEMP)
import r14_split as split  # noqa: E402

REPO = r'C:\Users\Admin\Desktop\feige-campus'
ADMIN = os.path.join(REPO, 'server-v2', 'feige-web', 'src', 'main', 'java', 'com', 'feige', 'v2', 'web', 'rest', 'admin')
EVIDENCE = os.path.join(REPO, 'audit-evidence', '20261022-r14-admin-errand-controller-split')

NEW_FILES = ['V2AdminErrandOrderController.java', 'V2AdminErrandRiderController.java',
             'V2AdminErrandConfigController.java', 'V2AdminErrandRiskController.java']

with open(os.path.join(EVIDENCE, 'endpoint-inventory-before.json'), encoding='utf-8') as handle:
    before = json.load(handle)
after = []
for name in NEW_FILES:
    after.extend(split.parse_endpoints(os.path.join(ADMIN, name)))

before_by_key = {(e['http'], e['path']): e for e in before}
after_by_key = {(e['http'], e['path']): e for e in after}
FIELDS = ['handler', 'response', 'request', 'signature', 'annotations', 'status',
          'idempotency', 'auditActions', 'gateKeys', 'wire', 'headers']
assert set(before_by_key) == set(after_by_key), '端点集合不一致'

lines = []
lines.append('| # | HTTP | path | handler | 迁移前类 | 迁移后类 | 请求体 | 响应 | 状态注解 | 幂等 | 审计动作 | 出参闸 | diff |')
lines.append('|---|---|---|---|---|---|---|---|---|---|---|---|---|')
for index, key in enumerate(sorted(before_by_key), 1):
    old = before_by_key[key]
    new = after_by_key[key]
    changed = {field for field in FIELDS if old[field] != new[field]}
    assert not changed, f'{key} 契约面变化 {changed}'
    def join(values):
        return '<br>'.join('`' + value + '`' for value in values) if values else '—'
    lines.append('| {} | {} | `{}` | `{}` | `{}` | `{}` | {} | `{}` | {} | {} | {} | {} | 空 |'.format(
        index, old['http'], old['path'], old['handler'], old['class'], new['class'],
        ('`' + old['request'] + '`') if old['request'] else '—',
        old['response'], old['status'] or '—', old['idempotency'] or '—',
        join(old['auditActions']), join(old['gateKeys'])))
counts = {
    'V2AdminErrandOrderController': 5,
    'V2AdminErrandRiderController': 8,
    'V2AdminErrandConfigController': 4,
    'V2AdminErrandRiskController': 10,
}
actual_counts = {}
for entry in after:
    actual_counts[entry['class']] = actual_counts.get(entry['class'], 0) + 1
assert actual_counts == counts, f'每组端点数不符 {actual_counts} != {counts}'
header = [
    '# 迁移前端点清单（27 条）与迁移后归属',
    '',
    '来源：迁移前 `V2AdminErrandController.java`（HEAD 32de7845，1276 行）逐条解析 + 迁移后 4 个控制器逐条解析。',
    '对比字段：HTTP method、完整 path、handler、方法注解（含 `@ResponseStatus`）、完整签名（含 `@RequestParam/@RequestBody/@Valid`）、',
    '请求体类型、响应类型、幂等头校验、`AdminAuditService.SensitiveAction` 审计动作、`AdminStateVocabulary` 出参闸键、`HttpServletResponse` 头写入、`V2Wire` 折算。',
    '逐字段 diff **全部为空**；端点集合 before=27 / after=27；分组 5+8+4+10=27。',
    '',
    '| 迁移后控制器 | 端点数 |',
    '|---|---|',
    '| `V2AdminErrandOrderController` | 5 |',
    '| `V2AdminErrandRiderController` | 8 |',
    '| `V2AdminErrandConfigController` | 4 |',
    '| `V2AdminErrandRiskController` | 10 |',
    '',
]
with open(os.path.join(EVIDENCE, 'endpoint-inventory.md'), 'w', encoding='utf-8', newline='\n') as handle:
    handle.write('\n'.join(header + lines) + '\n')
print('written endpoint-inventory.md rows=', len(before_by_key), 'groups=', actual_counts)
