# 方向 A：分享海报生成 · PM 审查报告

- 日期：2026-10-28
- 范围：`apps/mini-program/src/v2/`（V2-only，不引入新库，Taro 原生 canvas 2d）
- 对标：闲鱼商品海报 / 小红书分享图

---

## 0. 现状盘点（先承认已有，再定增量）

feed 帖子分享海报**已上线**（`pages/feed/index.vue` L569–L795 + `index.weapp.spec.ts` 全量用例）：

| 能力 | 现状 |
| --- | --- |
| weapp | canvas type="2d" 节点现画（600×840 逻辑尺寸 × dpr），QRCode.create 纯 JS 画模块矩阵，canvasToTempFilePath → saveImageToPhotosAlbum 存相册 |
| H5 | 离屏 canvas → toDataURL → `<a download>` |
| 二维码内容 | `buildShareLink(contentDetailPath(id))` → H5 hash 链接；未注入 `TARO_APP_H5_ORIGIN` 时 link=null → 码区降级文案，不伪造 |
| 相册授权 | saveImageToPhotosAlbum reject → toast「保存失败（需要相册权限）」，不伪装成功 |
| 分享卡片 | `onShareAppMessage` **不带 imageUrl**：商品/帖子图走 `/media/{id}/download-url` 分钟级 TTL 签名 URL，接收方打开卡片时已过期（secondhand-order L1180–L1187 注释同判） |

**缺口**：海报绘制逻辑约 230 行全部耦合在 feed/index.vue 内，二手商品/跑腿单无法复用；二手详情只有原生转发卡片（无海报入口）。

## 1. 场景优先级

| 场景 | 价值 | 本期结论 |
| --- | --- | --- |
| 二手商品详情「生成海报」 | **最高**：卖家拉新成交是平台收入来源；闲鱼/小红书均以商品海报为分享主力；主图+价格是转化核心 | **本期实施** |
| feed 帖子 | 已上线；本轮只做「抽共享模块」重构，行为零变化（weapp 快照用例锁定） | **本期实施（重构，不加功能）** |
| 跑腿单 | 低频（单值低、时效短）；errand-order 页已有 useShareAppMessage 转发卡片；海报主图为零（跑腿无图），版式退化为纯文字卡片，转化弱 | **本期不做**，记为 follow-up |

## 2. 版式（二手商品海报，600×840 逻辑画布，与 feed 海报同尺）

```
┌─────────────────────────────┐
│▓▓▓ 品牌色条 10px (#4f46e5)▓▓│
│ 肥哥校园        来自 肥哥校园 │  y≈76
│                             │
│  ┌───────────────────────┐  │
│  │     商品主图（封面图）  │  │  y 110–450，44–556
│  └───────────────────────┘  │
│  ¥128  原价¥199              │  y≈500，价格大字 feige-price 同款色
│  标题两行截断 …              │  y≈540–580
│  @卖家 handle · 同城交易      │  y≈610
│                             │
│  ▢▢ 扫码查看这件商品         │  QR 216×216 @ (44, H-292)
│  ▢▢ 直达商品详情，联系卖家    │
└─────────────────────────────┘
```

- 安全边距：左右 44px（与 feed 海报一致）；QR 区距底 292px 固定，weapp 相册裁切安全区。
- 品牌元素：色条 `#4f46e5`、品牌字「肥哥校园」复用 feed 海报同款（同一枚共享常量，不两处写色值）。
- 价格：`priceAmountMinor`（long 分）格式化——整数元省略小数，与搜索页 `goodsPriceOf` 同算法。
- 划线价：有 `originalPriceMinor` 时渲染（小字删除线）。
- 仅 `state === 'ON_SALE'` 显示入口：SOLD/REMOVED 商品不具备营销价值，不产出海报。

## 3. canvas 绘制方案

- **weapp 优先**：canvas type="2d" 节点（与 feed 同一套 `Taro.createSelectorQuery().fields({node:true,size:true})` 路径），dpr = `getSystemInfoSync().pixelRatio || 2`。
- **网络图**：商品封面 = `getMediaDownloadUrl(mediaId)` 现签短时效 URL → `Taro.downloadFile` 落临时路径 → `canvas.createImage()` 加载后 `drawImage`。**必须先下载再画**——weapp canvas 2d 不支持直接画远程 URL。
  - 下载/加载失败 → 主图区画灰底 + 「暂无图片」占位块，海报仍出，不阻塞存相册。
