# V2 功能开关"缺省语义"收口方案（W2-T-P1-002）

> 状态：**方案 + 待执行脚本，未切换任何默认值**（2026-11-10 T5）
> 适用：`forum_setting`（V52，GLOBAL 单行）里的 12 个 0/1 功能总开关
> 关联：`findings.csv` 中 `W2-T-P1-002`（当前 `PARTIAL`）、`修复记录-20261110.md` §12

---

## 1. 缺陷是什么（不是"缺测试"，是语义与承诺相反）

`ForumSettingsService.current()` 在 `forum_setting` **没有行**时的解析结果是
`ForumSettingRegistry.DEFAULTS`。而 12 个功能总开关的注册表缺省值全是 `1`（开）。
V52 建表时**不插种子行**，所以：

- 新库、以及任何"从未在设置中心保存过"的既有部署 → 12 个开关全部按 `1` 生效；
- 代码注释一度写着 "fail-closed"，与实现相反（本轮已把注释改成如实描述，但语义没翻）。

后果按开关分三档，差别很大：

| 档 | 开关 | 无行时的实际后果 |
|---|---|---|
| 危险 | `money.withdrawalEnabled` | 提现默认开：没有任何人显式打开过，出款路径就通着 |
| 危险 | `identity.loginEnabled` | 语义上是"停服维护开关"，但缺省 = 允许登录；真出故障时它起不到兜底作用，反过来若翻成 0 又会把全站登录关死 |
| 普通 | 其余 10 个（注册 / 发帖 / 评论 / 匿名 / 私信 / 签到 / 二手发布 / 二手下单 / 跑腿发布 / 跑腿接单） | 缺省开是"能用"，属于产品选择而非安全问题 |

所以这条不能简单地"把 default 改成 0"：`identity.loginEnabled` 与 `money.withdrawalEnabled` 一翻，
**空库上线即登录不了 / 提现全拒**。真收口必须两步走：先固化基线，再翻缺省。

## 2. 关键事实（写脚本前已核对）

- 表结构（V52）：`forum_setting(id BIGINT PK, settings_json JSON NOT NULL, version BIGINT NOT NULL,`
  `reason VARCHAR(200), updated_by VARCHAR(64), updated_at DATETIME(6))` —— **GLOBAL 单行**，无 `tenant_id`。
- 解析链：`store.load()` → `ForumSettingRegistry.validated(stored.values())`（以 `DEFAULTS` 起底合并）
  → 60s 缓存。**无行**走 `Map.copyOf(DEFAULTS)`。
- 存库路径：`applyChange` 先 `current()` 取当前生效值作底，再合并 overrides 落库（P1-10 补丁），
  所以"显式写一行"不会把其它键重置。
- 12 个键的键名与值域全部来自 `ForumSettingRegistry.ENTRIES`（`min=0, max=1`），本方案的键表可直接对账。

## 3. 两步收口（S1 固化 → S2 翻缺省）

### S1（行为零变化）：迁移固化"当前生效值"为显式行

思路：把"今天因为没行而生效的那一份值"写成一行显式配置。写完以后，**线上看到的每个开关值都不变**，
变的是"值现在有出处了"。脚本只在**没有行**时插入（有行的部署一个字节都不动）。

> **迁移号说明（2026-11-12 晚复核真实工作树，两次撞号已记档）**：本文档最初起草时拟用 `V175/U175`，
> 并行线同一天用掉 `V175__errand_rider_invite.sql`（骑手定向邀约）；随即改号到 `V181/U181`，
> 并行线又用掉 `V181__drop_secondhand_risk_reserve.sql`（拆 V177 的风险准备金表）。
> 工作树当前最大号是 **V181**（`V180__publish_secondhand_rules.sql` 之后就是它），
> 本文档两支脚本因此定为 **`V182/U182`**。
> **落地前必须再核一次真实最大号**（并行线仍在写迁移，跑 `node scripts/v2/check-v2-migrations.mjs`
> 会打印工作树当前连续到的最大号），若 `V182` 也已被占则继续顺延——号被占只是编号冲突，
> 方案本身（S1 固化 / S2 翻缺省分两批）不变。

```sql
-- V182__forum_setting_baseline.sql  （草案，未落盘执行）
INSERT INTO forum_setting (id, settings_json, version, reason, updated_by, updated_at)
SELECT 1,
       JSON_OBJECT(
         'identity.registrationEnabled', 1,
         'identity.loginEnabled', 1,
         'content.postingEnabled', 1,
         'social.commentingEnabled', 1,
         'content.anonymousPostingEnabled', 1,
         'social.dmEnabled', 1,
         'reward.checkinEnabled', 1,
         'commerce.secondhandPublishEnabled', 1,
         'commerce.secondhandOrderEnabled', 1,
         'errand.publishEnabled', 1,
         'errand.acceptEnabled', 1,
         'money.withdrawalEnabled', 1
       ),
       1,
       'V182 基线固化：把无行时应生效的开关值写成显式配置（行为不变）',
       'flyway',
       UTC_TIMESTAMP(6)
WHERE NOT EXISTS (SELECT 1 FROM forum_setting);
```

