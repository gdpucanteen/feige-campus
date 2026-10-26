# 二手闲置板块 PM 审查 A：商品浏览 + 发布体验（对标闲鱼/转转）

- 审查时间：2026-10-25
- 范围：V2 小程序二手板块（浏览列表 / 搜索 / 商品详情 / 收藏关注足迹 / 发布）
- 主参考实现：闲鱼 App（双列瀑布流 + 筛选排序 + 卖家信用卡 + 同店推荐 + 9 图发布）
- 代码事实来源（均为 V2 目录，未触碰 V1）：
  - 发现列表 / 详情 / 下单 / 我的在售：`apps/mini-program/src/v2/pages-trade/secondhand-order/index.vue`
  - 全局搜索（含商品域）：`apps/mini-program/src/v2/pages-trade/search/index.vue`
  - 发布/编辑：`apps/mini-program/src/v2/pages-trade/listing-publish/index.vue`、`index.utils.ts`
  - 小程序 API 封装：`apps/mini-program/src/v2/services/api/trade.ts`
  - 契约：`packages/api-contract/openapi.yaml`（`SecondhandListing*`、`GET /api/v2/secondhand/listings`）
  - 后端交付面：`server-v2/feige-web/.../web/rest/trade/V2ListingController.java`
  - 后端仓储：`server-v2/feige-infrastructure/.../db/commerce/JooqSecondhandListingRepository.java`（`scanDesc` 键集翻页，游标=商品 ID/UUIDv7 倒序）

图例：✅ 已有且达标 ｜ 🟡 部分有（需补强）｜ 🔴 缺失

---

## 一、商品浏览体验

### 1.1 列表形态

| 项 | 状态 | 事实与位置 |
|---|---|---|
| 双列瀑布流 | ✅ | 发现 Tab `activeTab==='DISCOVER'` 已是双列（`listingColumns` 按奇偶分列，`v2-sh-order__waterfall/__col`），封面比例一致 + 骨架屏占位。**注意**：全局搜索页 `search/index.vue` 的商品域（`scope==='goods'`）仍是**单列行式**（`v2-search__goods-row`），不是瀑布流——搜索结果是窄结果集，单列可接受，但与发现页视觉不统一。 |
| 价格醒目 | 🟡 | 卡片价签用 `feige-price`（`¥{{priceYuanOf}}`，整数元省略小数），但字号 30rpx 左右、未做"大号加粗"的闲鱼式红价；详情价签同样偏中性。 |
| 成色标签 | ✅ | 卡片/详情都渲染 `CONDITION_LABELS[conditionLevel]` 成色色签。 |
| 包邮标签 | 🔴 | 本项目是"校内在手交付"，**Listing 契约无 shipping/包邮字段**（`SecondhandListing` 无 deliveryMethod/shippingFee），订单发货方式（CAMPUS_PICKUP/EXPRESS/IN_PERSON）在下单时才定。列表无"包邮"概念可渲染。 |
| 自提/面交标签 | 🟡 | 契约有 `tradeLocation`（卖家声明的校内交易/自提点，选填），详情已展示交易地点，但**瀑布流卡片未渲染"面交/自提"角标**。 |

### 1.2 搜索 / 筛选 / 排序

| 项 | 状态 | 事实与位置 |
|---|---|---|
| 关键词搜索 | ✅ | 发现页搜索框 + 快捷品类词 chips；后端 `keyword` 标题子串（≤64 码点，%/_ 转义）。 |
| 分类筛选 | ✅ | `FILTER_CATEGORIES`（教材/数码/日用/美妆/服饰/运动/乐器/其他）chips，后端 `category` 子串交集。 |
| 价格区间筛选 | ✅ | `filterMinPrice/filterMaxPrice` 闭区间（分），min>max 客户端拦截，后端 `minPriceMinor/maxPriceMinor`。 |
| 成色筛选 | ✅ | `CONDITION_FILTERS`（NEW/LIKE_NEW/GOOD/FAIR/BROKEN）精确过滤。 |
| 排序：最新 | ✅（默认） | 后端固定按商品 ID（UUIDv7 时间序）倒序 = 最新优先，无显式排序入口。 |
| 排序：价格↑/↓ | 🔴 | **无排序参数**。契约 GET /listings 只有 cursor/limit/keyword/category/conditionLevel/min/max；`scanDesc` 键集写死 `ID desc`。前端 `discoverQuery()` 不传 sort。 |
| 排序：离我最近 | 🔴 | Listing 只有 `tradeLocation` 文本点，无经纬度列，无法做距离排序（需加坐标列 + 地理索引，本期不做）。 |
| 排序：好评优先 | 🔴 | 列表未 JOIN 卖家评分，无好评排序（需仓储改键集/联表，本期不做）。 |

