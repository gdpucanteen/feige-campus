# W2-D 二手线逐按钮对标闲鱼（wave2/L2 横切对标）

> 课题：W2-D-bench-idle。只读。
> 本系统一侧结论均带 `apps/mini-program/src/v2/**:行号`（已回读源码核对）；闲鱼一侧仅为**公开功能观察**（闲鱼 App/网页公开可观察到的功能集），不推断其内部实现、风控算法、结算细节。
> 校园场景判据：**1–3 校自营、学生认证（学号/学生证）强身份、校内手交付为主、无第三方商户**。凡平台级能力在该规模下不产生收益的，判"不需要"。
> P0 口径假设：三条业务线全量上线。

---

## 1. 二手线流程排布（本系统全部入口，按流程归位）

| 环节 | 本系统入口（file:line） | 闲鱼公开功能观察 | 归类 |
|------|----------------------|----------------|------|
| **发布** | | | |
| 发布 FAB | pages-trade/secondhand-order/index.vue:1132 `goPublish` | 发布闲置按钮 | 两边都有 |
| 拍照/相册/重传/删图/排序 | pages-trade/listing-publish/index.vue:90-95 区（pickAndUploadImages/pickFromAlbum/retryOne/removeImage/moveImage） | 多图、拍照、相册 | 两边都有 |
| 标题/描述/售价/原价 | listing-publish:100-114 | 标题/描述/价格 | 两边都有（原价未即时清洗 F1-P3-007） |
| 分类(+自定义)/成色 | listing-publish:100-103（chips+category v-model；conditionLevel） | 类目/成色 | 两边都有 |
| 交易方式(自提/快递) | listing-publish:104 `tradeMode` | 自提/邮寄 | 两边都有 |
| 联系方式策略(仅私信/可当面验货) | listing-publish:180 `contactPolicy`（DM_ONLY / F2F） | 留微信/私信 | 两边都有 |
| 交易地点 | listing-publish:105 + secondhand-order:604 展示 tradeLocation | 位置/附近 | 两边都有 |
| **匿名开关** | listing-publish:188-192 `anonymous` | 闲鱼无"匿名发布"（实名化为主） | **我们有&闲鱼无（特色）** |
| 草稿自动保存 | listing-publish:21（watch 300ms 防抖） | 闲鱼有草稿 | 两边都有 |
| 资格闸门(学生认证/会员) | listing-publish:2 `goVerification/goMembership` | 无校园资格闸 | **我们有（校园特色）** |
| 一键转卖(从已购订单转卖) | 无入口（我卖的卡片 :274-292 仅编辑/下架/重上架/删除） | 闲鱼有"一键转卖" | **闲鱼有&我们无（缺口，判不需要）** |
| 擦亮/刷新/置顶推广 | 无（排序仅 LATEST 等 secondhand-order:115 setSortMode） | 闲鱼有"擦亮"、付费置顶 | 闲鱼有&我们无（不需要/运营位） |
| 发布视频 | 无（仅图片） | 闲鱼支持视频 | 闲鱼有&我们无（P3 增强） |
| **浏览/搜索** | | | |
| 发现 tab / 商品卡 | secondhand-order:36/:155 openListing | 首页信息流 | 两边都有 |
| 搜索框/快捷词/历史/热搜 | secondhand-order:50-64；pages-trade/search/index.vue:2-8 | 搜索/历史/热搜 | 两边都有 |
| 分类/成色/价格区间筛选 | secondhand-order:74/:90/:105 | 类目/成色/价格 | 两边都有 |
| 排序 | secondhand-order:115 setSortMode（LATEST 等，:2190） | 最新/价格/距离 | 两边都有 |
| 距离/位置半径筛选 | 无（:74-115 筛选区无 distance；租户内天然同校） | 闲鱼有"附近/距离" | 闲鱼有&我们无（**判不需要**，1-3 校=同租户同城） |
| 仅自提/仅快递筛选 | 无（:74-115 无 tradeMode 筛选） | 闲鱼可筛"面交/邮寄" | 小缺口（校园自提占比高，建议加） |
| 发布时间筛选 | 无 | 闲鱼可筛"一天内/三天内" | 小缺口 |
| 想要/收藏/收藏夹 | secondhand-order:643 toggleWant / :648 favoriteListing；pages-trade/favorites | 想要/收藏 | 两边都有 |
| 浏览历史/关注卖家/关注 | pages-trade/browse-history、followed-sellers、follows | 足迹/关注 | 两边都有 |
| 卖家主页(关注/粉丝/好评率) | pages/user-profile/index.vue:25-29（following/followers/ratingSummary） | 卖家主页/好评率 | 两边都有 |
| **沟通** | | | |
| 咨询卖家/起会话 | secondhand-order:665 handleInquire / :493 contactOrderPeer | 私聊卖家 | 两边都有 |
| 发消息/失败重发 | pages/chat/index.vue:178 handleSend / 失败气泡重发(clientMessageId 幂等) | 发消息/重发 | 两边都有 |
| **已读回执** | chat:115 气泡"已读"/:1108 markDmMessageRead / :756 showReadState(已读数/未读/对方最后阅读时间) | 闲鱼有已读 | 两边都有（我们已读详情更细） |
| **撤回(二次确认)** | chat:1129 onRecall（showModal 确认→recallDmMessage）；撤回不释放陌生名额 :657 | 闲鱼限时撤回 | 两边都有；**差异：未见撤回时限校验（chat:1129-1138 无时间窗判断，未能确认）** |
| 复制/转发/引用 | chat:1223-1236 | 复制/转发 | 两边都有 |
| 拉黑/举报/免打扰 | chat:736 block / reportUser / muteDmConversation | 拉黑/举报 | 两边都有 |
| 陌生消息 3 条请求门槛 | chat:143-151 / :531（DM_REQUEST_LIMIT） | 闲鱼无该门槛（交易场景开放沟通） | **我们有(偏严格)** |
| 消息内插商品/订单卡片快捷发送 | 无（chat 输入 :161 纯文本 v-model=draft） | 闲鱼聊天内可一键发商品卡/订单卡/物流卡 | **闲鱼有&我们无（体验差异）** |
| 语音消息/发送位置 | 无（无语音录制、无位置消息） | 闲鱼有语音、发位置 | 闲鱼有&我们无（校园面交可发位置，建议补位置） |
| **下单** | | | |
| 立即购买(带议价 offerId) | secondhand-order:1123 handleCreateOrder；:1474 effectiveOrderPriceMinor(acceptedOffer) | 立即购买 | 两边都有 |
| 一口价 | 售价 priceAmountMinor（listing-publish:103） | 一口价 | 两边都有 |
| **议价(我要还价/提交/撤销)** | secondhand-order:658 openOfferSheet / :1163 submitOffer / :678 cancelMyOffer | 闲鱼有"还价" | 两边都有 |
| 接受/拒绝还价 | secondhand-order:782 acceptOffer / :783 rejectOffer；pages-trade/offers:58/:73 | 闲鱼接受报价 | 两边都有；**差异：接受/拒绝/撤销还价均无二次确认（offers:58/:73/:114）** |
| 地址簿/一键填交易地点 | secondhand-order:789 addressPicker / :793 | 收货地址 | 两边都有 |
| **支付** | | | |
| 去支付(微信 requestPayment) | secondhand-order:364/:1080 handlePay；503 渠道未装配诚实文案 | 支付宝/微信担保 | 两边都有 |
| **平台担保(确认收货才放款)** | TradeEscrowState（server-v2/.../domain/trade/TradeEscrowState.java）；前端 handleComplete :444/:1092 requestEscrowRelease | 闲鱼支付宝担保交易 | 两边都有 |
| 二手保证金/卖家保证金 | 无（feige-commerce 内无 deposit/earnest，仅 TradeEscrowState 担保） | 闲鱼部分类目/卖家缴纳保证金 | 闲鱼有&我们无（**判不需要**，学生认证=强身份） |
| **发货/收货** | | | |
| 发货方式(自提/快递) | secondhand-order:417 shipForm.mode | 自提/快递 | 两边都有 |
| 填运单号发货 | secondhand-order:428/:992 handleShip（运单号校验） | 填单号/选物流公司 | 两边都有；**差异：仅填单号，无物流轨迹查询/物流公司选择** |
| 跑腿代取送达 | secondhand-order:433 handleErrandDelivery（ErrandSource 挂二手单） | 闲鱼无内置跑腿 | **我们有（特色）** |
| 确认收货(二次确认) | secondhand-order:378/:1086 handleConfirm | 确认收货 | 两边都有 |
| 卖家放款/平台佣金快照 | secondhand-order:444/:1092 requestEscrowRelease；SecondhandFeeSnapshot | 平台抽佣 | 两边都有 |
| 退货(标记退货收到) | secondhand-order:452/:1098 handleReturnGoods | 退货 | 两边都有 |
| 订单进度轴(主/付款/担保/发货/结算) | 后端五轴 SecondhandOrder；前端状态筛选 chips :316 | 闲鱼物流/订单进度 | 两边都有 |
| **评价** | | | |
| 星级/评价标签/提交 | secondhand-order:508/:1032 setOverallRating / :516 appendRatingTag / :529/:1053 handleRate | 评价/好评 | 两边都有 |
| 好评率外显 | user-profile:27-29 ratingSummary(rate/totalCount) | 闲鱼好评率/芝麻信用 | 两边都有；**差异：仅"好评率"，无差评数/纠纷率/信用分独立外显** |
| 信用分/芝麻信用对接 | 无（无 credit/score 字段，user-profile:23-29 仅关注/粉丝/好评率） | 闲鱼展示芝麻信用极好/优秀 | 闲鱼有&我们无（**判部分需要**：学生证比芝麻信用更硬，但缺纠纷率对外显） |
| 追评/解释差评 | 无（rateSecondhandOrder 一次性） | 闲鱼可追评 | 小缺口 |
| **售后/仲裁** | | | |
| 申请退款/撤回退款 | secondhand-order:396/:925 handleRefund / :405/:935 handleWithdrawRefund | 申请退款 | 两边都有 |
| 同意/拒绝退款(卖家) | secondhand-order:1004/:1015 handleApprove/RejectRefund | 卖家同意/拒绝 | 两边都有 |
| 发起仲裁/诉求类型/举证图片/说明 | secondhand-order:467/:951 handleArbitration / :463 claimType / :478 chooseEvidence / :485 submitEvidence | 客服介入/小法庭 | 两边都有 |
| 管理员受理/裁决(赔偿金额+理由+OTP) | apps/admin secondhand/disputes.vue、orders/index.vue FORCE_REFUND(OTP) | 闲鱼客服裁决 | 两边都有 |
| 协商时间线 | admin-orders 详情+时间线（pages-trade/admin-orders:210 openDaily） | 闲鱼有协商记录 | 两边都有 |
| **转卖/下架** | | | |
| 编辑/下架(二次确认)/重新上架/删除(二次确认) | secondhand-order:274 editListing / :279 handleDelist(showModal) / :287 handleRelist / :292 handleDeleteListing | 编辑/下架/删除 | 两边都有 |
| 管理员上架/下架/封禁/审核通过/拒绝/下架 | apps/admin secondhand/catalog.vue、review.vue（APPROVE/REJECT/TAKE_DOWN） | 闲鱼官方下架 | 两边都有 |
| 拖拽排序(运营) | pages-trade/admin-listings:105-122 长按拖拽保存 | 闲鱼无卖家运营排序 | **我们有（自营特色）** |
| **举报下架联动** | | | |
| 举报商品/举报用户 | secondhand-order:653 openListingReport / :1190 submitListingReport；user-profile reportUser | 举报 | 两边都有 |
| 举报累计自动下架/限流 | 无（admin review 为人工 TAKE_DOWN/封禁，无自动阈值联动） | 闲鱼有风控自动下架/限流（公开可观察到"违规被下架"） | 闲鱼有&我们无（**判暂不需要**，1-3 校人工审核够用） |