对应 rollback（`U182`）：只删"由本迁移写入的那一行"，不误删管理员后来改过的配置。

```sql
-- U182__forum_setting_baseline.sql （草案）
DELETE FROM forum_setting
WHERE id = 1 AND updated_by = 'flyway' AND reason LIKE 'V182 基线固化%';
```

要点：

- **只插 12 个键，不要全量**。`validated()` 以 DEFAULTS 起底合并，缺的键照旧取注册表默认，
  插全量会把 40 多个阈值键一起冻进 JSON，以后调注册表默认就不再影响存量部署——那是另一种坑。
- `version=1`：与"一次保存"后的版本号同域；若既有行已存在则完全不进入本分支。
- 迁移必须幂等：`WHERE NOT EXISTS` 保证重复执行只插一次（Flyway 本就只跑一次，双保险）。

### S2（翻缺省，需与 S1 同批上线）：把 12 个键的注册表缺省改成 0

```java
// ForumSettingRegistry.ENTRIES 中 12 条 Entry 的 defaultValue 由 1 改为 0
```

翻完之后的不变量变成：**"没有行 = 关"**。S1 已经把"今天的值"显式写进行里，所以：

- 存量部署：行在 → 值还是 1 → 行为不变；
- 新库：S1 同一次迁移写行 → 值还是 1 → 首次上线仍可登录、可提现；
- 只有在"行被误删 / 恢复演练把行丢了 / 有人手删配置"这种异常态下，开关才会 fail-closed——
  这正是想要的方向：出事时不要默默把提现和登录打开。

配套必须同时改的三处（否则是假修）：

1. `ForumSettingsService.current()` 的 storage-error 分支：**无缓存时回落 DEFAULTS** 现在是"论坛别整体停摆"的
   刻意选择。S2 之后 DEFAULTS 对这 12 个键是 0，等于 DB 抖动 + 冷启动会临时关登录/提现。
   处理：该分支改为"仅对非危险键回落默认，危险键（登录/提现）继续抛错或按 503 处理"，
   把降级方向写进注释与测试。
2. `ForumSettingsServiceTest` / `ForumSettingRegistryTest` 里断言默认值为 1 的用例逐条改，
   并**新增**一条"fake store 无行 → 12 个开关全为 0"的回归用例（这是 S2 的验收钉子）。
3. 设置中心页面（`views/settings/switches.vue`）与契约文案若写着"默认开启"，同步改；
   `PUT /admin/forum/settings` 的 overrides 语义不变（仍是"改哪些键就传哪些键"）。

## 4. 上线与灰度（按顺序，不许跳）

| 步 | 动作 | 判据 |
|---|---|---|
| 1 | 本机空库跑 174→175 迁移，`EXIT=0`；`SELECT settings_json` 确认 12 键齐全、值全 1 | 空库证据留档 `audit-evidence/` |
| 2 | 本机"有行"库再跑一次迁移：行数仍 1、`version` 仍原值、`updated_at` 未被改 | 证明不覆盖既有配置 |
| 3 | 起 staging（`docker-v2`），登录 + 提现申请 + 发帖三条冒烟 | 行为与 S1 前一致 |
| 4 | 合入 S2 代码，同批上线；再跑同一组冒烟 | 行为不变（值来自行，不来自缺省） |
| 5 | 故障演练：staging 手删 `forum_setting` 行 → 观察接口 | 登录/提现被拒且文案明确（fail-closed 生效），随后恢复行 |
| 6 | 生产窗口执行 S1+S2 | 同上；发布清单登记一条"本次翻缺省" |

失败回滚：只回滚 S2 代码（缺省改回 1）即可，S1 写的那一行留着无害——
它等于"管理员曾经显式保存过一次当前值"，本来就是合法状态。

## 5. 明确不做 / 待决

- **不做"缺省 0 但危险键特例为 1"的混合语义**：一个键两套缺省比现在更难解释，
  运维看到 `identity.loginEnabled` 缺省 0 就应当理解"没配置=关"。
- **不动 `forum_setting` 的单行模型**（租户级覆盖是二期；现在没有租户列，谈"某校默认关"无从落地）。
- **不在本方案里做定时巡检**（无调度设施；行丢失由发布/恢复清单的验收步骤兜住）。
- 待决：S2 是否对 `money.withdrawalEnabled` 单独再等一次财务确认（提现属于资金面，翻语义要打招呼）。
  本方案默认"同批翻"，因为 S1 已保证行为不变；若财务要求单独窗口，把 `money.withdrawalEnabled`
  从 S2 拆出、单独一批即可，SQL 与代码改动范围不变。

## 6. 为什么这条路不是"假修"

判据只有一条：**翻完之后，任何一个真实部署的开关值有没有变？** 没有。
变的是"无行态"的含义，而 S1 让无行态在正常部署里不再出现。反过来，如果只改 `default=0` 而不做 S1，
空库/存量库上线即停登录与提现——那不是修，是把缺陷换了个方向。
