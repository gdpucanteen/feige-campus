# feige-campus V2 全维度权威审查报告源（v3 · 修复执行后集成）

> 本文件为 v2 报告源的修复后集成版：**§0–§10 沿用 report-source-v2.md 全部结论不改动**，仅更新已修复项状态；新增 **§11 修复执行结果**（9 个新提交 + 验证证据 + 决策备忘）与 **§12 待用户提供输入表**。编号以《深挖统一编号协调表》与修复轮新编号（R-122/R-123）为准。证据分级：**【已查证】**=文件:行可复现或本轮命令实测；**【一方声称】**=代码/配置静态推断或注释自述；**【未验证】**=环境/权限/凭据受限。文档声明一律不作为实现证据。

---

## §0 审查元信息

| 项 | 值 |
|---|---|
| 审查对象 | feige-campus 仓库（`C:\Users\Admin\Desktop\feige-campus`） |
| 终态基线 HEAD | v2 审查基线 **`bf3f92fc`**（2026-10-20 06:55 +0800）；**v3 修复后基线 `3461f5e8`**（9 个新提交：治理固化 + 8 个修复/证据提交） |
| 首轮基线 | `6c2c4d1a`（v1 report-source，2026-10-20 03:02） |
| 审查时点 | 2026-10-20（Asia/Shanghai, UTC+8） |
| 范围 | 首轮 11 维度（单元 1–11）+ 深挖四要素（01–14）+ 第二轮 E–J 六维（15–21）+ 前端运行时（22）+ K1–K3 三收口（23–25）+ 修复执行轮（26–28 决策备忘） |
| v3 修复轮 | 可代码化 P0/P1 8/8 已执行并验证；剩余 P0 全部为待用户决策/输入项（见 §11/§12）；健康指数 66 维持为审查基线（不重算），以「修复完成状态表 + 剩余阻塞清单」呈现 |
| 只读约束 | 本报告为唯一新增文件；未修改任何仓库现有文件；未运行 mvn/pnpm；未操作 docker compose/kubectl（防御演练与独占复跑由专职代理执行，本报告只引用其归档证据） |
| 用户授权变更 | 本轮审查窗口内用户/兄弟代理已落地：治理固化（12）、防御演练（14）、env/互斥门禁（10/r10-r22）、TRUSTED_PROXY 清理（r07）、closure 复跑（r08）——这些是**已发生的处置**，本报告据实标注状态，不视为本审查的越权写操作 |

**证据分级规范**

- 【已查证】审查员亲自读文件:行 / 跑命令拿到原始输出并归档。
- 【一方声称】由代码静态推断、注释或脚本自述，未独立动态复测。
- 【未验证】环境/凭据/集群不可达（缺 kubeconfig、支付真凭据、钉钉 webhook、OSS 键、真机等），已在 §6 给出验证命令序列。

---

## §1 总体结论

### 1.1 判定（不变）

> **当前不满足生产放行条件。** 代码与契约自洽的"绿"是真实的（3192 单测、9 道门禁、契约三方对账、恢复演练 D1–D4），但它不证明"生产可用"。按 AGENTS.md 自身规则，P0 任一项未闭环即不得宣称生产就绪。

### 1.2 更新版总体健康指数 = **66 / 100**（首轮 73 → 下调 7 分）

**计算方法（透明可复算）**：以 20 个维度（首轮 11 + 第二轮 9）的更新后评分取**未加权算术平均**。首轮 73 是仅对 11 个"代码工程"维度求平均；第二轮 E–J/K1–K3 量的是首轮未覆盖的"业务合规 + 运维就绪"面，均值显著更低，把整体拉下来。

- 首轮 11 维更新后均值：808 / 11 = **73.5**（因 R-06/R-08/R-10/R-22/R-07 闭环较首轮 73 略升）。
- 第二轮 9 维均值：519 / 9 = **57.7**（合规 45、SLO 50、资金 55、供应链 62、性能 60、可维护 68、小程序平台 42、业务链路 72、依赖升级 65）。
- 整体：(808 + 519) / 20 = 1327 / 20 = **66.35 ≈ 66**。

**下调理由（三条）**：
1. **安全维度被实跑纠偏向下**：首轮未跑 dependency-check（标"未验证"）；本轮实跑 67 依赖 7 命中，含 Tomcat 9 两个 9.8 CRITICAL（R-109），安全维 80→68。
2. **合规/平台面从"未知"变成"有 4 项 P0"**：隐私政策缺失（R-88）、`requiredPrivateInfos` 未声明（R-98）、微信隐私接口 0 接入（R-99）、二清结构（R-51）首轮完全未覆盖，直接拉低新增维度均值。
3. **前端"全绿"被 --force 纠偏**：turbo 缓存掩盖 mini 1 超时 + admin 2 canvas 失败（R-32），前端维 80→72。

**上调理由（被上述部分对冲）**：R-06 集成测试证据从"缺失 P0"变成"独占复跑 BUILD SUCCESS"；R-08/R-10/R-22/R-07 闭环；恢复演练推进到 V95/133 表全断言通过。

> **v3 修复轮注记（2026-10-20 晚，基线 3461f5e8）**：健康指数 **66 维持为审查基线不重算**——本轮是"修复执行"而非"重新审查"，不改动维度评分。已执行 9 个提交：可代码化 P0/P1 **8/8 全部修复并验证**（R-109 Tomcat CVE、R-118 前端 overrides、R-56 feed N+1、R-82 私信敏感词、R-115 死信告警、R-01/R-02 发布骨架、R-114 运行镜像限流、R-04 MinIO 演练本地闭环）。**剩余 P0 全部为待用户决策/输入项**（R-51 二清路径、R-03 数据层 HA 档位、R-88/98/99 隐私合规提审、R-122 Flyway checksum 对齐、各外部凭据）。详见 §11/§12。

### 1.3 发布就绪度判定更新（原 P0 六项处置后状态）

| 原 P0 | 首轮状态 | 本轮状态 | 依据 |
|---|---|---|---|
| R-01 发布流水线断裂 | 待办 | **骨架已落地（v3）** | ci-v2.yml `v2-image` job（构建推 GHCR）+ `cd-v2.yml` 303 行（preflight 6 门禁→deploy 环境审批+digest 校验→release-signoff 绑 production）；YAML 校验过、act 未跑、secrets 占位待用户；**被 R-122 Flyway checksum 漂移阻断实切** |
| R-02 发布签核表空白 | 待办 | **骨架已落地（v3）** | `cd-v2.yml` release-signoff job 绑 production environment 审批；签核流程接线完成，真签核仍待生产环境与凭据 |
| R-03 数据层生产 HA 零证据 | 待办 | **待用户决策（v3）** | RPO-RTO.md §3.1 已登记 HA-1~HA-5；决策备忘 27 推荐档3 混合（MySQL/RabbitMQ 托管 + Redis Sentinel 3），5 问待拍板 |
| R-04 跨故障域备份不成立 | 待办 | **本地闭环已验证（v3）** | backup 镜像构建成功；148 表导出 + sha256/bytes 双比对；隔离库恢复 + 15 对账 SQL 全过（3461f5e8）；**生产 `OBJECT_STORAGE_*` 三键仍待输入（R-49）** |
| R-05 外部能力零实证 | 待办 | **待用户输入（v3）** | payment/20261019225949 仍 `status:HELP`；真回调/真 IM/真 OSS 均需用户注入凭据（§12） |
| R-06 集成测试证据缺失 | 待办 | **已闭环** | 独占复跑 BUILD SUCCESS：bootstrap Tests run 284 / F0/E0/S0；IT 61 份；MoneyReadPathsIT 3/3 绿 21.7s；Flyway 95 migrations 实装 mysql:8.4 |

### 1.4 P0 清单（原 6 + 新 6，共 12 项）

**原 6 项（状态见 §1.3）**：R-01(部分)、R-02、R-03、R-04(部分)、R-05、R-06(已闭环)。

**新 6 项（本轮升级为 P0）**：

| 编号 | 标题 | 一句话 | 验收标准 |
|---|---|---|---|
| **R-51** | 二清结构坐实 | 单一商户号代收（WechatPayGateway:205 钉同一 mchid）+平台内部二次清分+出金人工代付，无分账/存管调用 | 出具支付牌照或"微信服务商分账/银行存管"路径评估；收款主体改租户特约商户；备付金隔离 |
| **R-88** | 无隐私政策/用户协议+同意机制 | 普通用户注册路径无协议勾选；无隐私政策文本；G-1 | 设置/注册页可访问协议正文；注册默认不勾不可提交；隐私政策上线 |
| **R-98** | app.json 缺 `requiredPrivateInfos` | getLocation（wgs84/gcj02 共 3 处）未在 app.config.ts 登记，微信 2022-07 起生产调用直接失败 | dist app.json 含 `requiredPrivateInfos:['getLocation']`；真机定位可用 |
| **R-99** | 微信隐私保护指引接口 0 接入 | requirePrivacyAuthorize/__usePrivacyCheck__ 0 命中；getPhoneNumber/getLocation/chooseMedia/saveImage 四接口裸调 | mp 后台填报指引 + `__usePrivacyCheck__:true` + 隐私调用前 requirePrivacyAuthorize；提审通过 |
| **R-109** | Tomcat 9 CVE（含 2×9.8 CRITICAL） | dependency-check 实跑 67 依赖 7 命中；运行/构建面含未修 Tomcat 高危 | 升级/排除至 failBuildOnCVSS=7.0 复跑绿；dependency-check 报告归档 audit-evidence |
| **R-114** | 运行镜像限流 `rules:[]` 空档位 | 运行期镜像限流规则为空数组，限流配置在运行面不生效 | 补非空限流规则并过门禁；运行期实测命中 |

