#!/bin/sh
# 注：脚本里的 w2verify / w2mut / w2head 是当时那三条一次性 scratch 树，已随轮次删除；
# 复跑请换成自己的工作树路径（git worktree add -d ../<name> <base>）。
# W2-5 变异检验：三处修复逐个抽掉，看 IT 是否各自翻红（在独立工作树 w2mut 里跑，不碰验证树）。
set -u
W=/c/Users/Admin/Desktop/feige-campus-w2mut
SRC=/c/Users/Admin/Desktop/feige-campus
L=/c/Users/Admin/Desktop/feige-campus/audit-evidence/w2
SO=$W/server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/trade/SecondhandOrder.java
REPO=$W/server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/commerce/JooqSecondhandOrderRepository.java

run_it() {
  cd "$W/server-v2" || return 1
  mvn -o -Pintegration test -pl feige-bootstrap -am -Dtest=SecondhandArbitrationSettlementIT \
      -Dsurefire.failIfNoSpecifiedTests=false > "$L/$1" 2>&1
  echo "MUT_EXIT[$1]=$?"
}

echo "== M1: 同时抽掉 解密修复 + 不变量 + 放款在途守卫"
cd "$W" && git checkout -- server-v2/feige-commerce server-v2/feige-infrastructure
run_it _w2-5-mutation.log

echo "== M2: 只抽掉领域不变量（保留解密修复）"
cp "$SRC/server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/commerce/JooqSecondhandOrderRepository.java" "$REPO"
run_it _w2-5-mutation2.log

echo "== M3: 只抽掉 escrowReleaseCommand 的在途守卫"
cp "$SRC/server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/trade/SecondhandOrder.java" "$SO"
python - "$SO" <<'PY'
import io, sys
p = sys.argv[1]
s = io.open(p, encoding='utf-8').read()
needle = """        Invariant.check(paymentState != PaymentState.REFUND_REQUESTED, ErrorCode.SETTLEMENT_NOT_ELIGIBLE,
                "退款在途不得生成放款命令：在途金额未进 refundedAmount，先放后退会两头出账");\n"""
assert s.count(needle) == 1, "guard anchor"
io.open(p, 'w', encoding='utf-8').write(s.replace(needle, ''))
print("guard removed")
PY
run_it _w2-5-mutation3.log

echo "== 还原到最终版本"
cp "$SRC/server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/trade/SecondhandOrder.java" "$SO"
cp "$SRC/server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/commerce/JooqSecondhandOrderRepository.java" "$REPO"
cd "$W" && git status --porcelain -- server-v2/feige-commerce server-v2/feige-infrastructure
echo "== done"
