# GAP2-b20 低代码渲染层/小程序基建/server 测试桩 逐行审查报告（L1）

> 审查范围：`apps/mini-program/src/v2/lowcode/render/**`、`apps/mini-program/src/v2/services/api/**`、`apps/mini-program/src/v2/i18n/**`、`apps/mini-program/src/build/**`、`apps/mini-program/src/custom-tab-bar/index.js`、`apps/mini-program/src/env.d.ts`、`server-v2/feige-infrastructure/.../db/platform/{RecordingDatabase,UnconfiguredNotificationChannelAdapterTest}.java`，45 文件；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

## 1. 结论摘要
- 覆盖：清单 45 文件，完整读 45，未读 0（清单第 5 列"总行数"对 4 个文件已过期：transports.ts 103→111、node-view.ts 84→89、render-consumption.spec.ts 103→114、RecordingDatabase.java 168→144、UnconfiguredNotificationChannelAdapterTest.java 77→66；按实际末行读完并已在 ledger 标注）。
- 发现：P0 0 / P1 0 / P2 1 / P3 6；A 5 / B 1 / C 1。
- 一句话判断：本切片全是低代码展示组件、i18n/路由测试与测试桩，**无业务资金/订单/越权逻辑**，不直接阻断上线；唯一实质问题是 SwiperBanner 异步数据不响应（P2，组件级，A 类可直接修）。

## 2. 最致命的 3 条
1. **GAP2-P2-001** `apps/mini-program/src/v2/lowcode/render/components/LowcodeSwiperBanner.vue:28-31` — `const slides = props.slides ?? []` 等四个 props 在 setup 一次性捕获，未用 computed；数据源异步取数后 slides 到达时轮播仍空白。
2. **GAP2-P3-005** `apps/mini-program/src/v2/lowcode/render/node-view.ts:85-87` — not-implemented 节点返回的 view 仍携带 rootTapActionId，是否会被 fallback 占位绑 tap 触发动作，需 L2 核 LowcodeNode.vue。
3. **GAP2-P3-001** `LowcodePriceTag.vue:4-5` / `LowcodeOrderCard.vue:9` — price number 原样渲染，无 toFixed(2)/千分位；金额展示一致性需契约定型。

## 3. 逻辑正确性判读（按 3.1 逐项）
- **状态机/并发/事务**：本切片无业务状态机；按钮 disabled 分支（LowcodeButton.vue:57）正确不抛事件；tab-bar onTap 路由分流（switchTab vs navigateTo）与 TAB_PAGES 一致。
- **金额账务**：price/originalPrice 为展示层 number，无 BigDecimal/double 计算；金额单位定型在契约层（B 类，见 P3-001）。
- **租户越权**：本切片无鉴权判定；`transports.ts:69` isAuthenticated 直读 `v2_access_token` storage key，已有 R-15 注释登记为有意收敛（渲染层不引 Pinia），过期 token 由请求 401 刷新处理——可接受。
- **失败态/降级**：`transports.ts` openExternal/navigateBack/navigateToLogin 均 `.catch` 给 toast；openExternal 在 weapp 降级为复制链接而非伪装打开成功（符合"显式降级"）；`UnconfiguredNotificationChannelAdapterTest` 断言未配置渠道抛 CAPABILITY_NOT_CONFIGURED 且 retryable=false、externallyWired=false（fail-closed 到位）；`custom-tab-bar/index.js` storage 解析失败回退 DEFAULT_CONFIG。
- **契约一致性**：action-token-matrix.spec.ts、render-consumption.spec.ts、h5-routes.spec.ts、a11y-font-scale.spec.ts 四组守护测试把"假能力/路径漂移/token 未定义"钉在 CI；本切片未发现组件与契约 propsSchema 脱节（OperationSlot.link 待核，见 P3-002）。
- **可观测性**：`transports.ts:102-111` track() 在 reportEvent 不可用时落 console.warn（非吞错）。
- **测试质量**：campus.spec.ts / content.media.spec.ts / client-version.spec.ts 均真断言且 mock 掉的是 apiClient 而非被测逻辑本身；RecordingDatabase 用 MockConnection 记录绑定值，断言 CAS 谓词/唯一键冲突（测试基建质量高）。

## 4. 功能完备性缺口
- 无上线前必须补齐项。P2-001 建议组件修复（约 0.5 人日），但低代码轮播是否真在异步数据源场景使用需 PM 确认；若首版 Banner 由静态模板喂入，可延后。
- 金额展示格式（P3-001）需 PM/契约定口径（元 vs 分、是否千分位），约 0.5 人日。

## 5. findings 明细
见 `GAP2-b20-findings.csv`，共 7 条（P2×1、P3×6）。

## 6. 覆盖账本摘要
- 45/45 文件完整读，全部 read_to_line=实际末行。
- 异常项：5 个文件清单"总行数"过期（transports/node-view/render-consumption.spec/RecordingDatabase/UnconfiguredNotificationChannelAdapterTest），已按实际行数读完并在 ledger note 标注。
- 其余指向 ledger csv。

## 7. 旧结论复核
本切片未携带旧报告条目；无旧结论可复核。

## 8. 死代码与半成品清单
- `LowcodeOperationSlot.vue:22` `link?: string` 声明未消费（P3-002）。
- `apps/mini-program/src/v2/lowcode/render/components/LowcodeSpacer.vue` 为占位空组件（注释说明尺寸由 root 样式承担，非死代码）。

## 9. 本次审不出结论的问题
- not-implemented 节点 rootTapActionId 是否被 LowcodeNode.vue 绑定到 fallback 占位（需跨文件 L2）。
- 低代码轮播在真实页面是否走异步数据源（需看运营模板/数据源配置）。
- weapp 真机跑马灯/自定义 tabBar 深色模式与 storage 时效（需真机）。

## 10. 自检（抽 3 条回读核对）
1. GAP2-P2-001：grep 确认 `const slides = props.slides ?? []` 等在 LowcodeSwiperBanner.vue:28-31，未用 computed。**成立**。
2. GAP2-P3-002：grep `link` 仅命中 LowcodeOperationSlot.vue:22 一行（声明），模板/script 无引用。**成立**。
3. GAP2-P3-003：grep 确认 LowcodeIcon.vue:24 为 `'font-size': \`${props.size}rpx\``，无 calc(...*var(--feige-font-scale))；a11y scanner 正则不命中内联对象写法。**成立**。