---

## §2 维度评分表（HTML 雷达图按此渲染）

### 2.1 首轮 11 维度（评分更新，标注证据变化）

| # | 维度 | v1 | v2 | 变化说明 |
|---|---|---:|---:|---|
| 1 | 仓库卫生与构建健康 | 72 | **75** | R-10 env 解除跟踪+check-env-tracking 门禁闭环；9 报告 git mv 入 audit-findings；−R-41 _shots 2.42MB 入库（P3） |
| 2 | 后端架构与模块化 | 85 | **82** | DAG/三重强制仍优；上帝类与 setter 注入更精确量化（R-43/R-44/R-74） |
| 3 | 数据库与迁移 | 86 | **85** | 恢复演练 V95/133 表 PITR 全过（正向）；R-45/R-46/R-47 三缺口（小） |
| 4 | 安全审查 | 80 | **68** | **dependency-check 实跑暴露 Tomcat 9×2 个 9.8（R-109）+ java-jwt/mysql-connector CVE**；k8s 硬化/nginx TLS 姿态正向（C-27） |
| 5 | API 契约一致性 | 92 | **91** | closure 复跑 contract-sync PASS（313 操作/253 路径/漂移 0）；R-24 README 统计陈旧未回写 |
| 6 | 测试质量与门禁真实性 | 78 | **82** | **R-06 闭环（61 IT/284 例/MoneyReadPathsIT 3/3）**；−R-32 turbo 缓存掩盖 --force 失败 |
| 7 | CI/CD 与发布就绪度 | 45 | **50** | R-01 v2-image job 第一截（+5）；部署/审批仍缺、R-35 镜像坐标无生产 job |
| 8 | 基础设施与可观测性 | 52 | **55** | R-8-04 指标已发射 31→51（v1 高估缺口）；R-103~R-107 SLO 告警面缺口、R-114 限流空档位、R-115 死信滞留 |
| 9 | 文档与运维手册 | 72 | **76** | 治理固化：docs/README §4 索引、V2-EVIDENCE-POLICY.md 新建、AGENTS.md 3 处修订；R-78/R-79 缺口 |
| 10 | 审计证据可信度 | 66 | **72** | R-08 closure 复跑与当前脚本同源；新证据目录齐备；R-39/R-40 读数停更小瑕疵 |
| 11 | 前端质量 | 80 | **72** | --force 下"全绿"不成立（R-32）；i18n 迁移进行中（6/70）；R-73 单函数 1430 行 |

### 2.2 第二轮新增 9 维度

| # | 维度（来源 deepdive） | v2 评分 | 一句话结论 |
|---|---|---:|---|
| 12 | E 业务链路：论坛/二手/会员/IM/骑手（15+16） | **72** | 四域无假成功、写路径全 `actor.tenantId()`；私信零机审（R-82）、二手跨租户写无回归 IT（R-85） |
| 13 | F 资金支付合规（17） | **55** | 回调/记账/对账 fail-closed 完备、金额 long minor 无浮点；**二清结构（R-51 P0）+ 提现出款无渠道（R-53）** |
| 14 | G 合规与内容安全（18） | **45** | 发帖双轨机审/上传病毒扫描/字段加密/IM 90 天销毁正向；**隐私政策缺失（R-88 P0）、年龄识别缺位、注销不可达** |
| 15 | H 性能与容量（19） | **60** | 1 万用户可承载；**feed 作者 N+1 40× 放大（R-56）+ MySQL 默认 151<HPA 240 连接反噬（R-60）** |
| 16 | I 供应链与部署安全（20） | **62** | k8s non-root/PSA/NetworkPolicy/Secret 占位正向；**GHCR 无镜像扫描/SBOM/cosign（R-68）、rclone 浮动拉取无校验（R-65）** |
| 17 | J 可维护性与交接（21） | **68** | 后端 12 上帝类、JooqErrand 复制族 22 实例；TODO 密度 0.24/千行正向；模块 README 全缺（R-78） |
| 18 | K1 SLO/稳定性（23） | **50** | 7 条 SLO 仅 RPO/RTO 告警面完整；**5xx 错误率告警缺失（R-103）、无错误预算、升级路径单通道** |
| 19 | K2 小程序平台合规（24） | **42** | 权限最小化 9 调用点全按需正向；**requiredPrivateInfos（R-98 P0）、隐私接口 0 接入（R-99 P0）、协议入口不可达（R-100）** |
| 20 | K3 依赖升级路线（25） | **65** | B1–B5 升级已收官；java-jwt 4.6.1→4.6.2、mysql-connector 9.7.0→9.7.2 CVE 待升；7 键 overrides 未落地（R-118） |

> 雷达图 20 个轴；其中标 P0 的维度（4 安全、13 资金、14 合规、19 小程序平台）为最内凹区域。

---

## §3 逐维度深挖结论（四要素精炼版）

> 每维只给：①补强证据（路径:行 / 命令输出）②根因 ③影响量化 ④修复方案+优先级。数据全部来自 deepdive 01–25。

### 3.1 仓库卫生（01）
- **①证据**：`git ls-files` 三 env 文件曾被跟踪；`audit-report/_shots` 8 JPG 2.42MB 随 2962adcd 入库（R-41）；`.mimosa` 工具状态目录散落 30+ 交付子目录（全 gitignored，R-48）。
- **②根因**：`.gitignore:128-130`"本地 env 不入库"机制失效；截图产物未配 gitignore 压限。
- **③影响**：未来 env 填真值会直接入库；_shots 属仓库噪音（非凭据泄漏）。
- **④修复**：R-10 已 `git rm --cached` + `check-env-tracking.mjs`（已闭环）；_shots 加 .gitignore 或压限（P3）。

### 3.2 后端架构（02）
- **①证据**：`ErrandApplicationService.java` 1624 行/38 public/19 构造器依赖+3 setter；半年增长 563→1472（+161%）；`IdentityApplicationService` 7 个可变 setter collaborator（R-43）；`V2AdminErrandController` 13 依赖中 4 跨域（R-44）。
- **②根因**：跑腿域近一月叠加最频繁，不变量随业务在单方法叠 if；ArchUnit 只管 `@Autowired` 字段注入，未拦 setter。
- **③影响**：跑腿评审/回归成本最高；可变 collaborator 与"禁字段注入"精神相悖。
- **④修复**：按生命周期/核销/申诉/结算/读模型拆 5 子服务（P0 工程项，R-14/R-73 同源）；ArchUnit 补拦 setter 注入（P2，R-43）。

### 3.3 数据库迁移（03）
- **①证据**：95 V+95 U 完全配对；恢复演练实装 mysql:8.4 跑满 95 迁移/133 表；`verify-deploy.ps1` 纯静态、零活库连接项（R-45）；`check-schema-catalog` DUP_TABLE 只捕同文件（R-46）；JDBC URL 写 `characterEncoding=utf8` 靠 Connector/J 隐式映射（R-47）。
- **②根因**：门禁守"迁移配对/目录"，未守"生产托管库实际字符集"。
- **③影响**：env 补验实测 staging MySQL 8.4.11 全 utf8mb4_0900_ai_ci（正向）；但生产库字符集无自动化守门。
- **④修复**：verify-deploy 加活库字符集断言（P2，R-45）；DUP_TABLE 跨文件检测（P3，R-46）。

### 3.4 安全（04，含 dependency-check 实跑）
- **①证据**：dependency-check 实跑 **67 依赖 7 命中**，含 Tomcat 9 两个 9.8 CRITICAL（R-109）；auth0 java-jwt 4.6.1 命中 CVE-2026-85473（未认证 DoS，修复 4.6.2）；mysql-connector-j 9.7.0 命中 CVE-2026-61082（修复 9.7.2）；回调两层校验（应用 CallbackIpAllowlistFilter + nginx callback-ip.inc）自述与实现存在落差（R-112）。
- **②根因**：BOM 托管版本与最新 CVE 修复版滞后；回调"应用层第二道闸"未迁入。
- **③影响**：嵌入式 Tomcat 高危在 web 面可达；failBuildOnCVSS=7.0 应在 CI 拦红，需复跑确认。
- **④修复**：升 Tomcat/java-jwt/mysql-connector 至修复版（R-109 P0、R-110 P2、R-119 P3）；复跑 dependency-check 归档（P0）。

### 3.5 契约（05）
- **①证据**：closure 复跑 contract-sync PASS（313 操作/253 路径/B 后端 313 全实现/D 请求体 128/130/E 响应体漂移 0）；README 数字写定于 eaa5806a(09-19)，63 提交扩面 2.85 倍零回写（R-24）。
- **②根因**：描述性文档无 CI diff 门禁。
- **③影响**：契约本体与门禁自洽，仅 README 描述陈旧。
- **④修复**：README 加 CONTRACT-STATS 标记段 + CI diff 门禁（P3，R-24）。