- **二维码**：`QRCode.create(link)` 按需动态 import（~35KB，不进主包 chunk，feed 已验证）；weapp 画模块矩阵（与 feed 同函数），H5 画 data URL `<img>`。
- **失败降级链**（任何一环失败都不出错白屏）：
  1. qrcode 库加载失败 / link 为空（weapp 未注入 `TARO_APP_H5_ORIGIN`）→ 码区画降级文案「二维码生成失败，可复制链接分享」（复用现有文案）；
  2. 主图下载失败 → 灰占位块；
  3. canvas 节点取不到 → toast「海报未生成，请重新打开」（复用现有文案）；
  4. 绘制异常 → toast「海报生成失败，请重试」（新文案），不写半成品。
- **H5**：商品图是远程签名 URL，`toDataURL` 会被污染抛 SecurityError——方案：`img.crossOrigin='anonymous'` 尝试；onerror/污染时 catch toDataURL，自动重绘为无主图版（码区/文字保留），仍可下载。**不伪装成功**。

## 4. 保存相册授权流程

沿用 feed 已验证流程，抽成共享函数 `saveWeappCanvasPoster(canvasNode)`：

1. `canvasToTempFilePath({canvas, fileType:'png'})` → `saveImageToPhotosAlbum({filePath})`；
2. reject 一律 toast「保存失败（需要相册权限）」（微信 wx.saveImageToPhotosAlbum 在用户拒绝授权时返回 `auth deny`，引导用户去 设置→隐私→相册 开权限——toast 文案如实说明，不承诺自动跳转）；
3. 成功 toast「海报已保存到相册」。
4. H5：data URL → `<a download>`（文件名 `feige-listing-share.png`）。

## 5. 与上一轮分享核验的衔接（可行性确认）

- 分享转发卡片**不带 imageUrl** 的约束是「签名 URL 分钟级 TTL + 接收方打开时已过期」——该约束只针对**微信转发卡片的托管图**。
- 海报是**用户主动点开分享面板时实时 canvas 绘制**：画主图前现签 download URL + 立即 downloadFile，TTL 在秒级使用窗口内有效，**不受此约束**。结论：商品海报可带真主图，方案可行。
- weapp 海报码内容 = H5 落地链接（与 feed 帖子同口径）；weapp 内扫码识别依赖微信扫一扫能力，接收方在 weapp 内长按识别二维码图片即可跳 H5。

## 6. 共享模块结构（新建 `shared/poster/`）

| 文件 | 职责 | 可测性 |
| --- | --- | --- |
| `poster-shared.ts` | 常量（W/H/margin/色值/QR 尺寸位置）+ `wrapPosterBody` 文本换行 + `paintQrMatrix` 矩阵绘制 + `paintBrandHeader` + 降级文案绘制 | 纯函数，ctx mock 单测 |
| `poster-save.ts` | `saveWeappCanvasPoster(canvasNode, t)` / `downloadH5Poster(dataUrl, name)` 两端分流与 toasts | Taro mock 单测 |
| `poster-images.ts` | weapp `downloadMediaToTempPath(url)`（downloadFile 包装+失败返回 null） | Taro mock 单测 |

feed/index.vue 改为 import 上述共享件（可观测行为不变：canvas id、600×840×dpr、矩阵画法、toast 文案逐字不变——`index.weapp.spec.ts` 回归锁定）；secondhand-order 页用同一组原语拼商品版式。

## 7. i18n 增量（4 语言包对齐，`i18n.spec.ts` 反向校验）

新增 zh-CN（en/zh-TW/ja 同键补位）：
- `generate-poster`：「生成海报」
- `scan-to-view-this-listing`：「扫码查看这件商品」
- `jump-to-listing-detail-and-contact`：「直达商品详情，直接联系卖家」
- `poster-generate-failed-retry`：「海报生成失败，请重试」

复用现有：save-poster / generating-poster / poster-not-generated-open-again / posterSaved / posterSaveFailed / feige-campus / from-feige-campus / failed-to-generate-qr-code-copy-the-link-to-shar。

## 8. 非目标（本期不做）

- 跑腿单海报（无主图、低频）；
- 后端小程序码接口（weapp 原生码）——现有 H5 链接二维码已满足「扫码直达」，微信小程序码需 `wxacode` 后端接口+场景值设计，列为 follow-up；
- 海报模板 A/B、头像圆形绘制、滤镜。
