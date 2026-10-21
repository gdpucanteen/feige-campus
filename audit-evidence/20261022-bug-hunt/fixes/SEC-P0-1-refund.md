# SEC-P0-1 修复：公开退款不得退担保型（二手/跑腿）支付

## 发现（2026-10-22 穷尽 bug hunt，安全面 task-42）

`POST /api/v2/payments/{id}/refund`（`V2PaymentController.createRefund` → `RefundApplicationService.initiateRefundForOwner`）：

- 只校验 "支付订单归属人 + `PaymentState.holdsFunds()`（PAID/REFUNDED_PARTIAL）+ remainingRefundable"；
- 资金来源由领域回退到 `order.payeeAccountId()`；二手/跑腿支付的入账账户是租户 **PLATFORM_ESCROW 担保池**；
- 二手交易 `/complete` 放款（`releaseEscrow`）只推进商单状态，**不改变 money 的 PaymentOrder 状态**（仍 PAID、refundedAmount 仍 0）；
- 因此买家（公开契约对 STUDENT 开放）可在卖家已收款后，对同一支付单调公开退款，从 pooled escrow 出款 →
  **卖家已拿钱 + 买家再退一次**，或挪用其他订单托管资金。静态可证；与 10-22 上线前审查 P0-B 同一事实。

## 修复

`RefundApplicationService.initiateRefundInTx`（`requireOwner == true`，即公开自助退款路径）：

1. 读取 `order.payeeAccountId()` 的账本科目；
2. `isEscrowBacked(order, payeeType)`：科目为 `PLATFORM_ESCROW`，或 `bizType ∈ {SECONDHAND, ERRAND}` → 拒绝：
   `PAYMENT_STATE_TRANSITION_DENIED`（409）"担保型支付…公开退款不受理；请走交易/仲裁退款流程"。
3. 拒绝发生在幂等键 reserve / 任何资金分录之前，不留退款事实、不占幂等键。

内部退款路径（`initiateRefund`，含显式 `fundingAccountId` 的交易/仲裁/后台流程）**不受影响**；
钱包充值（payee = 用户钱包）公开退款行为不变。

契约与控制器 javadoc 同步说明该限制。

## 测试

`RefundAdmissionTest#escrowBackedPaymentCannotBeRefundedPublicly`：
- `MoneyWorld.escrowOrder`（payee=PLATFORM_ESCROW）+ `confirmPaid` → 公开 `initiateRefundForOwner`
  → 断言 `PAYMENT_STATE_TRANSITION_DENIED` 且 `refundStore.findByPaymentOrder(...)` 为空；
- 既有的 top-up 公开退款/在途闸门/超额/币种用例全部保持绿（107 tests）。

命令与结果：

```text
mvn -B -ntp -pl feige-money -am test                         # BUILD SUCCESS，feige-money 107/0/0/0
mvn -B -ntp -pl feige-web -am test -Dtest=V2PaymentControllerTest \
  -Dsurefire.failIfNoSpecifiedTests=false                    # BUILD SUCCESS，18/0/0/0
node scripts/v2/check-contract-sync.mjs                      # exit 0（contract=OK shape=OK）
```

## 边界

- 未跑全量 `-Pintegration`（本修复只加拒绝分支，不触碰资金分录/事务结构）；发布前应随最终快照补一次真库泳道。
- 公开退款"仅非担保型"是安全的最小收口；如果未来出现"用户钱包购买会员"等其它非担保 bizType，
  需按科目/资金归属重新核查是否允许公开退款——当前规则按"是否担保资金"判定，不按 bizType 白名单写死。
