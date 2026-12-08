# 低代码样式消费矩阵（Phase 0 结果）

日期：2026-11-28　对象：`feige-campus` 页面装修平台 v3
脚本：`scripts/v2/audit-lowcode-style-consumption.mjs`
机器可读矩阵：`audit-findings/2026-11-28-lowcode-style-matrix.json`

## 1. 结果

| 指标 | 数值 |
| --- | ---: |
| 注册组件 | 60 |
| 声明样式键条目 | 2460 |
| 组件分支显式消费（direct） | 234 |
| 仅外层统一套用（outer） | 2226 |
| 被自带卡面盖住（covered） | **0** |
| 未映射到分支的布局族 | 4 |

`--check` 退出码 0，CI 已接入 `ci-v2.yml`。

## 2. 这次修掉的 70 个 covered

首次运行发现 5 类自带内层卡面的组件各有 14 个视觉键只落外层：

- `post-card`
- `order-card`
- `user-card`
- `notice-bar`
- `data-card`

具体是：逐边边框（上/右/下/左）、逐边颜色、逐角圆角、`boxShadow`、`borderStyle`。

修法：

1. 新增 `style-surface.ts`，统一 5 类内层卡面清单与额外样式键，避免脚本和渲染端各写一份。
2. 5 个组件新增 `surfaceStyle` prop，卡面根样式合并这些键。
3. `LowcodeNode` 计算 `innerSurfaceStyle`，把逐边/逐角/阴影/线型下沉；外层剥掉同一组键，避免双边框。
4. `borderStyle` 在 normalize 里被折进 `border` 简写，额外单独传 `border-style`，否则线型仍丢。

## 3. 口径边界（不能拿来冒充 10 分）

- `direct` = 组件分支显式读了该键，作用到组件本体。
- `outer` = 由 `LowcodeNode` 外层统一套用，不等于子文本/子元素一定按语义消费。
- 本次 covered 只覆盖"内层卡面把外层视觉键盖住"这一类；按钮本体背景、深层子文本颜色等语义矩阵仍是 Phase 1 任务。
- 4 个 unmapped 是布局族（stack/row/grid/card 等），由 `childrenLayout` 统一处理，不经过组件分支。

## 4. 复现

```bash
node scripts/v2/audit-lowcode-style-consumption.mjs
node scripts/v2/audit-lowcode-style-consumption.mjs --check
```

矩阵 JSON 每次运行覆盖生成；CI 只看 `--check` 退出码，不要求提交 JSON 变更。
