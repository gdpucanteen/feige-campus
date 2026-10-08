#!/usr/bin/env bash
# staging 种子：4 个 ACTIVE 话题 + 关联现有 PUBLISHED 内容（round-robin），供话题广场/话题流验收。
# 话题 ID 为真 UUIDv7（python 生成，unix_ts_ms 递增 → id 倒序 = 新话题在前 与排序口径一致）。
set -euo pipefail
SQL_FILE=/tmp/topic_seed.sql

python - "$SQL_FILE" <<'PY'
import sys, time, os, struct

def uuid7(ms: int) -> str:
    rand = os.urandom(10)
    b = bytearray(16)
    b[0] = (ms >> 40) & 0xFF; b[1] = (ms >> 32) & 0xFF; b[2] = (ms >> 24) & 0xFF
    b[3] = (ms >> 16) & 0xFF; b[4] = (ms >> 8) & 0xFF;  b[5] = ms & 0xFF
    b[6] = 0x70 | (rand[0] & 0x0F); b[7] = rand[1]
    b[8] = 0x80 | (rand[2] & 0x3F); b[9], b[10], b[11], b[12], b[13], b[14], b[15] = rand[3:10]
    h = b.hex()
    return f"{h[0:8]}-{h[8:12]}-{h[12:16]}-{h[16:20]}-{h[20:32]}"

base = int(time.time() * 1000)
topics = [(uuid7(base + i), name) for i, name in enumerate(["校园树洞", "二手好物", "失物招领", "考研互助"])]

lines = ["-- topic seed (2026-10-06 话题系统 v1 验收)"]
for tid, name in topics:
    hexid = tid.replace("-", "")
    lines.append(f"INSERT INTO topic (id, tenant_id, name, state, created_at) "
                 f"SELECT UNHEX('{hexid}'), 1, '{name}', 'ACTIVE', NOW(6) FROM DUAL "
                 f"WHERE NOT EXISTS (SELECT 1 FROM topic WHERE tenant_id=1 AND name='{name}');")
# 关联：把现有 PUBLISHED 内容 round-robin 挂到话题上（幂等：唯一前提不存在则插入）
lines.append("INSERT INTO content_topic (tenant_id, content_id, topic_id) "
             "SELECT 1, c.id, t.id FROM content c JOIN topic t ON t.tenant_id=1 AND t.state='ACTIVE' "
             "WHERE c.tenant_id=1 AND c.state='PUBLISHED' AND c.deleted_at IS NULL "
             "AND MOD(ORD(HEX(c.id))+ORD(HEX(t.id)), 3) = 0 "
             "AND NOT EXISTS (SELECT 1 FROM content_topic ct WHERE ct.tenant_id=1 AND ct.content_id=c.id AND ct.topic_id=t.id);")
open(sys.argv[1], "w", encoding="utf-8").write("\n".join(lines) + "\n")
print("\n".join(f"{tid}  {name}" for tid, name in topics))
PY

docker cp "$SQL_FILE" feige-v2-mysql:/tmp/topic_seed.sql
docker exec feige-v2-mysql sh -c 'mysql --default-character-set=utf8mb4 -h 127.0.0.1 -u feige_v2_app -p"$FEIGE_APP_PASSWORD" feige_campus_v2 < /tmp/topic_seed.sql' 2>/dev/null
echo "--- topic rows ---"
docker exec feige-v2-mysql sh -c 'mysql --default-character-set=utf8mb4 -h 127.0.0.1 -u feige_v2_app -p"$FEIGE_APP_PASSWORD" -N -B -e "SELECT name, state FROM feige_campus_v2.topic ORDER BY id DESC"' 2>/dev/null
echo "--- link rows ---"
docker exec feige-v2-mysql sh -c 'mysql --default-character-set=utf8mb4 -h 127.0.0.1 -u feige_v2_app -p"$FEIGE_APP_PASSWORD" -N -B -e "SELECT t.name, COUNT(ct.content_id) FROM feige_campus_v2.topic t LEFT JOIN feige_campus_v2.content_topic ct ON ct.topic_id=t.id GROUP BY t.name"' 2>/dev/null