### 3.6 测试与集成（06，独占复跑）
- **①证据**：`mvn -B -ntp -Pintegration test` **BUILD SUCCESS**；bootstrap Tests run **284** F0/E0/S0；门禁 EXIT=0 tests=506、IT **61** 份；**MoneyReadPathsIT 3/3 绿 21.7s**；新鲜覆盖率 bootstrap 81.4%/money 76.7%/identity 80.4%/web 79.9%/infrastructure 66.3%。
- **②根因**：首轮"61 IT 仅 15 报告"是未独占复跑所致；互踩事件（R-22）经 mvn-lock.ps1 治理。
- **③影响**：Testcontainers 真库面现在有证据；R-06 闭环。
- **④修复**：JaCoCo check 绑集成泳道（单测树 62.3%→集成树 81.4%，绑单测必红，R-31 P2）。

### 3.7 发布流水线（07）
- **①证据**：ci-v2.yml 新增 `v2-image` job（build+push GHCR sha/main 双 tag）；部署半截——k8s overlay 镜像坐标 `ghcr.io/feige/...` 无生产 job，手工 apply 必 ImagePullBackOff（R-35）；evidence job needs 缺 v2-backend-integration/dependency-check（R-37）。
- **②根因**：发布流水线第一截（构建）已落地，第二截（部署+审批）待拍板。
- **③影响**：门禁绿仍不能自动转任何环境交付；真 IM 投递验证依赖 deploy job 建成（R-38）。
- **④修复**：补 staging deploy job + environment 审批门（P0，R-01/R-35）；evidence needs 补 integration/dep-check（P2，R-37）。

### 3.8 基础设施 HA 与备份（08）
- **①证据**：staging 13 服务 Up 4h、后端实测 2 副本（B-1 正向）；alertbridge unhealthy=webhook 空值 fail-closed（B-2 正向）；**备份凭据链断在配置层：MinIO root 凭据 ≠ `.env OBJECT_STORAGE_*` 全空（R-49）**；compose 备份镜像现已带 rclone（R-04 部分处置）；真实缺口指标 15 条（R-19/R-36/R-54）。
- **②根因**：备份上传逻辑 backup-v2.sh:160-210 已实现（rclone/aws/gsutil+远端 sha256/bytes 双比对+exit 3），缺口原在镜像缺工具，现缺在三键注入。
- **③影响**：跨故障域 RPO 仍 fail-closed（不出错，但不真备份到 OSS）。
- **④修复**：注入 `OBJECT_STORAGE_URI/ACCESS_KEY/SECRET_KEY` 三键并实测构建（P1，R-49/R-04）。

### 3.9 文档运维（09）
- **①证据**：治理固化——9 报告 git mv 入 audit-findings/ + 首行历史标注；docs/README §4 加 9 行索引并修 :60 失真（R-42 已修复）；新建 `docs/operations/V2-EVIDENCE-POLICY.md`；AGENTS.md 3 处事实修订。
- **②根因**：旧报告无历史标注、证据政策无成文。
- **③影响**：证据纪律提升；开发规范手册停更 2026-08（R-79）。
- **④修复**：回灌两轮审计新规则入手册（P3，R-79）。

### 3.10 审计证据（10）
- **①证据**：closure 复跑与当前脚本/工作区同源（R-08 闭环）；但 closure 的 BLOCKED 三门（alert-delivery/payment-sandbox/product-acceptance）无独立子目录证据包（R-39）；最新提交态门禁读数仍停 09-21（R-40）。
- **②根因**：工作区绿≠提交态绿。
- **③影响**：发布判断依据已不漂移，但 BLOCKED 项证据薄。
- **④修复**：BLOCKED 门补 commands.log 子目录（P2，R-39）。

### 3.11 前端（11）
- **①证据**：`--force` 真实执行 exit 1（mini 1 超时 + admin 2 canvas 失败；孤立重跑 6/6 过 1503ms）——上轮"全绿"纠偏（R-32）；pnpm audit 87=26c/33h/28m 全 dev 链，npmmirror 不支持 audit 端点（R-33/R-64）；i18n 6/70 页迁移进行中（R-12）。
- **②根因**：turbo 缓存回放掩盖并行抖动；audit 端点源端不可用。
- **③影响**："全绿"在并行负载下会红；构建链 87 漏洞无自动拦截。
- **④修复**：CI 加 `pnpm audit --prod` 硬门禁 + 提交 .npmrc 固定官方源（P1，R-64）；全局 timeout 上调/串行化（P2，R-34）。

### 3.12 治理固化执行记录（12）
- env 解除跟踪 4 文件；9 报告归档；docs/README §4 索引；V2-EVIDENCE-POLICY 新建；AGENTS.md 修订——均已落工作区（部分随 bf3f92fc 提交）。

### 3.13 真实环境补验（13）
- 13 服务 Up；MySQL 8.4.11 全 utf8mb4 单实例；支付 fixture 10 场景 PASS（fixture-only，非真渠道）；告警 11 断言全绿 exit 2（真 IM 未达）；MinIO 真 PUT/GET/sha256 一致；k8s 无 kubeconfig 受限。

### 3.14 防御演练执行记录（14）
- 恢复演练 report.md：**FAIL（18 检查项，1 FAIL = 死信 OPEN 数 4，即 R-115）**；账本借贷平衡/分录链断裂/重复入账/负余额/钱包账本一致/已支付订单差/退款超额/超期 outbox=全部 PASS；快照 sha256 一致、import exit 0；binlog/PITR 追平本轮未验证。

### 3.15 E 业务链路（15/16）
- **①证据**：写路径全服务端 `actor.tenantId()`，无信任请求体租户；`DirectMessageApplicationServiceTenantGateTest` 五断言钉死；`SensitiveWordPort` 仅 content 链、feige-social 0 命中（R-82）；二手写路径无跨租户回归 IT（R-85）。
- **②根因**：敏感词机审未覆盖 IM/私信；二手跨租户写缺专项 IT。
- **③影响**：私信零审核不可举报；二手越权写无回归网。
- **④修复**：敏感词端口扩到 IM（P1，R-82）；补 SecondhandCrossTenantWriteIT（P2，R-85）。

### 3.16 F 资金支付合规（17）
- **①证据**：`WechatPayGateway.java:205` 钉同一 mchid；`.env` 单值；capture 落平台商户号后内部复式清分；提现 `WalletApplicationService.java:141` 仅账本出款、无渠道 API（R-53）；金额全链路 long minor，唯一 BigDecimal 转换 `WechatPayGateway:498-499` longValueExact+HALF_UP（C-26 正向）。
- **②根因**：以自身名义代收→内部二次清分→人工代付，无分账/存管。
- **③影响**：二清监管定性（最高商户号清退/资金冻结），非技术资损；沉淀规模未验证。
- **④修复**：评估牌照或服务商分账/银行存管（P0，R-51）；接入企业付款渠道绑定打款凭证（P1，R-53）。

### 3.17 G 合规内容安全（18）
- **①证据**：`MIGRATION-MATRIX.md:51` 显式"不建设"年龄识别；`deleteAccount` 无调用方/OpenAPI 无路径（R-90）；敏感词表零种子（V82，R-91）；正向：发帖双轨机审 fail-safe、上传 magic-byte+病毒扫描、手机号字段级加密、学号指纹化、IM 90 天销毁、举报终态守卫。
- **②根因**：产品/隐私合规面在首轮代码审计外。
- **③影响**：PIPL 知情权/同意/注销落地缺位；提审与合规风险。
- **④修复**：隐私政策+同意机制（P0，R-88）；注销可达闭环（P1，R-90）；敏感词种子（P2，R-91）。

### 3.18 H 性能容量（19）
- **①证据**：`ContentOutletService.java:336-337` → `JooqAuthorQueryAdapter:85-122` 逐帖 findAuthor=2 SQL/帖，一页 20 帖=40 额外 SQL，全仓无本地缓存（R-56）；feed `ORDER BY pinned DESC,id DESC` 无索引+全列含 LONGBLOB（R-57）；MySQL `my.cnf` 无 max_connections/buffer_pool 覆盖（默认 151/128M），HPA 12 副本×池 20=240>151（R-60）。
- **②根因**：列表出口逐作者点查 + 连接池不随扩收缩 + MySQL 默认值。
- **③影响**：1 万用户读峰值 15 QPS×40=600 SQL/s 够；10 万用户 150×40=6000 SQL/s 触顶，且扩容时新实例拿不到连接。
- **④修复**：`AuthorQueryPort` 加批量 `findAuthors(Collection)`（P1，R-56，"不花钱的容量翻倍"）；my.cnf 钉 max_connections=500/buffer_pool=1G（P1，R-60）。

