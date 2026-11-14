# GAP2-b18 共享工具与测试补读 逐行审查报告（L1）
> 审查范围：mini-program shared/services/lowcode 尾部 + server-v2 commerce/money/bootstrap/web 测试尾部 + admin nav-config/rewards 尾部，45 文件；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

## 1. 结论摘要
- 覆盖：清单 45 文件，完整读 45，部分读 0，未读 0
- 发现：P0 0 / P1 0 / P2 0 / P3 3；A 3 / B 0 / C 0
- 一句话判断：本切片为前端共享工具函数与后端测试尾部补读，无业务资金/订单/越权逻辑，3 条 P3 均为整洁度问题，不阻塞上线。

## 2. 最致命的 3 条（带 file:line）
本切片无 P0/P1。三条 P3 见 findings 明细，均为边角一致性问题。

## 3. 逻辑正确性判读
- **状态机/并发/事务**：本切片无业务状态机代码。涉及的 WithdrawalMerchantOrderStabilityTest（81-130）钉住"异步受理后重复放款不再外呼、商户单号逐字相同、只补排一张对账任务"，断言扎实。
- **金额账务**：SecondhandFeeCalculatorTest（1-33）用 Money.ofCnyMinor 断言 buyerFee/sellerCommission/platformRevenue 均为 minor 整数，无裸 BigDecimal。UserReputationApplicationServiceTest 的 rate() 为 double 展示用百分比（2/3→0.67），非金额，不违反 Money 约束。
- **租户越权**：ErrandOrderTenantReadTest（1-60）钉住"跨校读先查 tenant_id 再解密整单，绝不触发 findById"，verify never() 断言到位。
- **失败态降级**：clipboard.ts 在非安全上下文调用前判掉；emoji-recent.ts 存储失败静默退内存；onboarding.ts 存储不可用退会话态；tabbar-badge.ts 未登录/离线返回 null 不伪装空；share-link.ts 未注入 origin 返回 null；lowcode asset resolver 失败返回空串不伪造 CDN 地址。降级口径一致。
- **契约**：lowcode-api-contract.spec.ts 钉住 openapi.yaml 端点 + 前端 URL 模板 + skipCache/no-cache 语义。
- **可观测性**：transports.spec.ts（196-221）钉住 taro.reportEvent 缺失时 console.warn 兜底。

## 4. 功能完备性缺口
无。本切片不承载独立业务功能。

## 5. findings 明细
1. **GAP2-b18-P3-001** poster-save.ts:43 — H5 海报下载无条件 toast 成功，不检测浏览器是否实际保存。A 类。
2. **GAP2-b18-P3-002** toast.ts:29-33 — RECENT Map 裁剪仅删过期键，极端窗口内不强制 FIFO 淘汰。A 类。
3. **GAP2-b18-P3-003** clipboard.ts:28 — `isSecureContext !== false` 把 undefined 视为安全上下文。A 类。

## 6. 覆盖账本摘要
45/45 文件完整读，无异常项。详见 ledger.csv。

## 7. 旧结论复核
本切片为补读批次，不涉及旧报告结论复核。

## 8. 死代码与半成品清单
无。本切片文件均有测试或被生产代码引用（clipboard/onboarding/emoji-recent/concurrency/toast/share-link/tabbar-badge/search-highlight/poster-save/anonymous-avatars/locale/store 均为 shared 工具，被页面 import；测试文件对应生产类）。

## 9. 本次审不出结论的问题
- LowcodeNode.vue 1030-1071 段为纯 CSS（模板样式块尾部），无逻辑可审。
- app.h5.spec.ts 593-651 段为 H5 外壳底部导航测试，仅覆盖本切片分配行；前后段归其他批次。

## 10. 自检
- 抽 3 条 finding 回读：
  1. poster-save.ts:43 — 原文 `a.click()` 后接 `Taro.showToast({ title: savedToast ...})`，无条件成功提示，成立。
  2. toast.ts:29-33 — 循环 `if (now - at >= DEDUPE_WINDOW_MS) RECENT.delete(key)`，仅删过期键，成立。
  3. clipboard.ts:28 — `return window.isSecureContext !== false`，undefined !== false 为 true，成立。
- ledger 行数 45 = 清单 45 行，逐一比对一致。
