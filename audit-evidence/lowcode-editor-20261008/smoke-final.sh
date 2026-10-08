#!/bin/bash
# 冒烟最终段：账号已注册+仅保留 SCHOOL_ADMIN 关系（STUDENT 优先选择规则已绕过）。
# 执行 step-4~11 并归档。
set -uo pipefail

BASE=http://localhost:8082
V='X-Client-Version: 2.14.0'
OUT="$(cd "$(dirname "$0")" && pwd)"
OUT_WIN=$(cygpath -m "$OUT" 2>/dev/null || echo "$OUT")
step() { echo "=== $* ==="; }

TOKEN=$(curl -s --max-time 20 -X POST "$BASE/api/v2/auth/login" -H "$V" -H 'Content-Type: application/json' \
  -d '{"identifier":"+86150000009902","credential":"smoke-32-pass-2026","deviceId":"smoke-32-device-01","deviceFingerprint":"smoke-32-fp-000001"}' \
  | tee "$OUT/step-3-login.json" | node -e "let d='';process.stdin.on('data',c=>d+=c).on('end',()=>{const t=(()=>{try{return JSON.parse(d).accessToken}catch(e){return ''}})();console.log(typeof t==='string'?t:'')})")
if [ -z "$TOKEN" ] || [ "$TOKEN" = "undefined" ]; then echo "LOGIN FAILED"; exit 1; fi
echo "token acquired: ${#TOKEN} chars"

step "step-4 页面列表"
curl -s --max-time 20 "$BASE/api/v2/admin/pages" -H "$V" -H 'Idempotency-Key: smoke32list05' \
  -H "Authorization: Bearer $TOKEN" | tee "$OUT/step-4-pages.json" | node -e "let d='';process.stdin.on('data',c=>d+=c).on('end',()=>{const j=JSON.parse(d);console.log('pages=' + (j.items||[]).length)})"
HOME_ID=$(node -e "const d=require('$OUT_WIN/step-4-pages.json');const h=(d.items||[]).find(p=>p.key==='home');console.log(h?h.id:'')")
echo "home pageId=$HOME_ID"

step "step-5 读 head 草稿"
curl -s --max-time 20 "$BASE/api/v2/admin/pages/$HOME_ID/drafts" -H "$V" -H 'Idempotency-Key: smoke32get05' \
  -H "Authorization: Bearer $TOKEN" | tee "$OUT/step-5-head-draft.json" | node -e "let d='';process.stdin.on('data',c=>d+=c).on('end',()=>{const j=JSON.parse(d);console.log('head revision=' + j.revision + ' version=' + j.version + ' schemaVersion=' + JSON.parse(j.schema).schemaVersion)})"

step "step-6 追加 3.2 absolute 冒烟草稿（旧镜像预期 fail-closed 拒绝且不产生修订）"
node -e "
const fs = require('fs');
const smoke = {
  schemaVersion: '3.2',
  pageKey: 'home',
  target: ['h5', 'mini-program'],
  pageMeta: {
    title: '校园首页',
    route: { h5: '/home', miniProgram: '/v2/pages/lowcode/index?pageKey=home' },
    templateKey: 'campus-home-v1',
  },
  themeRef: 'theme-campus-default-v1',
  regions: [
    {
      id: 'hero-region',
      layout: { type: 'stack' },
      nodes: [
        {
          id: 'smoke-canvas', componentType: 'container', componentVersion: '1.0.0',
          props: { direction: 'absolute' }, style: { height: 600 },
          nodes: [
            { id: 'smoke-float-1', componentType: 'text', componentVersion: '1.0.0',
              props: { content: '3.2 自由坐标冒烟' }, style: { left: '120px', top: '88px' } },
            { id: 'smoke-float-2', componentType: 'badge', componentVersion: '1.0.0',
              props: { text: 'absolute' }, style: { left: 240, top: 200 } },
          ],
        },
      ],
    },
  ],
  actions: [],
  compatibility: { minSupportedVersion: '1.0.0', supportedTargets: ['h5', 'mini-program'], maxNodes: 300, maxSchemaBytes: 262144 },
  fallback: { mode: 'page-safe-fallback', message: '页面暂时无法加载' },
};
fs.writeFileSync(process.argv[1], JSON.stringify({ schema: JSON.stringify(smoke), expectedVersion: Number(process.argv[2]) }));
" "$OUT_WIN/step-6-append-body.json" "$(node -e "const d=require('$OUT_WIN/step-5-head-draft.json');console.log(d.version)")"
curl -s --max-time 20 -X PUT "$BASE/api/v2/admin/pages/$HOME_ID/drafts" -H "$V" -H 'Idempotency-Key: smoke32app10' \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d @"$OUT/step-6-append-body.json" | tee "$OUT/step-6-append-32.json"; echo

