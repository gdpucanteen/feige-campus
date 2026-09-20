#!/bin/sh
# W2 第三次复检：隔离工作树（HEAD=5beb3767 + 仅 W2 本轮 4 个文件）上重跑收口门禁链。
# 与 _gate-chain.sh 同构，但日志落在 /tmp（原始 GBK 日志不入库，只把摘录写进 gates-*.txt）。
set -u
L=/tmp/w2mut
cd /c/Users/Admin/Desktop/feige-campus-w2head3/server-v2 || exit 3

echo "=== unit start $(date +%H:%M:%S)"
mvn -o clean test > "$L/_h3-unit.log" 2>&1
echo "UNIT_EXIT=$?"

echo "=== integration start $(date +%H:%M:%S)"
mvn -o -Pintegration test > "$L/_h3-integration.log" 2>&1
echo "IT_EXIT=$?"

echo "=== spotbugs start $(date +%H:%M:%S)"
mvn -o spotbugs:check -Pci > "$L/_h3-spotbugs.log" 2>&1
echo "SB_EXIT=$?"

echo "=== done $(date +%H:%M:%S)"