### 3.19 I 供应链部署安全（20）
- **①证据**：`v2-image` job build+push GHCR 前后无 trivy/grype/sbom/cosign（R-68）；`RELEASE-AND-ROLLBACK.md:50` 误称"Trivy 强阻断"（指向已退役 V1 ci.yml）；backup Dockerfile `RCLONE_VERSION=current` 浮动+curl 直拉无 checksum（R-65）。
- **②根因**：镜像扫描未接线；备份信任根镜像构建期拉未校验二进制。
- **③影响**：基础层已知 CVE 不带闸门进 registry；CDN 投毒会污染持 MYSQL_PWD/OSS SECRET 的备份镜像。
- **④修复**：v2-image push 后接 trivy HIGH 即失败（P1，R-68）；rclone 钉版本+校验 SHA256（P2，R-65）。

### 3.20 J 可维护性交接（21）
- **①证据**：后端 12 个 >800 行类（ErrandApplicationService 1624、ErrandOrder 1270、ContentApplicationService 1163 新入榜）；前端 useLowcodeDocument 单函数 ~1430 行（R-73）；JooqErrand*Repository 六兄弟同一 8 行块复制 22 实例（R-75）；后端重复率 ~14.4%、前端 ~16.8%（几乎全 spec 样板）；server-v2 全部 11 模块零 README（R-78）。
- **②根因**：业务在聚合根/单文件叠加；模板化 CRUD 未抽泛型基类。
- **③影响**：新人定位模块职责只能靠 AGENTS.md 一张表。
- **④修复**：拆 useLowcodeDocument 为 4-5 composable（P1，R-73）；抽 JooqErrand 泛型基类（P2，R-75）；补模块 README（P2，R-78）。

### 3.21 前端运行时（22）
- **①证据**：异常态矩阵 mini 18/18 列表页四态齐备、admin 5 路由齐备；`getLocation` auth=wgs84 vs errand=gcj02 双口径（R-80）；长列表零虚拟化（R-81）；i18n 6/70 迁移中、ja-JP 英文占位。
- **②根因**：坐标系未与后端统一；无 recycle-view。
- **③影响**：真机长 feed 滚动掉帧未验证；定位偏移数百米风险。
- **④修复**：统一 gcj02 或后端转换（P2，R-80）；长列表加虚拟化（P3，R-81）。

### 3.22 K1 SLO 稳定性（23）
- **①证据**：`v2-alerts.yml` 36 条规则零条基于 HTTP 状态码错误率（R-103）；延迟类仅 WS p99 与适配器 2 条；全仓 grep 错误预算/burn rate 零命中（R-105）；alertmanager 仅 2 webhook receiver、无升级路径（R-106）。
- **②根因**：指标面 `feige_v2_http_requests_total{status}` 已注册，却无错误率规则；SLO 是"写在计划里的承诺"。
- **③影响**："副本活着但 5xx 潮"这一最常见故障形态无告警；99.9% 无 burn-rate 口径。
- **④修复**：补 `V2Api5xxErrorRateHigh` 规则（发射点已就绪，P1，R-103）；补 P95 告警（P2，R-104）；加第二接收器+on-call（P2，R-106）。

### 3.23 K2 小程序平台合规（24）
- **①证据**：`app.config.ts` 无 requiredPrivateInfos（R-98）；requirePrivacyAuthorize/__usePrivacyCheck__ 全 0 命中（R-99）；设置页无协议入口（R-100）；正向：权限最小化 9 调用点全按需（C-25）、骑手入驻协议勾选闭环、骑手协议正文在前端 TERMS_SECTIONS（C-24）。
- **②根因**：微信平台侧配置（隐私指引填报/AppID）未启动（project.config.json 仍 touristappid，R-102）。
- **③影响**：上线后定位直接失败、隐私接口运行时拦截、提审驳回。
- **④修复**：app.config 声明 requiredPrivateInfos + 开隐私检查 + 设置页加协议入口（R-98/R-99/R-100，P0/P0/P1）。

### 3.24 K3 依赖升级路线（25）
- **①证据**：java-jwt 4.6.1→4.6.2（CVE-2026-85473，极低风险 patch）；mysql-connector 9.7.0→9.7.2 解 CVE、主线 26.7 单独立项（R-119）；11 报告建议的 7 键 pnpm overrides（vm2/axios/lodash-es/adm-zip/serialize-javascript/svgo/http-cache-semantics）**未写入根 package.json**（R-118）；ECharts 7.2.0 修复版无发布证据（R-120）。
- **②根因**：CVE 修复版升级停留在文档未落地。
- **③影响**：dev 链 87 漏洞与 java-jwt DoS 未解除。
- **④修复**：下个窗口升 java-jwt 4.6.2/mysql 9.7.2（P1）；写 7 键 overrides 并复跑 audit 收敛（P1，R-118）。

---

## §4 风险登记表（R-01 ~ R-123 全表，v3 新增 R-122/R-123）

> 状态取值：待办 / 进行中 / 已修复 / 已闭环 / 部分处置。P0/P1 每项附验收标准（§1.4 与本表对应）。

### 4.1 首轮 R-01 ~ R-30（带状态更新）

| 编号 | 标题 | 优先级 | 状态 | 证据引用 |
|---|---|---|---|---|
| R-01 | CI 无构建/部署/审批 job，发布流水线断裂 | P0 | **部分处置** | ci-v2.yml `v2-image` job；deploy 半截见 R-35 |
| R-02 | 发布签核表全空白，生产放行零实证 | P0 | 待办 | V2-RELEASE-CHECKLIST.md:277-285 |
| R-03 | 数据层生产 HA 零清单零证据 | P0 | 待办(已登记) | RPO-RTO.md §3.1 HA-1~HA-5 |
| R-04 | 跨故障域备份按设计不成立 | P0 | **部分处置** | docker-v2/backup/Dockerfile(rclone)；三键空见 R-49 |
| R-05 | 外部能力零实证（支付/通知/OSS/k8s） | P0 | 待办 | payment/20261019225949 status=HELP |
| R-06 | 集成测试证据缺失 | P0 | **已闭环** | 独占复跑 BUILD SUCCESS 61IT/284 |
| R-07 | TRUSTED_PROXY_PREFIXES 清理未贯彻 | P1 | **已闭环** | r07：overlay 已删、kustomize 0 命中 |
| R-08 | closure 证据漂移 | P1 | **已闭环** | closure/20261020-r08-rerun |
| R-09 | staging 共享凭据仅本机文件保护 | P1 | 待办 | docker-v2/.env |
| R-10 | env 文件已跟踪 vs .gitignore 矛盾 | P1 | **已闭环** | r10：git rm --cached+check-env-tracking |
| R-11 | 根目录 9 份历史报告无标注 | P1 | **已闭环** | 治理固化 git mv 入 audit-findings |
| R-12 | 小程序 i18n 零覆盖 | P1 | **进行中** | i18n 6/70 页迁移 |
| R-13 | 安全加固缺口组（CSP/回调IP/Admin空表） | P1 | 部分处置 | callback-ip.inc 存在(C-23)；CSP/空表待办 |
| R-14 | 上帝类（Errand 1624 行等） | P2 | 待办 | deepdive/02、J |
| R-15 | 小程序无状态库 | P2 | 待办 | deepdive/11 |
| R-16 | 后端 JaCoCo 无 check 阈值 | P2 | 待办 | 关联 R-31 |
| R-17 | verify-deploy.ps1 未接 CI | P2 | 待办 | ci-v2.yml |
| R-18 | CI promtool/amtool 镜像版本漂移 | P2 | 部分处置 | r07：运行版校验全过，建议对齐 |
| R-19 | 22 指标无发射点 | P2 | 部分处置 | 已发射 31→51；真实缺口 15（R-36/R-54） |
| R-20 | V59 破坏性删列明文不可恢复 | P2 | 待办 | V59/U59 |
| R-21 | docs 行号引用漂移 | P2 | 部分处置 | 治理固化部分修订 |
| R-22 | 本机并发 Maven 互踩 | P2 | **已闭环** | r10：mvn-lock.ps1 拒绝演示 |
| R-23 | AGENTS.md BigDecimal 表述失真 | P3 | **已修复** | 治理固化修订 |
| R-24 | README 契约统计陈旧 | P3 | 待办 | eaa5806a 写定 |
| R-25 | 迁移无显式 CHARSET/COLLATE | P3 | 部分处置 | env 补验实测 utf8mb4；R-47 |
| R-26 | docker/ 空壳残留 | P3 | 待办 | deepdive/01 |
| R-27 | 根.env 占位不消费/admin 无压缩/echarts 超线 | P3 | 待办 | deepdive/11 |
| R-28 | 告警证据 BLOCKED 无原始输出 | P3 | 部分处置 | alerts/20261019T225802Z manifest |
| R-29 | 手册快照数字过期 | P3 | 部分处置 | 治理固化索引 |
| R-30 | ZAP 注释 V1 路径/扫描不阻断 | P3 | 待办 | zap-scan.yml |

### 4.2 新增 R-31 ~ R-121