### 1.3 商品详情

| 项 | 状态 | 事实与位置 |
|---|---|---|
| 大图轮播 | ✅ | `viewingMediaUrls` + `<swiper circular>`，计数 `n/total`，点按 `previewListingMedia` 全屏预览。 |
| 描述 | ✅ | `viewingListing.description` 区块。 |
| 参数（成色/分类） | ✅ | 成色色签 + 分类色签 + 想要数。 |
| 卖家信息卡 | 🟡 | 已有卖家卡（头像/昵称/学生认证角标/相对发布时间/聊天按钮），并调 `getSellerSummary` 展示 `soldCount` + `ratingAverage/ratingCount`。**缺"好评率"百分比**：后端另有 `GET /users/{id}/rating`（`UserRatingSummary.rate` 0–100）未在卖家卡调用。 |
| 卖家认证标识 | ✅ | `sellerVerified()` 学生认证角标。 |
| 同卖家在售其他推荐 | 🔴 | **详情页无内联"同卖家在售"列表**（点卖家卡跳 `user-profile` 橱窗，但详情页内不直接展示）。后端 `GET /users/{id}/listings`（`listUserListings`）已存在可复用。 |
| 猜你喜欢 / 相关推荐 | 🔴 | 详情页无"看了又看/猜你喜欢"。可复用 `listListings({category})` 实现同品类推荐。 |
| 浏览数 | ✅ | `viewCount`（后端读路径原子 +1）。 |
| 商品留言 | ✅ | 留言列表 + 发表 + 删除（#6）。 |

### 1.4 收藏 / 关注 / 足迹

| 项 | 状态 | 事实与位置 |
|---|---|---|
| 收藏 | ✅ | 详情"收藏"走内容收藏夹（`listFavoriteFolders/createFavoriteFolder/addFavoriteItem(targetType='LISTING')`），重复 409 如实提示。收藏列表页 `pages-trade/favorites` 存在。 |
| 想要（❤️） | ✅ | `wantListing/unwantListing` + `wantCount` 公开计数。 |
| 关注卖家 | 🔴 | **无"关注卖家"能力**。只有内容域关注（`pages-trade/follows`），二手卖家无 follow 端点，详情卖家卡只有"聊天"。 |
| 浏览足迹 | 🔴 | 后端无浏览足迹/历史端点；本地无"最近浏览"记录。`viewCount` 是聚合计数，不是个人足迹。 |

---

## 二、发布体验

| 项 | 状态 | 事实与位置 |
|---|---|---|
| 最多 9 图 | ✅ | `IMAGE_MAX_COUNT = 9`，契约 `mediaIds maxItems:9`。 |
| 图片压缩/预览 | ✅ | `chooseMedia({ sizeType:['compressed'] })`，缩略图网格 + 逐张上传状态（uploading/done/failed）+ 失败点按重试 + 2 路并发；首图封面角标。 |
| 标题 | ✅ | 2–80，实时字数。 |
| 描述 | ✅ | 上限 2000（UI）/4000（契约）。 |
| 价格 | ✅ | 元字符串→整数分，全程无浮点。 |
| 原价 | 🔴 | **无原价/划线价字段**。契约 Create/Update/Listing 均无 `originalPrice`。 |
| 成色 | ✅ | 五档 chips。 |
| 分类 | ✅ | 预设 chips + 自定义 ≤32。 |
| 交易方式（面交/快递/自提） | 🟡 | 有 `tradeLocation`（校内自提/面交点，可从地址簿带入）+ `contactPolicy`（仅私信/可当面验货）；**无独立"快递/包邮"交易方式选项**（与校园手交付定位一致）。 |
| 匿名发布 | ✅ | `anonymous` 开关。 |
| 编辑 | ✅ | `?listingId=` 进编辑模式，PATCH 全字段回填（含 contactPolicy 回显防静默降级）。 |
| 下架 | ✅ | `POST /{id}/remove`（ON_SALE/LOCKED→REMOVED），终态不可复活，重复 409。 |
| 重新上架 | 🔴 | 下架是**领域终态**（契约明示"终态不可复活"），无 republish 端点；再售只能重新发布新商品。 |
| 删除 | 🔴 | 无硬删除端点；`remove` 即软下架终态（二手无"回收站"）。 |
| 草稿保存 | ✅ | `DRAFT_STORAGE_KEY`，`restoreDraft()` 恢复。 |
| 发布防抖 | ✅ | 草稿 300ms 防抖写盘（`draftSaveTimer`）；提交 `submitting` 置灰 + Idempotency-Key；上传中/失败禁提交。 |