---

## 2. 特别对比专项（8 项）

| 专项 | 本系统 | 闲鱼（公开功能观察） | 校园 1-3 校自营是否真需要 | 结论 |
|------|--------|------------------|------------------------|------|
| 一口价/议价 | 一口价 + offer 议价（PENDING→ACCEPTED/REJECTED/CONSUMED）；但接受还价**无二次确认**（offers:58），且 ACCEPTED 后"去下单"跳商品页而非订单页（offers:108，F1-P2-003），买家易错过报价有效期 | 一口价 + 还价，接受后直接引导下单 | **需要修**：接受还价=达成约定，误点/错过有效期会导致纠纷 | W2-D-P2-001 |
| 保证金 | 无二手卖家保证金（仅平台担保 TradeEscrowState） | 部分类目/卖家缴保证金 | **不需要**：学生证+学号+平台担保已构成强约束，收保证金增加学生摩擦 | 不补 |
| 验货担保 | 平台担保（确认收货才放款）+ contactPolicy F2F"可当面验货"标签 | 支付宝担保 + "验货宝"第三方验机（高值数码） | **不需要第三方验机**：校园二手以教材/生活用品为主；但"可当面验货"仅为标签，无验货流程时间戳，**建议在仲裁时允许标注当面验货结果** | 不补大功能，小增强 |
| 信用分与差评 | 好评率 ratingSummary 外显（user-profile:27-29），星级+标签；**无差评数/纠纷率/信用分独立外显** | 芝麻信用等级、好评率、差评 | **部分需要**：学生证比芝麻信用更硬，但买家无法在下单前看到该卖家纠纷/退款率；建议把仲裁败诉率/退款率并入卖家主页 | W2-D-P2-002 |
| 举报下架联动 | 人工举报→管理员人工审核下架（admin review TAKE_DOWN）；无自动阈值 | 举报/风控自动下架、限流 | **暂不需要**：1-3 校审核队列小，人工 TAKE_DOWN 可控；但建议加"同一商品累计 N 次举报自动临时下架待审"，省人力 | W2-D-P3-001（可选） |
| 图片防盗 | 无图片水印（listing-publish 上传链路无 watermark） | 商品图带闲鱼水印 | **不需要强防盗**：校园内盗图成本低收益低；但加"飞ige"水印成本极低，可作为品牌识别 | W2-D-P3-002（可选） |
| 搜索筛选维度 | keyword/category/condition/price/sort；**缺距离（不需要）、缺"仅自提/仅快递"、缺发布时间** | 距离/包邮/成色/价格/发布时间/信用 | **需要补两个轻筛选**：仅自提（校内手交付高频）、发布时间（新鲜度）；距离筛选用不到 | W2-D-P2-003 |
| 消息已读与撤回 | 已读回执+已读详情（chat:1108/:756）、撤回二次确认（:1129）；**未发现撤回时限校验**（未能确认是否有服务端时限） | 已读、限时撤回 | **需要核对**：撤回无时限可能让买家下单前卖家撤回关键承诺（成色/价格），应在服务端加"下单后/成交后不可撤回"或时限 | W2-D-P2-004 |