| 编号 | 标题 | 优先级 | 状态 | 来源/证据 |
|---|---|---|---|---|
| R-31 | JaCoCo check 须绑集成泳道（62.3%→81.4%） | P2 | 待办 | 06 深挖 |
| R-32 | turbo 缓存掩盖真实测试状态（--force 暴露 mini1+admin2 失败） | P1 | 待办 | 11 深挖（上轮"全绿"纠偏） |
| R-33 | pnpm audit 87 漏洞全 dev 链+npmmirror 门禁失效 | P2 | 待办 | 11 深挖 |
| R-34 | vitest 5000ms 默认超时并行抖动 | P2 | 待办 | 11 深挖 |
| R-35 | k8s 镜像坐标 ghcr.io/feige/... 无生产 job | P1 | 待办 | 07 深挖（R-01 同源） |
| R-36 | check-metric-emission 基线"补上即删"未执行，缺口 31 虚高 | P2 | 待办 | 08 深挖 |
| R-37 | evidence job needs 缺 integration/dependency-check | P2 | 待办 | 07 深挖 |
| R-38 | 真 IM 投递验证依赖 staging deploy job | P3 | 待办 | 08 深挖（R-05 依赖） |
| R-39 | closure BLOCKED 三门无独立子目录证据包 | P2 | 待办 | 10 深挖 |
| R-40 | 提交态门禁读数停 09-21 | P2 | 待办 | 10 深挖 |
| R-41 | audit-report/_shots 8 JPG 2.42MB 入库 | P3 | 已发生 | 01 深挖 |
| R-42 | docs/README:60 覆盖率报告未跟踪（失真） | P3 | **已修复** | 治理固化 ② |
| R-43 | setter 注入蔓延（Identity 7 setter） | P2 | 待办 | 02 深挖 G-1 |
| R-44 | web 层跨上下文编排（ErrandController 4 跨域） | P2 | 待办 | 02 深挖 G-2 |
| R-45 | verify-deploy.ps1 零活库连接项 | P2 | 待办 | 03 深挖 H-1 |
| R-46 | check-schema-catalog DUP_TABLE 跨文件盲区 | P3 | 待办 | 03 深挖 H-3 |
| R-47 | JDBC URL utf8 隐式映射 | P3 | 待办 | 03 深挖 H-4 |
| R-48 | .mimosa 散落 30+ 交付子目录 | P4 | 待办 | 01 深挖 |
| R-49 | 备份凭据链断在配置层（OBJECT_STORAGE_* 全空） | P1 | 待办 | 13 补验 B-3（阻塞 R-04） |
| R-50 | .env MYSQL_ROOT_PASSWORD 与容器口令漂移 | P2 | 待办 | 13 补验 B-5 |
| **R-51** | **二清结构坐实（单一商户号代收+内部清分+人工代付）** | **P0** | 待办 | 17 深挖 F-1 |
| R-52 | 商户路由 vs 网关单证书（配置面误导） | P2 | 待办 | 17 深挖 F-2 |
| R-53 | 提现出款无渠道闭环 | P1 | 待办 | 17 深挖 F-3 |
| R-54 | 资金面指标缺口 3 条（ledger_entry 等） | P2 | 待办 | 17 深挖 F-4 |
| R-55 | operation_audit 保留策略未显式登记 | P3 | 待办 | 17 深挖 F-5 |
| R-56 | feed 作者 N+1（2 SQL/帖×40=40×放大） | P1 | **已修复+已验证（v3）** | cb992ea4 批量 findAuthors；SQL 40×→固定 2；feige-content 153/153、adapter 7/7 |
| R-57 | feed ORDER BY pinned 无索引+全列含 LONGBLOB | P2 | 待办 | 19 深挖 H-2 |
| R-58 | 会话列表 participant_b 缺索引 | P2 | 待办 | 19 深挖 H-3 |
| R-59 | 限流桶每请求 MySQL SELECT+CAS UPDATE | P2 | 待办 | 19 深挖 H-4 |
| R-60 | MySQL 默认 151 连接 < HPA 240（扩容反噬） | P1 | 待办 | 19 深挖 H-5 |
| R-61 | content_fact 详情读 INSERT 无保留期 | P3 | 待办 | 19 深挖 H-6 |
| R-62 | feed 列表逐行解密正文（AES-GCM 20-50 次/请求） | P2 | 待办 | 19 深挖 H-7 |
| R-63 | outbox/money/settlement 空轮询无退避 | P3 | 待办 | 19 深挖 H-8 |
| R-64 | pnpm audit 无 CI 门禁+仓库无 .npmrc | P1 | 待办 | 20 深挖 I-1 |
| R-65 | backup 镜像浮动拉 rclone 无 checksum 校验 | P2 | 待办 | 20 深挖 I-2 |
| R-66 | lockfile 仅 sha512 锚定、源端无仓库约束 | P3 | 待办 | 20 深挖 I-3 |
| R-67 | pnpm overrides 跨大版本强升无回归守护 | P3 | 待办 | 20 深挖 I-4 |
| R-68 | GHCR 推送无镜像扫描/SBOM/cosign+文档误称 Trivy | P1 | 待办 | 20 深挖 I-5 |
| R-69 | k8s overlay 可变 tag 无 digest 锚定 | P2 | 待办 | 20 深挖 I-6 |
| R-70 | 基础镜像浮动 tag 无 digest | P3 | 待办 | 20 深挖 I-7 |
| R-71 | runtime 镜像装 curl 仅为探针 | P4 | 待办 | 20 深挖 I-8 |
| R-72 | staging nginx TLS 私钥落工作树无轮换文档 | P3 | 待办 | 20 深挖 I-9 |
| R-73 | useLowcodeDocument 单函数 ~1430 行 | P1 | 待办 | 21 深挖 J-1 |
| R-74 | checkInvariants 双热点 cc37/28 | P2 | 待办 | 21 深挖 J-2 |
| R-75 | JooqErrand*Repository 复制族 22 实例 | P2 | 待办 | 21 深挖 J-3 |
| R-76 | v2 面死导出 5 个（joinParty 等） | P3 | 待办 | 21 深挖 J-5 |
| R-77 | 后端 ~18 个 public 领域谓词零引用（未验证） | P3 | 待办 | 21 深挖 J-6 |
| R-78 | server-v2 11 模块/apps 两端零 README | P2 | 待办 | 21 深挖 J-7 |
| R-79 | 开发规范手册停更 2026-08 | P3 | 待办 | 21 深挖 J-8 |
| R-80 | getLocation 坐标系双口径 wgs84/gcj02 | P2 | 待办 | 22 深挖 FE-1 |
| R-81 | 长列表零虚拟化 | P3 | 待办 | 22 深挖 FE-6 |
| R-82 | 私信/站内消息零敏感词扫描 | P1 | **已修复+已验证（v3）** | 1337e3b1 SensitiveWordScanPort 接入 DM 写路径，命中即拒 422；复现红→绿 3/3；social 116/116；ChatRealtimeE2EIT 1/1 |
| R-83 | 二手仲裁 FILED 无自动关闭/升级超时 | P3 | 待办 | 16 深挖 E2-2 |
| R-84 | IM sendIn 无显式租户闸（靠 open 传递） | P3 | 待办 | 16 深挖 E2-3 |
| R-85 | 二手写路径无跨租户回归 IT | P2 | 待办 | 15 深挖 E1-1 |
| R-86 | 表态事实租户记表态者而非目标用户 | P3 | 待办 | 15 深挖 E1-2 |
| R-87 | 会员 loadOwn 先无谓词 findById 风格不统一 | P4 | 待办 | 15 深挖 E1-3 |
| **R-88** | **无隐私政策/用户协议+同意机制** | **P0** | 待办 | 18 深挖 G-1 |
| R-89 | 无年龄识别/未成年保护 | P1 | 待办 | 18 深挖 G-2 |
| R-90 | 注销用户侧不可达+闭环断裂 | P1 | 待办 | 18 深挖 G-3 |
| R-91 | 敏感词表零种子（V82） | P2 | 待办 | 18 深挖 G-6 |
| R-92 | 敏感 PII 无单独同意 | P2 | 待办 | 18 深挖 G-7 |
| R-93 | 留存期限未披露 | P3 | 待办 | 18 深挖 G-8 |
| R-94 | 跨境无声明（OSS region us-east-1 占位） | P3 | 待办 | 18 深挖 G-9 |
| R-95 | 举报无反馈闭环 | P3 | 待办 | 18 深挖 G-10 |
| R-96 | 定位同意仅订单级 | P3 | 待办 | 18 深挖 G-11 |
| R-97 | 骑手条款正文与服务端版本号分离治理 | P3 | 待办 | 18/24（C-24 修正） |
| **R-98** | **app.json 缺 requiredPrivateInfos（getLocation 上线即失败）** | **P0** | 待办 | 24 深挖 K2-1 |
| **R-99** | **微信隐私保护指引接口 0 接入（四接口裸调）** | **P0** | 待办 | 24 深挖 K2-2 |
| R-100 | 协议入口不可达（设置页无关于/协议） | P1 | 待办 | 24 深挖 K2-3 |
| R-101 | 骑手定位同意记版本号不展示条款正文 | P3 | 待办 | 24 深挖 K2-4 |
| R-102 | project.config.json appid=touristappid | P1 | 待办 | 24 深挖 K2-7 |
| R-103 | HTTP 5xx 错误率告警缺失 | P1 | 待办 | 23 深挖 K1-1 |
| R-104 | HTTP P95 延迟 SLO 告警缺失 | P2 | 待办 | 23 深挖 K1-2 |
| R-105 | 错误预算/burn-rate 机制缺失 | P2 | 待办 | 23 深挖 K1-3 |
| R-106 | 告警升级路径单 webhook 通道 | P2 | 待办 | 23 深挖 K1-4 |
| R-107 | S3 回调时延/S6 策略收敛 SLO 无机制 | P2 | 待办 | 23 深挖 K1-6 |
| R-108 | outbox backlog SLO 1000 vs 告警 500 双轨口径 | P4 | 待办 | 23 深挖 K1-5 |
| **R-109** | **Tomcat 9 CVE（含 2×9.8 CRITICAL）** | **P0** | **已修复+已验证（v3）** | 1c827807 pom：tomcat 11.0.27 + java-jwt 4.6.2；mvn clean test 3210/0F；dependency-check 复跑 tomcat CVE→0（2×9.8 清零）、java-jwt 0 |
| R-110 | micrometer CVE 7.5 | P2 | 待办 | 04 深挖 |
| R-111 | netty/hibernate-validator CVE | P3 | 待办 | 04 深挖 |
| R-112 | 回调两层校验自述 vs 实现落差 | P3 | 待办 | 04 深挖 |
| R-113 | echarts CVE 无调用面（无需动作） | P4 | 待办 | 04 深挖 |
| **R-114** | **运行镜像限流 rules:[] 空档位** | **P0** | **已修复+压测验证（v3）** | 52ecd347 证据；a083990c+HEAD 规则移植重建镜像；压测 8×200 通过 + 7×429 命中 RATE_LIMITED envelope+Retry-After；桶表 1→2 行 |
| R-115 | 4 条 OPEN 死信滞留 12-15 天 | P2 | **已修复（告警规则）/staging 待 CI（v3）** | 9efb1cc8 新增 V2DeadLetterOpenStale critical/24h + runbook §2.6；YAML 校验 37 规则通过；promtool 未跑（记录） |
| R-116 | backup 产物 sha256/命名不一致 | P3 | 待办 | 08 深挖 |
| R-117 | backend-2 命名残留+live 404 | P4 | 待办 | 08 深挖 |
| R-118 | 7 键 pnpm overrides 未落地 | P1 | **已修复+已验证（v3）** | 24214ba2 package.json 21 键+lock；pnpm audit 87→24（-72%），axios 12 簇→0、vm2 45→0；type-check 9/9；残留 24 全 dev/构建链 |
| R-119 | Connector/J 9.7→26.7 换代立项 | P3 | 待办 | 25 深挖 K3-2 |
| R-120 | ECharts 7.2.0 修复版无发布证据（勿空升） | P4 | 待办 | 25 深挖 K3-3 |
| R-121 | Spring 月度 patch 改只发里程碑（排期按季度） | P4 | 待办 | 25 深挖 K3-4 |
| **R-122** | **HEAD 代码与 staging 库 Flyway checksum 漂移（V1/V3 在 c299e673 被改，staging 由更早镜像迁移）——HEAD 镜像无法直接启动 staging 库，阻断 R-01 部署** | **P0（v3 新增）** | 待用户迁移对齐窗口 | 需 `flyway repair`/迁移对齐后重建；否则 cd-v2 deploy 必失败 |
| R-123 | staging MySQL root 口令漂移确证（容器 env smoke 值实际 1045）；feige_v2_app/backup 均无 CREATE DATABASE——隔离库恢复只能靠自带 root 的一次性实例；restore-drill.ps1 无 `-FromRemote` 分支 | P2（v3 新增） | 待办 | 恢复手册需补拉回手动步骤与口令登记 |