---

## 三、补齐优先级与本轮动作

### P0（本轮已补，复用现有 API，无契约变更）✅ 已落地
1. ✅ 详情卖家卡补**好评率**：新增 `loadSellerRating` 调 `getUserRating`（GET /users/{id}/rating），展示 `好评率 x%`，`totalCount=0` 回落"暂无评价"，绝不把 0% 当事实。
2. ✅ 详情页补**同卖家在售**内联横滑区：新增 `loadSellerOtherListings` 复用 `listUserListings`（GET /users/{id}/listings），剔除当前商品，封面复用 `ensureListingMedia(item,'cover')`。
3. ✅ 详情页补**猜你喜欢**：新增 `loadRelatedListings` 复用 `listListings({category})`，剔除当前商品与同卖家已列，最多 6 条双列小卡。
4. ✅ 瀑布流卡片 + 详情补**"面交/自提"角标**：新增 `handoffTagOf(listing)`，`tradeLocation` 非空时渲染。
   - 改动文件：`apps/mini-program/src/v2/pages-trade/secondhand-order/index.vue`；四语言 `packages/i18n/src/locales/*/mini.json` 新增 5 个键（noRatingYet/positiveRate/moreFromSeller/youMayLike/inPersonPickup）。

### P1（本轮未做，记录为后续；原因见下）
5. ⏸ 发现列表**排序切换**（最新/价格↑/价格↓）。
   - **不做原因**：现有 `scanDesc` 键集写死 `ID desc`（UUIDv7 时间序），价格排序需要 `(price_minor, id)` 复合键集游标——改 `findPageByTenantForBrowse` 端口签名会波及 ~9 处调用点（含 `CommerceV18AdaptersIT` 集成测试与 2 个 test double），且需新增价格键集的集成测试验证分页不重不漏。为不在本轮引入未验证的分页正确性风险，按纪律延后。
   - **后续设计**：`GET /listings` 增 `sort` 枚举（NEWEST/PRICE_ASC/PRICE_DESC，默认 NEWEST）；仓储增 `scanByPrice`，游标编码为 `priceMinor|idHex`（对客户端不透明）；前端发现页加排序 chips。
6. ⏸ 全局搜索页 `search/index.vue` 商品域单列结果改双列（发现页已是双列，搜索页为窄结果集单列可接受，视觉统一可后续做）。

### P2（本轮不做，记录为后续）
- 离我最近排序（需 Listing 加经纬度列 + 地理索引）。
- 好评优先排序（需列表联表卖家评分键集）。
- 关注卖家（需 follow 端点 + 卖家关系表）。
- 浏览足迹（需足迹表 + 列表端点，或先做本地"最近浏览"）。
- 原价/划线价（需 Listing 加 `original_price` 列 + Flyway + 契约）。
- 重新上架/删除（领域终态设计，需产品决策是否放开 REMOVED→ON_SALE）。
- 发布"快递/包邮"交易方式（与校园手交付定位一致，本期不加）。

---

## 四、验证结果（2026-10-25 实跑）
- ✅ `pnpm type-check`（mini-program，vue-tsc --noEmit）：**通过**（exit 0，无错误）。
- ✅ `pnpm vitest run`（i18n.spec.ts + secondhand-order/index.spec.ts）：**157 passed**（i18n 63 + 组件 94），四语言键对齐、组件既有行为未破坏。
- ℹ️ `pnpm type-check` 全仓时有一处 **admin 侧既有漂移**（`AdminSecondhandFeeSnapshot`/`SecondhandListingTakedownRequest` 生成类型缺失），位于 `apps/admin/src/v2/api/admin.ts` 与 `views/secondhand/fee-snapshots.vue`，**与本次二手浏览/发布改动无关**（本次未触碰 admin），属既有契约漂移，不在本任务修复范围。
- ℹ️ 契约门禁 `check-contract-sync.mjs`：本轮**未改 OpenAPI**（P0 全部复用现有端点），无契约漂移；后续做 P1 排序时需同步更新 OpenAPI + 重新生成类型 + 跑该门禁。
- 后端价格键集排序的集成测试需 Docker（`-Pintegration`），本机 Docker 29.8.0 可用，但因本轮未改后端，未触发。

