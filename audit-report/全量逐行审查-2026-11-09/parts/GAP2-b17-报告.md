# GAP2-b17 测试与共享工具增量补读 逐行审查报告（L1）
> 审查范围：`GAP2-b17.txt` 清单 45 文件（mini-program 共享/store/页面 spec、server-v2 各模块 test/IT），按 gap 规则从 start+1 读到文件末行；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

## 1. 结论摘要
- 覆盖：清单 45 文件，完整读 45（其中 3 个为分段增量：membership/index.spec.ts 357-442、WithdrawalAdminQueueTest 81-157、invite/index.spec.ts 416-480，前段由前批覆盖），部分读 0，未读 0
- 发现：P0 0 / P1 0 / P2 1 / P3 1；A 2 / B 0 / C 0
- 一句话判断：本切片几乎全是「钉口径的测试与纯前端共享工具」，断言质量高、失败态覆盖到位；唯一实质缺陷在海报小程序码 scene 构造语义（P2），不阻断上线但配了微信凭据后长帖海报二维码会扫开残 ID 页。

## 2. 最致命的 3 条（带 file:line）
1. [GAP2-P2-001] `apps/mini-program/src/v2/shared/poster/poster-qr.ts:67-69` scene = 整段 pagePath 去斜杠后 slice(0,32)，与注释「帖子 ID 截断传入」意图不符；path 还带着 `?id=` query 一起当 path 传给后端。
2. [GAP2-P3-002] `apps/mini-program/src/v2/shared/poster/poster-qr.ts:50-51` H5 通道 `URL.createObjectURL(blob)` 从不 revoke，每次海报解析泄漏一个 Blob URL。
3. （无第三条 P 级问题）其余 43 文件逐行读完无新增缺陷。

## 3. 逻辑正确性判读
- **状态机/并发幂等**：SecondhandListingSaleStateTest（LOCKED→SOLD 终态、重放 markSold 幂等不推进版本）、WithdrawalAdminQueueTest 81-157（FAILED 不可放款、SETTLED 不可驳回、越态不改写结算状态）、SecondhandFeeSnapshotPayoutTest（买家服务费不进卖家净额、按未退比例切 sellerNet、全额退款放款 0）均为钉口径测试，断言真实，无 @Disabled。
- **金额账务**：FeeSnapshotPayoutTest 用 Money.ofCnyMinor 断言 9000/6000/6860 等具体分值，无裸 BigDecimal 参与计算（测试侧）。
- **租户越权**：SecondhandSellerSummaryApplicationServiceTest 钉了 404（不存在）/403（跨校）/403（归属缺失）三分支；V2ErrandHandoffInboxEndpointTest 身份只取 token 不接受账号入参、未认证 401 不触服务。
- **失败态/降级**：error-reporter.spec（队列满丢最旧、失败落本地队列重发）、subscribe.spec（配置接口失败静默归 rejected、H5 无宿主 API 不抛错）、tabbar-badge.spec（请求失败返回 null 不把"没核实"写成"已核实为空"）、poster-media.spec（wxacode 503/异常如实降级 link、degraded=true）——降级语义均诚实，无伪装成功。
- **可观测性**：AccountAnonymizationGaugesTest / SecondhandCommentPlaintextGaugesTest / ContentReviewSlaGaugesTest 三条 Gauge 均钉「构造期注册、探针失败保留上次快照、清零可证伪」。
- **配置默认值陷阱**：ErrandOperationSettingsTest 钉 DEFAULTS 逐格等于上线前硬编码（120/120/240min、300bps、配额 20、5km、¥5000）；V2SecretsTest 钉弱 key/同 key/TTL 超限/AES 长度错全部构造期拒绝。
- **安全**：AdminSecurityAlertNotifierTest 钉通知正文只出现 138****8000 与 /24 IP，完整手机号/设备 ID/昵称不进通知；XffTrustChainConfigTest 钉 forward-headers-strategy=native 且 nginx 必须覆写 XFF 为 $remote_addr；AdminIpWhitelistPropertiesTest 钉空配置不限制、CIDR 边界、非法条目 fail-fast。