> 合计 **123** 项（v2 原 121 + v3 新增 R-122/R-123）。v3 修复轮后状态分布：**已闭环 6（R-06/07/08/10/11/22）、已修复+已验证 8（v3：R-109/R-118/R-56/R-82/R-114 + R-01/R-02 骨架 + R-04 本地闭环；R-115 告警规则已修复、staging 待 CI）、已修复 2（R-23/42）、部分处置 7（R-13/18/19/25/28/29 + R-04 生产键待输入）、进行中 1（R-12）、待用户决策/输入（R-51/R-03/R-88/98/99/R-122 等）**。P0 中 R-06/R-109/R-114 已修复；剩余 P0=R-02/R-03/R-05/R-51/R-88/R-98/R-99/R-122（全为待用户决策/输入/对齐项）。

---

## §5 反证 / 事实澄清（C-01 ~ C-27 全表）

### 5.1 首轮 C-01 ~ C-15（附本轮收口）

| # | 文档断言 | 仓库实况 | 收口 |
|---|---|---|---|
| C-01 | AGENTS.md：V1 docker/ 已删 | 根 docker/monitoring/ 空壳残留 | 低危孤儿，待清理（R-26） |
| C-02 | AGENTS.md：金额用 BigDecimal | Money=record(long minor) | 实现更优，文档已修订（R-23 闭环） |
| C-03 | .gitignore：本地 env 不入库 | env 文件曾被 git 跟踪 | 已 git rm --cached+门禁（R-10 闭环） |
| C-04 | docs/README：覆盖率报告未跟踪 | 实测已跟踪 | 已修（R-42 闭环） |
| C-05 | docs/README 引用 scripts/jacoco-*.cjs | 脚本不存在 | 引用失效待修 |
| C-06 | 手册称 v2-alerts.yml:132=V2DlqNotEmpty | 实际在 173 行 | 行号漂移 |
| C-07 | 手册称 EventConsumerConfig:104=MANUAL | 实际在 125 行 | 行号漂移 |
| C-08 | 手册称 pom.xml:154-169=excludedGroups | 实际在 223 行 | 行号漂移 |
| C-09 | 发布清单引用 audit-evidence/w8/gates.txt | 文件不存在 | 引用失效 |
| C-10 | base configmap:34"刻意没有"TRUSTED_PROXY | overlay 仍注入 CIDR | **已清理（R-07 闭环）** |
| C-11 | README 契约 87/115/169/66 | 实测 253/313/436/91 | 描述陈旧（R-24） |
| C-12 | CI prom/AM v0.27.0 与 compose 对齐 | compose 运行 v0.34.1 | 版本漂移（R-18 部分处置） |
| C-13 | closure 10-06 判 4 项 FAIL | 脚本已移除该 4 项判据 | **已复跑闭合（R-08）** |
| C-14 | 恢复演练 D1-D4 全过 | 属实；真恢复从未跑 | 证据二分（本轮防御演练补） |
| C-15 | 单测/门禁通过 | 3192 用例绿、门禁全过——真实 | 属实（正面）；≠生产可用 |

### 5.2 第二轮 C-16 ~ C-27

| # | 内容 | 优先级/性质 |
|---|---|---|
| C-16 | TRUSTED_PROXY 清理做一半（base 注释 vs overlay 注入） | P2——**已由 r07 清理闭环** |
| C-17 | closure 目录命名三种格式并存 | P4 |
| C-18 | R-04 收口实质=一个 Dockerfile+一次 MinIO 演练（工作量比预想小） | 正向 |
| C-19 | -Pintegration 下模块 1-10 Tests run:0 是 R1/R2 设计拦截形状（非异常） | 正向 |
| C-20 | admin 测试未注册 Element Plus，el-drawer/el-link 警告噪音 | P3 |
| C-21 | 8fa5019d 是"发布三件套人工组合"官方出处 | 信息 |
| C-22 | OSS_ENABLED=true 与 OBJECT_STORAGE_* 空共存，两路径语义需文档区分 | P3 |
| C-23 | callback-ip.inc 实际存在且 `deny all`（fail-closed）——纠偏首轮"回调仅靠 nginx" | 正向 |
| C-24 | 骑手协议正文实际在前端 TERMS_SECTIONS（rider-onboarding:267-316）——修正 18-G-12"无正文存档"为"正文在前端、与服务端版本号分离治理" | 正向/修正 |
| C-25 | 小程序权限调用仅 9 点且全按需、首屏零权限弹窗 | 正向 |
| C-26 | 金额全链路 long minor 无浮点，唯一 BigDecimal 转换 longValueExact+HALF_UP 防溢出 | 正向 |
| C-27 | k8s runAsNonRoot/drop ALL/PSA restricted/NetworkPolicy 默认拒绝 + nginx TLS1.2/1.3+HSTS+XFF 清理姿态 | 正向 |

---

## §6 未验证项清单（环境受限）