---

## 3. 差异优先级建议

**上线前建议补齐（P2，B 类 PM 决策为主）：**
1. 议价接受/拒绝加二次确认 + ACCEPTED 报价直接跳预填订单页（而非商品页）——直接减少议价纠纷。
2. 卖家主页增加"纠纷率/退款率"对外显（复用仲裁/退款统计，零新采集）。
3. 商品列表加"仅自提"和"发布时间"两个轻筛选（复用现有 filter 参数，前端加 chips）。
4. 核对聊天撤回时限：服务端对"已被买家引用/已进入下单流程"的消息禁止撤回。

**可暂缓（P3，A/B 类）：**
- 图片加"飞ige"水印（纯前端/对象存储处理，成本低）。
- 消息内插入商品卡/订单卡快捷发送（体验优化，非阻塞）。
- 举报累计 N 次自动临时下架（审核团队上量后再做）。
- 一键转卖（毕业季教材场景可后置）。

**明确不补（校园 1-3 校自营判据下）：**
- 距离/位置半径筛选（租户=同校，天然同城）。
- 二手卖家保证金（学生证+平台担保已覆盖）。
- 第三方"验货宝"高值数码验机（校园品类不匹配）。
- 芝麻信用分对接（学生证更硬）。
- 视频发布、擦亮/付费置顶推广（运营规模未到）。

---

## 4. 与 wave1 既有 finding 的关系
- W2-D-P2-001 同时复用 F1-P2-003（offers:108 跳转目标）与"接受还价无二次确认"（W1-15a offers 表 B 列）。
- W2-D-P2-003 中"价格 NaN 守卫缺失"为 F1-P3-010（search:645），"原价输入未清洗"为 F1-P3-007（listing-publish:114），不重复立账，指向既有 finding。
- 闲鱼一侧全部标注"公开功能观察"，未验证其内部风控/结算/信用算法，未写成确定事实。