## 4. 功能完备性缺口
- 无上线前必须补齐的硬缺口。海报 wxacode scene 缺陷（GAP2-P2-001）影响面仅在「后端真配了微信小程序码凭据」时出现，未配凭据走 link 降级不受影响；建议在接通微信凭据前修。

## 5. findings 明细
### GAP2-P2-001 scene 构造与注释意图不符，长 ID 帖海报码会截断 ID
- 位置：`apps/mini-program/src/v2/shared/poster/poster-qr.ts:67-69`
- 问题：注释写「scene 上限 32 字符（微信硬约束）：帖子 ID 截断传入，扫码端自行解析完整路径」，代码却是 `const scene = args.pagePath.replace(/^\//, '').slice(0, 32)`——把**整段含 query 的页面路径**去斜杠后截断当 scene 传，同时把带 `?id=` 的完整 pagePath 当 path 透传。PublicId 为 36 字符，`pages-trade/item/index?id=<uuid>` 整串 >32 字符时 id 被从中间截断；且微信 wxacode.getUnlimited 的 page 参数不得携带 query 串（动态数据应由 scene 承载）。
- 影响：后端接通微信凭据后，长路径帖子的海报小程序码扫开是「残 id 的 item 页」，可能 404 或落到错误商品；测试 poster-media.spec.ts 只断言 wxacode 返回 tempFilePath，未断言 scene 内容，此截断逻辑无测试看守。
- 证据原文：`const scene = args.pagePath.replace(/^\//, '').slice(0, 32)\n  const imageUrl = await fetchWxacodeImage(args.pagePath, scene)`
- 建议：split pagePath 为干净 path（`?` 前半）与 scene（query 串，slice 32），scene 只放商品/帖子 id；并补一条长 id 用例钉 scene 值。处置：A。
- 备注：后端 `/mini-program/wxacode` 如何拆 path/scene 未能在本切片内确认，修复前需与该端点契约对齐。

### GAP2-P3-002 H5 海报 Blob URL 从不释放
- 位置：`apps/mini-program/src/v2/shared/poster/poster-qr.ts:50-51`
- 问题：H5 通道 `const blob = await resp.blob(); return URL.createObjectURL(blob)`，生成的 object URL 在海报画完后从未 `URL.revokeObjectURL`。
- 影响：H5 每次生成/重试海报泄漏一个 Blob URL 与对应内存；弱网重试多次时累积。
- 证据原文：`const blob = await resp.blob()\n    return URL.createObjectURL(blob)`
- 建议：调用方拿到 imageUrl 画完后 revoke，或在本层包装带释放时机的句柄。处置：A。

## 6. 覆盖账本摘要
- 45/45 完整读，无异常项。分段文件读至末行：membership/index.spec.ts→442、WithdrawalAdminQueueTest→157（清单记 78 行，实际 157 行，按 gap 读 81-157）、invite/index.spec.ts→480。明细见 ledger.csv。

## 7. 旧结论复核
- 本切片未携带旧结论条目，无复核对象。

## 8. 死代码与半成品清单
- 无。清单内文件均被对应测试/页面引用（spec 与被测源同目录、IT 被 @Tag("integration") 装配）。

## 9. 本次审不出结论的问题
- `/api/v2/mini-program/wxacode` 后端如何拆分 path/scene、是否对 32 字符 scene 二次截断，需读后端端点代码或真机联调确认（GAP2-P2-001 的影响面最终落在哪一侧）。
- ClamAvVirusScanIT / RedisWsNotifyIT / SchoolDomainSuffixIT 等 @Tag("integration") 真容器 IT 本轮只读未跑，未验证 CI 上实际通过状态。

## 10. 自检（抽 3 条回读核对行号）
1. 回读 poster-qr.ts:68 → 原文确为 `const scene = args.pagePath.replace(/^\//, '').slice(0, 32)`，与 GAP2-P2-001 引用一致，成立。
2. 回读 poster-qr.ts:51 → 原文确为 `return URL.createObjectURL(blob)`，与 GAP2-P3-002 引用一致，成立。
3. 回读 theme.ts:83（抽查"无问题"锚点）→ 原文 `if (process.env.TARO_ENV !== 'weapp') applyPageSkinDom()`，与报告 §3 描述一致，成立。
- ledger 行数 45 = 清单行数 45（PowerShell 比对）；无"读目录当读文件"。