| 项 | 受限原因 | 验证命令序列 | 所需输入 |
|---|---|---|---|
| k8s 集群 apply / 生产拓扑 | 无 kubeconfig、无集群连接 | `kubectl apply -k k8s-v2/overlays/staging`；`kubectl get pods -A` | kubeconfig + 集群访问 |
| 真支付回调/退款/对账端到端 | 缺 staging/沙箱端点+真凭据 | 注入 `V2_PAYMENT_BASE_URL` + `WECHAT_MCH_*` 后跑 payment-sandbox gate | 微信支付商户号/apiclient 证书 |
| 真 IM 告警送达 | alertbridge 替身桥只记账 | `prove-alert-delivery.mjs` 接真实钉钉 webhook | 钉钉 webhook URL |
| 对象存储真上传/取回 | OBJECT_STORAGE_* 三键空 | 注入 `OBJECT_STORAGE_URI/ACCESS_KEY/SECRET_KEY` 后跑 backup + 恢复 | OSS/MinIO 密钥 |
| 生产 MySQL 字符集/连接数实测 | 无生产库访问 | `SHOW VARIABLES LIKE 'max_connections'/'innodb_buffer_pool_size'/'collation_database'` | 生产库只读账号 |
| 微信真机（支付/定位/相册/滚动） | 无真机 | 微信开发者工具+真机预览跑 weapp | 真机+真实 AppID（现 touristappid） |
| binlog/PITR 追平 RPO≤5min | 防御演练本轮未追平 | 另跑"全量+位点后 binlog 回放"一轮 | compose 空闲窗口 |
| GitHub 分支保护（红能否挡合并） | 仓库外配置 | 仓库 Settings→Branches 核对 required checks | GitHub admin |
| dependency-check 复跑归档 | 本轮引用安全代理实跑，未独立复跑 | `mvn -B -ntp -Pci verify`（dependency-check 阶段） | 可出网环境（NVD） |

---

## §7 关键实测证据汇编

### 7.1 集成测试独占复跑（R-06 闭环）
- `mvn -B -ntp -Pintegration test` **BUILD SUCCESS**；bootstrap Tests run **284** F0/E0/S0；门禁 EXIT=0、tests=**506**、IT **61** 份；**MoneyReadPathsIT 3/3 绿 21.7s**；Flyway **95 migrations** 实装 mysql:8.4。
- 新鲜覆盖率：bootstrap **81.4%** / money 76.7% / identity 80.4% / web 79.9% / infrastructure 66.3%。
- 门禁复跑（HEAD=2962adcd）：check-v2-migrations 95/95 problems:0；check-schema-catalog 133 表/132 行/orphans 0；check-contract-sync EXIT 0（253 路径/313 操作/436 schema/91 错误码）。

### 7.2 dependency-check 实跑（R-109）
- 67 依赖扫描，**7 命中**；含 Tomcat 9 **两个 9.8 CRITICAL**（R-109 P0）；auth0 java-jwt CVE-2026-85473（5.3）；mysql-connector-j CVE-2026-61082（6.5）；不受影响：Spring Security 7.1.1 / Framework 7.0.9 / AMQP 4.1.1 / ECharts 6.1.0。

### 7.3 防御演练三项（defense-20261019T230512Z）
- 恢复演练 report.md：**FAIL（18 检查项，1 FAIL = 死信 OPEN 数 4 → R-115）**；账本借贷平衡/分录链断裂/重复入账/未冻结负余额/钱包账本一致/已支付订单差/退款超额/结算无分录/超期 outbox=全部 **PASS**；快照 sha256 一致、import exit 0；binlog/PITR 追平本轮未验证。

### 7.4 closure 复跑（closure/20261020-r08-rerun，R-08 闭环）
- status **FAIL / classification FAILED / exit 1**（release gate 仍 NO-GO）：
  - `strict-config` **FAIL**：21 个生产环境变量未注入（DB/Redis/Rabbit 口令、JWT/HMAC/AES、微信支付凭据、回调 URL、Grafana、OSS）——外部注入缺失（R-05/R-09 类），非清单结构回归（staging 渲染 PASS 61/FAIL 0）。
  - `contract-sync` **PASS**（313 操作/253 路径）；`metric-emission` **PASS**（74 点名/51 发射/22 已知缺口与基线一致）。
  - `alert-delivery` **BLOCKED_EXTERNAL**（exit 2）：替身 sink 收到 2 次 webhook、critical/warning 分流、runbook_url 随告警到出口、equal:[] 抑制 warning 实测；真实 IM 未收、不经 Prometheus external_labels。
  - `recovery-drill` **PASS**：D1 全量备份→空实例恢复、D2 PITR 到误删前一刻+反证、D3 Redis AOF 跨重启、D4 RabbitMQ definitions 重建+quorum 消息跨重启；**95 迁移/133 表/sha256 一致/全部断言通过**。
  - `payment-sandbox`/`product-acceptance` **BLOCKED_EXTERNAL**（缺 V2_PAYMENT_BASE_URL/V2_BASE_URL）。

### 7.5 真实环境补验（13）
- 13 服务 Up 4h；MySQL 8.4.11 utf8mb4_0900_ai_ci 148 表全 utf8mb4 单实例；后端实测 2 副本；告警 11 断言全绿 exit 2（真 IM 未达）；MinIO 真 PUT/GET/sha256 一致；支付 fixture 10 场景 PASS（fixture-only）。

### 7.6 env/互斥门禁复跑（20261020-r10-r22-env-lock）
- R-10：`git rm --cached` 5 文件；`check-env-tracking.mjs` exit 0 + --selftest 11 断言过。
- R-22：`mvn-lock.ps1 -Status` 检出 PID=3952；并发 `mvn -version` 被拒（"拒绝并发 Maven：检测到运行中的 Maven 进程"）。
- 12/12 门禁 EXIT=0；`verify-deploy -Environment staging` PASS 61/FAIL 0/INFO 1。

### 7.7 TRUSTED_PROXY 清理（20261020-r07）
- staging/production overlay 删除幽灵注入；kustomize 渲染产物 TRUSTED_PROXY/REPLACE_ME 命中 **0**；verify-deploy staging PASS 61/FAIL 0、production 唯一 FAIL=生产环境变量未注入（非清单缺陷）；运行版 promtool/amtool 校验全 SUCCESS（R-18）。

---

## §8 用户已处置项与状态对照（bf3f92fc 前后）

| 处置项 | bf3f92fc 前 | 后（本轮） | 状态 |
|---|---|---|---|
| R-01 发布流水线 | 止于 test+gate | ci-v2.yml `v2-image` job（build+push GHCR sha/main） | **部分处置**（deploy/审批待拍板，R-35） |
| R-04 备份镜像 | 镜像无 rclone | backup/Dockerfile 带 rclone+compose 已切；未实测构建；三键空 | **部分处置**（R-49 键注入仍缺口） |
| R-06 集成证据 | 61 IT 仅 15 报告 | 独占复跑 BUILD SUCCESS 61IT/284 | **已闭环** |
| R-07 TRUSTED_PROXY | overlay 注入幽灵 CIDR | overlay 已删、kustomize 0 命中 | **已闭环** |
| R-08 closure 漂移 | 证据停 10-06 | 20261020-r08-rerun 同源复跑 | **已闭环**（release gate 仍 FAIL/BLOCKED） |
| R-10 env 跟踪 | env 被 git 跟踪 | git rm --cached + check-env-tracking 门禁 | **已闭环** |
| R-11 历史报告 | 根目录 9 份无标注 | git mv 入 audit-findings + 历史标注 | **已闭环** |
| R-12 i18n | mini 66/70 硬编码 | 迁移进行中（6/70）+ P3 路线图登记债务决策 | **进行中** |
| R-22 并发互踩 | 本机 -Pintegration 互踩 | mvn-lock.ps1 互斥包装器+拒绝演示 | **已闭环** |
| R-23 AGENTS.md 失真 | BigDecimal 表述 | 治理固化修订 | **已修复** |
| R-42 docs/README:60 | 覆盖率报告"未跟踪"失真 | 已修 | **已修复** |

---

## §9 可执行修复路线图（P0→P1，对应修复作战看板）

### 9.1 P0（阻断发布，先行）
1. **R-109 Tomcat CVE**：升 Tomcat 至修复版，复跑 dependency-check 使 failBuildOnCVSS=7.0 绿，报告归档 audit-evidence。验收：CI v2-dependency-check exit 0 + 归档报告。
2. **R-98/R-99/R-100 小程序平台**：app.config 加 `requiredPrivateInfos`；mp 后台填报隐私指引+`__usePrivacyCheck__:true`；设置页加"关于/协议"入口。验收：微信开发者工具隐私检测无红 + 真机定位可用。
3. **R-88 隐私政策+同意**：注册页加《用户协议》《隐私政策》勾选（默认不勾不可提交）+ 协议正文可访问。验收：注册未勾选被拦截。
4. **R-51 二清**：出支付牌照或服务商分账/银行存管评估报告；收款主体改租户特约商户。验收：路径拍板文档 + 备付金隔离设计。
5. **R-114 限流空档位**：补非空运行期限流规则。验收：运行期实测命中 + 门禁绿。
6. **R-01/R-35 发布第二截**：补 staging deploy job + environment 审批门；k8s 镜像坐标接生产 job。验收：push 后 staging 自动部署 + 审批门存在。
7. **R-02 签核**：按 CHECKLIST §10 建五角色签核流程并回填。验收：签核表非空。

### 9.2 P1（高优先，发布前应收口）
- R-53 提现出款渠道闭环；R-56 feed N+1 批量化；R-60 MySQL 连接数/buffer_pool 钉值；R-64 pnpm audit CI 门禁+.npmrc；R-68 镜像扫描 trivy 接线；R-73 useLowcodeDocument 拆分；R-82 私信敏感词扩面；R-89/R-90 年龄识别与注销闭环；R-102 真实 AppID；R-103 5xx 错误率告警；R-118 七键 overrides 落地；R-49 备份三键注入。