step "step-7 对照：原样 append 基线 schema（预检闸只拦版本；append 内容=原 schema，head 语义不变）"
node -e "
const fs = require('fs');
const d = require(process.argv[1]);
fs.writeFileSync(process.argv[2], JSON.stringify({ schema: d.schema, expectedVersion: d.version }));
" "$OUT_WIN/step-5-head-draft.json" "$OUT_WIN/step-7-append-body.json"
curl -s --max-time 20 -X PUT "$BASE/api/v2/admin/pages/$HOME_ID/drafts" -H "$V" -H 'Idempotency-Key: smoke32app11' \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d @"$OUT/step-7-append-body.json" | tee "$OUT/step-7-append-baseline.json"; echo

step "step-8 管理端素材预览签名地址（记录实际行为）"
curl -s --max-time 20 "$BASE/api/v2/admin/media/01a103c2-655e-7de7-92b7-314d8e57efa4/download-url" -H "$V" -H 'Idempotency-Key: smoke32media9' \
  -H "Authorization: Bearer $TOKEN" | tee "$OUT/step-8-admin-preview-url.json"; echo

step "step-9 管理端素材库列表"
curl -s --max-time 20 "$BASE/api/v2/admin/media?limit=20" -H "$V" -H 'Idempotency-Key: smoke32mediaa' \
  -H "Authorization: Bearer $TOKEN" | tee "$OUT/step-9-admin-media.json" | node -e "let d='';process.stdin.on('data',c=>d+=c).on('end',()=>{const j=JSON.parse(d);console.log('media items=' + (j.items||[]).length + ' hasMore=' + j.hasMore)})"

step "step-10 运行时只读复查（home 当前发布版）"
curl -s --max-time 20 "$BASE/api/v2/lowcode/pages/home/runtime" -H "$V" -H "Authorization: Bearer $TOKEN" | tee "$OUT/step-10-runtime.json" | node -e "let d='';process.stdin.on('data',c=>d+=c).on('end',()=>{const j=JSON.parse(d);const s=typeof j.schema==='string'?JSON.parse(j.schema):j.schema;console.log('runtime schemaVersion=' + s.schemaVersion + ' revision=' + j.revision)})"

step "step-11 清理：删除冒烟账号（三表）"
docker exec -e MYSQL_PWD=CHANGE_ME_app_password feige-v2-mysql mysql -ufeige_v2_app -h127.0.0.1 feige_campus_v2 -e "CREATE TEMPORARY TABLE smoke_ids AS SELECT a.id FROM account a WHERE a.display_name='smoke32'; DELETE m FROM tenant_membership m JOIN smoke_ids s ON m.account_id=s.id; DELETE c FROM credential c JOIN smoke_ids s ON c.account_id=s.id; DELETE a FROM account a JOIN smoke_ids s ON a.id=s.id; SELECT COUNT(*) AS remaining FROM account WHERE display_name='smoke32';" \
  2>&1 | grep -v Warning | tee "$OUT/step-11-cleanup.txt"

step "DONE"
