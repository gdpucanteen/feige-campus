#!/bin/sh
# 注：脚本里的 w2verify / w2mut / w2head 是当时那三条一次性 scratch 树，已随轮次删除；
# 复跑请换成自己的工作树路径（git worktree add -d ../<name> <base>）。
# W2 收口门禁链：在隔离工作树上依次跑 单测 / 真库 IT / spotbugs。
# 三段都跑完再退出（互不遮蔽），每段退出码单独留档。
set -u
L=/c/Users/Admin/Desktop/feige-campus/audit-evidence/w2
cd /c/Users/Admin/Desktop/feige-campus-w2verify/server-v2 || exit 3

echo "=== unit start $(date +%H:%M:%S)"
mvn -o clean test > "$L/_gate-unit.log" 2>&1
echo "UNIT_EXIT=$?"

echo "=== integration start $(date +%H:%M:%S)"
mvn -o -Pintegration test > "$L/_gate-integration.log" 2>&1
echo "IT_EXIT=$?"

echo "=== spotbugs start $(date +%H:%M:%S)"
mvn -o spotbugs:check -Pci > "$L/_gate-spotbugs.log" 2>&1
echo "SB_EXIT=$?"

echo "=== done $(date +%H:%M:%S)"
