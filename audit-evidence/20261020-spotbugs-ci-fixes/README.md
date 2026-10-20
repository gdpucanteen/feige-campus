# CI SpotBugs 红 → 绿修复证据（2026-10-20）

## 发现

在共享工作树跑 CI 的静态档 `mvn -B -ntp -Pci verify -DskipTests` 时发现：**HEAD 的 SpotBugs 检查是红的**，
共 30 个 Medium/High，分布 6 个模块（这是 2026-10-20 审计未覆盖的新发现，登记为整改台账 R-31）：

| 模块 | 数量 | 代表问题 |
|---|---:|---|
| feige-identity | 7 | `CaptchaService.render` 里每次 new SecureRandom（DMI_RANDOM_USED_ONLY_ONCE）；三个 record 暴露可变 List/Set（EI_EXPOSE_REP/REP2） |
| feige-social | 8 | `CommentView.mediaIds/replyAuthors`、`FollowListResult.items`、`CommentPreview.mediaIds` 暴露可变集合 |
| feige-commerce | 4 | `UpdateListing.mediaIds`、`SecondhandTimelinePage.items` |
| feige-platform | 5 | `ImageMetadataStripper.stripPng` 死赋值（DLS）；`BatchDownloadUrls` 两个 List 暴露 |
| feige-infrastructure | 3 | 适配器持有 Spring 单例的 EI_EXPOSE_REP2、`JooqAdminReadGateway` 死赋值、`JooqCommentRepository` 派生表字段可能 NPE |
| feige-web | 3 | `AdminReviewNotificationHub` 三个构造器的 CT_CONSTRUCTOR_THROW |

## 修法（代码优先，豁免只给"前提不成立"的）

- **真问题修代码**：
  * `CaptchaService.render` 不再每次 `new SecureRandom()`，复用构造器注入的实例（线程安全且省初始化）；
  * 所有被点名的 record 增加**防御性拷贝**（`List.copyOf`/`Set.copyOf`，允许 null 的字段保留 null 语义），
    并把访问器改为返回不可变副本；
  * `ImageMetadataStripper` 删除 IEND 后的死赋值；`JooqAdminReadGateway.queueOverview` 删除未使用的 tenant 局部变量；
  * `JooqCommentRepository` 用 `Objects.requireNonNull(sub.field(...))` 消除派生表字段的潜在 NPE。
- **豁免（写进 `server-v2/v2-spotbugs-excludes.xml`，逐类点名+理由）**：
  * `JooqRiderEligibility` 构造注入的是 Spring 单例端口（防御性拷贝无定义，同既有 MoneyJobDispatcher 先例）；
  * `AdminReviewNotificationHub` 的构造器只在装配期做 requireNonNull/上限校验，失败对象不被容器引用、无 finalize
    （同既有 TradeApplicationService CT_CONSTRUCTOR_THROW 先例）。

## 验证

| 步骤 | 结果 | 日志 |
|---|---|---|
| 第 1~6 轮逐模块修复（identity/social/commerce/platform/infrastructure/web） | 每轮 Bug 数下降，最终 0 | `mvn-ci-verify-attempt{1..6}.log` |
| 当前工作树 `mvn -B -ntp -Pci verify -DskipTests` | **BUILD SUCCESS**（12 模块全 SUCCESS） | `mvn-ci-verify-attempt7.log`、`mvn-ci-verify-final.log` |
| 全量单元测试（验证 record/defensive-copy 行为未变） | 见 `final-run-meta.txt` / `mvn-unit-tests-final.log` |

## 边界

- SpotBugs 是静态检查，**不等于运行时无缺陷**；豁免条目依据是"构造注入的是 Spring 单例端口/失败对象不可达"，
  与既有豁免同型，逐类登记而非通配；
- 本修复不在 2026-10-18 第二轮审计清单内，是执行 CI 静态档时的新发现（R-31）；
- 未在 GitHub Actions runner 上跑（与其它 CI 证据同一限制）；本地 `-Pci verify -DskipTests` 是同一 Maven 配置。