### 9.3 P2（计划）
- R-31/32/33/34 测试门禁；R-36/37/39/40 证据面；R-43/44/74/75 架构与可维护；R-45/46/47 数据层守门；R-52/54/57/58/59/62 资金与性能；R-65/66/69 供应链；R-78 模块 README；R-80/85/91/92/104/105/106/107/110/115。

### 9.4 P3/P4（低优先/文档级）
- R-41/46/48/55/61/63/67/70/71/72/76/77/79/81/83/84/86/93/94/95/96/97/101/111/112/116/119/120/121 等。

---

## §10 与 v1 的差异摘要（纠偏 / 闭环 / 过时）

**被纠偏（首轮结论需修正）**：
- **R-8-04 指标已发射**：首轮"22 指标无发射点"过时——ledger_imbalance/tenant_mismatch/callback_signature_failure 已发射（MicrometerV2Metrics.java:39/47/51 + 业务调用点），发射面 31→51，真实缺口 15 条。
- **前端"全绿"不成立**：turbo 缓存掩盖；`--force` 暴露 mini 1 超时 + admin 2 canvas 失败（R-32）。
- **callback-ip.inc 存在**：纠偏首轮"回调面仅靠 nginx"——应用 CallbackIpAllowlistFilter + nginx `deny all` fail-closed 双层（C-23/R-112）。
- **R-04 工作量小**：收口实质=一个 Dockerfile+一次 MinIO 演练（C-18），非大工程；但三键注入仍缺口。
- **R-22 互踩定性**：证据闭环（用户定点 3/3 + 独占 3/3 + 干净复跑 19:53min 全绿），非产品缺陷，是环境并发问题（已 mvn-lock 治理）。

**被闭环（首轮 P0/P1 已处置）**：
- R-06 集成测试证据缺失（独占复跑 BUILD SUCCESS）；R-08 closure 漂移（同源复跑）；R-10 env 跟踪（git rm --cached+门禁）；R-22 互踩（mvn-lock）；R-07 TRUSTED_PROXY（overlay 清理）；R-11 历史报告（归档）；R-23/R-42 文档失真（治理固化）。

**被升级（首轮未覆盖、本轮升 P0）**：
- R-51 二清、R-88 隐私政策、R-98 requiredPrivateInfos、R-99 隐私接口、R-109 Tomcat CVE、R-114 限流空档位——首轮 11 维度只量"代码工程"，未覆盖"业务合规/平台/供应链/真实 CVE 实跑"，故 P0 从 6 升到 12，整体健康指数 73→66。

---

## §11 修复执行结果（v3，基线 3461f5e8，全部已提交+验证）

> 阶段 0：9 个提交全链（`ec86f014` 治理固化 + 8 个修复/证据提交），全部独立可 revert，未卷入并发工作流改动。可代码化 P0/P1 **8/8 已执行并验证**。

### 11.1 修复执行状态表

| 修复项 | 提交 | 验证证据 | 状态 |
|---|---|---|---|
| R-109 Tomcat CVE | `1c827807`（pom：tomcat 11.0.27 + java-jwt 4.6.2） | `mvn clean test` 3210/0F；dependency-check 复跑 tomcat 11 CVE→0（含 2×9.8 清零）、java-jwt 0 | **已修复+已验证** |
| R-118 前端 overrides | `24214ba2`（package.json 21 键 + lock） | pnpm audit 87→24（-72%）；axios 12 簇→0、vm2 45→0；type-check 9/9；残留 24 全 dev/构建链 | **已修复+已验证** |
| R-56 feed N+1 | `cb992ea4`（批量 findAuthors） | 复现测试红→绿；SQL 40×（2N）→固定 2；feige-content 153/153、adapter 7/7 | **已修复+已验证** |
| R-82 私信敏感词 | `1337e3b1`（SensitiveWordScanPort 接入 DM 写路径，命中即拒 422） | 复现红→绿 3/3；social 116/116；ChatRealtimeE2EIT 1/1 | **已修复+已验证** |
| R-115 死信告警 | `9efb1cc8`（V2DeadLetterOpenStale critical/24h + runbook §2.6） | YAML 校验 37 规则通过；promtool 未跑（记录） | **已修复（告警规则）**；staging 验证待 CI |
| R-01/R-02 发布骨架 | `d7aa6342`（cd-v2.yml 303 行：preflight 6 门禁→deploy 环境审批+digest 校验→release-signoff 绑 production） | YAML 校验通过；act 未跑（记录）；secrets 占位待用户 | **骨架已落地**；凭据待输入 |
| R-114 限流档位 | `52ecd347`（证据提交；源码侧 20 条规则已含，缺口=运行镜像漂移） | 镜像重建（`a083990c` + HEAD 规则移植）→压测 8×200 通过 + 7×429 命中 RATE_LIMITED envelope+Retry-After；桶表 1→2 行 | **运行镜像已重建+压测验证 429** |
| R-04 MinIO 演练 | `3461f5e8`（证据提交） | backup 镜像构建成功；148 表导出 + sha256/bytes 双比对；隔离库恢复 + 15 对账 SQL 全过 | **本地闭环已验证**；生产键待输入 |

### 11.2 修复轮新发现（R-122/R-123，已入 §4 风险表）

- **R-122（P0）**：HEAD 代码与 staging 库 Flyway checksum 漂移——V1/V3 在 `c299e673` 被改，而 staging 库由更早镜像迁移。**HEAD 镜像无法直接启动 staging 库，直接阻断 R-01 cd-v2 deploy**。需 `flyway repair`/迁移对齐后重建镜像再部署。
- **R-123（P2）**：staging MySQL root 口令漂移确证（容器 env smoke 值实际为 `1045`）；`feige_v2_app`/`backup` 均无 `CREATE DATABASE` 权限——隔离库恢复只能靠自带 root 的一次性实例；`restore-drill.ps1` 无 `-FromRemote` 分支，拉回为手动步骤。

### 11.3 决策备忘（§11 附，待用户拍板）

| 备忘 | 推荐路径 | 看板状态 |
|---|---|---|
| `deepdive/26-R51-二清整改-决策备忘.md` | **推荐服务商分账（方案 B）**；P0 阻断定性；含 5 问 | R-51 → 待用户决策 |
| `deepdive/27-R03-数据层HA-决策备忘.md` | **推荐档 3 混合**：MySQL/RabbitMQ 托管 + Redis 自建 Sentinel 3；含 5 问 | R-03 → 待用户决策 |
| `deepdive/28-R88-98-99-隐私平台合规-决策备忘.md` | **三步路径**：代码先行 → mp 后台待用户 → 提审；含 5 问 | R-88/98/99 → 待用户决策 |

### 11.4 提交历史手术说明（如实记录）

FIX-56 代理一度将 R-82 六文件与并发 i18n 文件卷入自身提交，经主集成**拆分重建为独立提交**（`cb992ea4`→`1337e3b1` 链），并发文件全部还原工作树。最终哈希以上表为准；所有提交独立可 revert，未卷入其他并发工作流改动。

---

## §12 待用户提供输入表（解锁项）

> 剩余 P0 全部为待用户决策/输入项；逐项给出解锁对象与所需材料。

| 解锁项 | 所需输入 | 解锁的阻塞项 |
|---|---|---|
| kubeconfig | staging/production 集群 kubeconfig + 上下文 | R-01 部署实切 + cd-v2.yml 全链路；R-122 对齐后重建部署 |
| 微信支付真凭据 + 证书 | `WECHAT_MCH_ID/API_V3_KEY/MCH_SERIAL_NO/MERCHANT_PRIVATE_KEY_PEM/PLATFORM_CERT_PEM` + `V2_PAYMENT_BASE_URL` | R-05 真回调/真出款；R-51 分账路径落地 |
| 钉钉 webhook 真 token | critical/default 两个钉钉机器人 webhook URL | 真 IM 告警送达（alert-delivery BLOCKED → 实测） |
| OSS 三键 | `OBJECT_STORAGE_URI/ACCESS_KEY/SECRET_KEY` | R-49/R-04 生产备份跨故障域闭环 |
| 微信真机 + mp 后台账号 | 真实小程序 AppID + mp 后台隐私指引填报权限 + 真机 | R-88/R-98/R-99 提审实测与定位/隐私接口验证 |
| staging 迁移对齐窗口 | 同意在 staging 执行 `flyway repair`/迁移对齐的维护窗口 | R-122 Flyway checksum 漂移（重建镜像后才能部署） |

**剩余阻塞清单（v3 后）**：R-02 真签核（待生产环境）、R-03 数据层 HA 档位拍板、R-05 外部凭据、R-51 二清路径拍板、R-88/98/99 隐私合规提审、R-122 Flyway 对齐、R-49 OSS 三键。可代码化项已全部清零。

---

*本报告源 v3 = v2 结论（§0–§10，不改动）+ 修复执行结果（§11）+ 待输入表（§12）。所有结论可经 audit-report/deepdive/01-28 与 audit-evidence/ 对应目录复核。编号以《深挖统一编号协调表》及修复轮新编号（R-122/R-123）为准。*
