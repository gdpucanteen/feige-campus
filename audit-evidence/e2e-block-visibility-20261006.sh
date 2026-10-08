#!/usr/bin/env bash
# V55 二期拉黑可见性 E2E（真实数据路径）：
# 新注册 viewer A → feed 计数 → 拉黑已发布帖作者 X → feed 中 X 的帖子消失、他人帖子保留 → 解除恢复
# nginx 对 http 强跳 301：在 backend-1 容器内直连 8082；所有请求带 X-Client-Version（网关 426 门）。
# 容器内路径一律经 sh -c 单引号传递，避免 Git Bash 路径改写。
set -euo pipefail
BOX=feige-v2-backend-1
BASE="http://127.0.0.1:8082/api/v2"
CT='Content-Type: application/json'
VER='X-Client-Version: 2.1.0'
TS=$(date +%s)
PHONE_A="138000${TS: -5}1"
# staging 已发布帖作者（content 表 state=PUBLISHED 三连帖作者，见本轮证据输出）
BLOCK_TARGET="01a1028a-e3ee-710c-a3ba-c7c9ef8b5cd4"
say() { printf '\n== %s ==\n' "$*"; }
inb() { docker exec "$BOX" sh -c "$1"; }
count_of() { { echo "$1" | grep -o "\"$2\"" || true; } | wc -l; }

say "注册并登录 viewer A($PHONE_A)"
CODE=$(inb "curl -s -o /tmp/reg_a.json -w '%{http_code}' -X POST $BASE/auth/register -H '$CT' -H '$VER' -H 'Idempotency-Key: regv-$TS' -d '{\"phone\":\"$PHONE_A\",\"nickname\":\"拉黑验收-$TS\",\"credential\":\"E2eBlock#2026pass\",\"homeSchoolId\":1}'")
echo "register: $CODE $(inb "head -c 130 /tmp/reg_a.json")"
CODE=$(inb "curl -s -o /tmp/login_a.json -w '%{http_code}' -X POST $BASE/auth/login -H '$CT' -H '$VER' -H 'Idempotency-Key: loginv-$TS' -d '{\"identifier\":\"$PHONE_A\",\"credential\":\"E2eBlock#2026pass\",\"deviceId\":\"e2e-blockv-$TS\",\"deviceFingerprint\":\"fp-e2e-blockv-$TS\"}'")
TOKEN_A=$(inb "sed -n 's/.*\"accessToken\"[[:space:]]*:[[:space:]]*\"\([^\"]*\)\".*/\\1/p' /tmp/login_a.json | head -1")
echo "login: $CODE token=${TOKEN_A:0:24}..."
[ -n "$TOKEN_A" ] || { echo "登录失败"; exit 1; }

say "基线：A 的 feed"
FEED0=$(inb "curl -s '$BASE/feed?limit=50' -H '$VER' -H 'Authorization: Bearer $TOKEN_A'")
# 以 authorId 出现次数近似计数（每条列表项带 author.authorId）
BEFORE_X=$(count_of "$FEED0" "$BLOCK_TARGET")
echo "feed 中目标作者($BLOCK_TARGET)出现 $BEFORE_X 次；总体积 $(echo "$FEED0" | wc -c) 字节"

say "A 拉黑目标作者"
CODE=$(inb "curl -s -o /tmp/block.json -w '%{http_code}' -X POST $BASE/users/blocks -H '$CT' -H '$VER' -H 'Authorization: Bearer $TOKEN_A' -H 'Idempotency-Key: blockv-$TS' -d '{\"targetUserId\":\"$BLOCK_TARGET\",\"blocked\":true}'")
echo "block: $CODE $(inb "cat /tmp/block.json")"

say "拉黑后：目标作者帖子应从 A 的 feed 消失"
FEED1=$(inb "curl -s '$BASE/feed?limit=50' -H '$VER' -H 'Authorization: Bearer $TOKEN_A'")
AFTER_X=$(count_of "$FEED1" "$BLOCK_TARGET")
echo "feed 中目标作者出现 $AFTER_X 次（基线 $BEFORE_X）"
[ "$AFTER_X" -eq 0 ] && [ "$BEFORE_X" -gt 0 ] && echo "FILTER: 目标作者全部滤除 ✓" || echo "FILTER: 不符合预期 ✗"
say "拉黑列表回显"
inb "curl -s '$BASE/users/blocks?limit=10' -H '$VER' -H 'Authorization: Bearer $TOKEN_A'" | head -c 300; echo

say "清理：解除拉黑并确认恢复"
CODE=$(inb "curl -s -o /tmp/unblock.json -w '%{http_code}' -X POST $BASE/users/blocks -H '$CT' -H '$VER' -H 'Authorization: Bearer $TOKEN_A' -H 'Idempotency-Key: unblockv-$TS' -d '{\"targetUserId\":\"$BLOCK_TARGET\",\"blocked\":false}'")
echo "unblock: $CODE $(inb "cat /tmp/unblock.json")"
FEED2=$(inb "curl -s '$BASE/feed?limit=50' -H '$VER' -H 'Authorization: Bearer $TOKEN_A'")
RESTORED_X=$(count_of "$FEED2" "$BLOCK_TARGET")
echo "feed 中目标作者出现 $RESTORED_X 次（基线 $BEFORE_X）"
[ "$RESTORED_X" -eq "$BEFORE_X" ] && echo "RESTORE: 恢复可见 ✓" || echo "RESTORE: 未恢复 ✗"
