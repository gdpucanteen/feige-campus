# V2 低代码装修「发布 → 运行时」同步验收

本文回答一个容易被口头承诺含糊掉的问题：**后台点完发布/保存，小程序到底什么时候变**。
结论按两条通道分开写，验收时必须分别取证，不能用一条通道的结果冒充另一条。

## 1. 两条通道的生效语义

| 通道 | 服务端 | 端上 | 实际生效时点 |
| --- | --- | --- | --- |
| 低代码页面 schema（整页/壳） | `GET /api/v2/lowcode/pages/{pageKey}/runtime` **直查库，无服务端缓存**；返回不可变 `releaseId` + schema | `use-lowcode-page` 在 `useDidShow` 每次页面显示时重新拉取，以 `releaseId` 为换版键 | 发布落库后的**下一次 runtime GET** 就返回新 schema；已停留页面的用户在下一次 `didShow`（切后台回来/重新进入）看到新版本。**没有推送通道**，不承诺"停留在当前页也会自动变" |
| 原生页皮肤（页面级 CSS 令牌） | `GET /api/v2/page-skins` 全量目录；服务端 10s TTL，`PUT` 成功后本实例立即失效 | 端上模块内 10s TTL；H5 写 `documentElement` CSS 变量，weapp 并入 `page-meta` 的 `page-style` | 保存成功后：服务端最多 10s 旧值；端上最多 10s 再取；页面重新进入/`didShow` 时应用。**不经过页面发布单** |
| 底栏导航配置 | 服务端 10s TTL | 页面显示时拉取 | 同皮肤：保存后最多约 10s + 下一次页面显示 |

> 一句话：**schema 是"发布即落库、下一次请求即新"；皮肤/导航是"保存即落库、10s 缓存内可能仍旧、下一次页面显示应用"。**
> 两者都不需要重启小程序，也都不是"服务端主动推送到已打开页面"。

## 2. 验收前准备

- 已登录管理后台，具备 `miniapp.editor` 权限。
- 目标环境 API 基址（示例 `https://staging.example.com`）与一个有效的 Bearer token。
- 记录本次要验证的 `pageKey`（例：`notifications-lowcode`、`settings-lowcode`）。
- 记录发布前 runtime 的 `releaseId`，作为"确实换版"的对照。

## 3. 低代码 schema 验收步骤

### 3.1 发布前取基线

```bash
curl -sS -H "Authorization: Bearer $TOKEN" \
  -H "X-Client-Version: 2.0.0" \
  "https://staging.example.com/api/v2/lowcode/pages/notifications-lowcode/runtime" \
  | tee /tmp/runtime-before.json
```

记录响应中的 `releaseId`、`schemaVersion` 和一个本次要改的节点标识（例如某个 `text.props.content`）。

### 3.2 后台改一个可见节点并发布

在 `/v2/page-release`（页面装修/发布）或 `/v2/editor-v3` 中修改目标页面，执行发布。
发布动作必须真正生成新的 `releaseId`；只保存草稿不算发布。

### 3.3 发布后立刻再取 runtime

```bash
curl -sS -H "Authorization: Bearer $TOKEN" \
  -H "X-Client-Version: 2.0.0" \
  "https://staging.example.com/api/v2/lowcode/pages/notifications-lowcode/runtime" \
  | tee /tmp/runtime-after.json
```

通过判据（三条同时满足）：

1. `releaseId` 与基线不同；
2. 改动的节点/文案出现在响应 schema 中；
3. 不需要重启后端、不需要等待超过一次请求周期。

若第 1 条不成立：发布没有落库（或被回滚），不要继续在端上找原因。

### 3.4 端上确认

1. 完全退出该页面再进入（或切后台再回前台，触发 `didShow`）；
2. 看到 3.2 修改的节点；
3. 若页面是壳（`*-shell`），确认宿主原生页仍在、壳内容已替换，未发布时原页面布局不塌。

## 4. 原生页皮肤验收步骤

### 4.1 保存一个高辨识度令牌

在 `/v2/page-skin` 选择目标 `pageKey`，改一个肉眼可辨的令牌（例：`btnDangerBg` 改为
`#2a1a1c`，或 `fieldBg` 改为明显色），填写理由后保存。

### 4.2 服务端读取

```bash
curl -sS -H "Authorization: Bearer $TOKEN" \
  -H "X-Client-Version: 2.0.0" \
  "https://staging.example.com/api/v2/page-skins"
```

保存后最多等 10s 再读；确认目标 `pageKey` 下出现该 token 与新值。
若 10s 后仍旧值：先查 `PUT` 是否成功、`version` 是否递增，再查是否读到了别的实例。

### 4.3 端上确认

1. 退出并重新进入目标页（触发页面显示/`didShow`）；
2. H5 可在开发者工具确认根元素上出现 `--feige-<token-kebab>`；
3. weapp 可确认页面根节点 `page-style` 含同一变量；
4. 目标控件外观变化，且未覆盖的令牌仍走缺省值。

## 5. 失败分诊

| 现象 | 先查 | 常见原因 |
| --- | --- | --- |
| runtime 404 | `pageKey` 是否在服务端 `PAGE_ROUTES` 登记；请求路径是否多了/少了 `-lowcode` | pageKey 与路由表不一致；壳 pageKey 未登记 |
| runtime 200 但 `releaseId` 没变 | 发布单状态是否 `PUBLISHED`；是否发布到了另一个 `pageKey` | 只存草稿；发布被回滚；多页面串键 |
| runtime 已新、端上仍旧 | 是否真正触发 `didShow`；是否命中旧编译产物 | 页面没重新进入；小程序包未更新；端上缓存 |
| 皮肤保存成功、端上不变 | 是否等过 10s；是否进入目标页；变量名是否 kebab | 10s TTL 未过；页面未重新显示；token 键拼错 |
| 壳页面整体消失/白屏 | 壳 `releaseId` 对应 schema 是否通过组件注册表与 v3 校验 | 发布了非法 schema；应回退到默认插槽而不是白屏（若白屏按缺陷处理） |

## 6. 证据与边界

- 本仓库已有本地栈证据：`audit-evidence/lowcode-effective-20261008/RESULTS.md`
  （append revision → PUBLISH → 同秒级 runtime 返回新 revision → 恢复后复原）。
- 该证据只证明"runtime 直查库 + releaseId 换版"链路，不证明本次新增的 19 套整页 / 6 套壳
  在真机上的视觉与交互；真机/H5 视觉验收仍须在 staging 另行执行并归档。
- 页面内已打开用户的"自动刷新"不在当前能力边界内；验收话术必须写成"下次进入/`didShow` 生效"，
  不得写成"所有在线用户实时刷新"。
