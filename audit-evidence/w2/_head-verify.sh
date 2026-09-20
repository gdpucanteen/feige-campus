#!/bin/sh
# 注：脚本里的 w2verify / w2mut / w2head 是当时那三条一次性 scratch 树，已随轮次删除；
# 复跑请换成自己的工作树路径（git worktree add -d ../<name> <base>）。
# 提交后复验：在 HEAD（已含 W2 全部代码）的干净工作树上跑
#   1) 全量单测  2) W2 名下四支真库 IT  3) spotbugs
set -u
L=/c/Users/Admin/Desktop/feige-campus/audit-evidence/w2
cd /c/Users/Admin/Desktop/feige-campus-w2head/server-v2 || exit 3

echo "=== head-unit start $(date +%H:%M:%S)"
mvn -o clean test -Dmaven.test.failure.ignore=true > "$L/_head-unit.log" 2>&1
echo "HEAD_UNIT_EXIT=$?"

echo "=== head-it start $(date +%H:%M:%S)"
mvn -o -Pintegration test -pl feige-bootstrap -am \
    -Dtest='SecondhandArbitrationSettlementIT,MoneyTopUpBizChainIT,CommercePartyPagingCursorIT,CommercePlaceOrderAtomicityIT' \
    -Dsurefire.failIfNoSpecifiedTests=false > "$L/_head-it.log" 2>&1
echo "HEAD_IT_EXIT=$?"

echo "=== head-spotbugs start $(date +%H:%M:%S)"
mvn -o spotbugs:check -Pci > "$L/_head-spotbugs.log" 2>&1
echo "HEAD_SB_EXIT=$?"
echo "=== done $(date +%H:%M:%S)"
