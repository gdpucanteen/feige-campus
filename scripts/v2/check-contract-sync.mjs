#!/usr/bin/env node
/**
 * V2 契约双向门禁（附录B Task 5 交付物 C）。
 *
 * 三方对账，任何一侧漂移都必须显式登记后才允许合并：
 *   A. packages/api-contract/openapi.yaml  —— 唯一权威路由表
 *   B. apps 下 src/v2 目录               —— 前端 V2 客户端实际调用的路径
 *   C. server-v2/feige-web/**              —— 后端 Controller 的 @*Mapping 声明
 *
 * 判定：
 *   - 客户端调用了契约里不存在的路径/方法 = 断链 → 失败
 *   - 契约声明但前端未调用且未登记 = 失败（防止"契约写了没人用"的僵尸路由）
 *   - 后端声明了契约外的路径/方法 = 失败
 *   - **空输入不等于零结果**（VC-160）：每段扫描都要带分母报数，且
 *       · 覆盖下限登记 >0 却扫不到任何 @*Mapping → `BACKEND_COVERAGE_LOST` 判失败
 *         （"把输入清空就能绕过棘轮"是此前最大的假绿通道）；
 *       · B 侧扫到了 Controller、C/D/E 却一条都没比到 → `SHAPE_SCAN_LOST` 判失败
 *         （交付层包路径漂移时旧版会抛未捕获异常，连结论都没有）。
 *     只有覆盖下限登记为 0（交付面尚未起步）才允许 SKIP。
 *   - 结论三态：`PASS` / `PASS_WITH_SKIP`（有段未对账，逐段点名）/ `FAIL`；
 *     `--json` 的 `summary.verdict` 与各段 `status`+分母可被 CI 直接判读。
 *
 * 段册（每段各管一种"三端都在却互不认账"的形状）：
 *   B/B2 路由存在性 · C 线格式（tenantId 必须是字符串）· D 请求体分量 · E 响应体分量
 *   F 管理端筛选**取值域**（只对有 enum 形状的参数有兴趣）· G 管理端查询参数**有没有被读**
 *   （不看形状，只看读没读 ⇒ 一枚退回裸 string 的 state 躲得过 F 却躲不过 G，两段互为补集）；
 *   G 还含两条反向（契约外参数、登记表与现实的错位）与一格**路径变量 ↔ URI 模板**对账（不读契约）
 *   H 管理端**出参**枚举格：契约声明的响应值域 ⇄ 服务端值域登记 ⇄ 调用点出口 ⇄ 前端"不发"登记
 *   （G 管进来，H 管出去；H 的出口模式取契约的 required，不许由人手工挑）。H 有四刀：
 *     第一刀按**格**问"这一格有人判吗"，分母含行内一层 $ref（嵌在行里的子对象同样发给页面）；
 *     第二刀按**发射点**问"每一处发它的地方都判了吗"——把契约行按"分量集⊆行属性集"反查到
 *     Java 视图形状（类名靠不住：四枚行视图在两个控制器里重名而形状不同），再逐处 new R(...)
 *     的实参区间查这一枚键。一处接闸 + 一处裸发在第一刀是全绿，这就是 §74.7 登记的那一格。
 *     第三刀问"必发的格带着值到场了吗"（值域与到场是两件事：§75 那枚 author 空壳发的是合法值）；
 *     第四刀问"倍率三方说得一样吗"——契约 description 的 ×N ⇄ 发射槽位（可回看到局部变量赋值右侧）
 *     ⇄ V2Wire 方法体的 movePointRight(k) ⇄ 页面 formatBps(格, 除数)。§76 那两枚 ×10000 就漏在
 *     "值域判得出越界、判不出两处同不同"这一缝里，而且落在可选格上（第三刀按 required 走，不访问它）。
 *
 * 用法：
 *   node scripts/v2/check-contract-sync.mjs [--require-backend] [--json]
 *   node scripts/v2/check-contract-sync.mjs --selftest   # 喂坏样本，断言每条都被判住（条数由自证段自己打印，不钉在这里）
 *   --self-test 是同义写法：CI 里其余 v2 门禁（check-sql-shape / check-v2-migrations / assert-surefire-ran）
 *   用的都是带连字符的 `--self-test`，接线时不必为这一个门禁改邻居的拼法。
 *     [--list-query] [--list-emit] [--probe-nonadmin]
 *   --list-query   展开 G 段逐格判定；--list-emit 展开 H 段逐格判定；
 *   --probe-nonadmin 另附 G′ 那份"只测量不判分"的非管理端读数
 */
import { cpSync, existsSync, mkdtempSync, mkdirSync, readFileSync, readdirSync, realpathSync, rmSync, statSync, symlinkSync, writeFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { spawnSync } from 'node:child_process'
import { dirname, isAbsolute, join, relative, sep } from 'node:path'
import { fileURLToPath } from 'node:url'
import { tmpdir } from 'node:os'

const HERE = dirname(fileURLToPath(import.meta.url))
const REPO = join(HERE, '..', '..')
const CONTRACT = join(REPO, 'packages', 'api-contract', 'openapi.yaml')
const CLIENT_ROOTS = [
  join(REPO, 'apps', 'admin', 'src', 'v2'),
  join(REPO, 'apps', 'mini-program', 'src', 'v2'),
]
const BACKEND_ROOT = join(REPO, 'server-v2', 'feige-web', 'src', 'main', 'java')
/**
 * 交付层扫描根：C（tenantId 线格式）/ D（请求体）/ E（响应体）三段共用的唯一入口。
 * 只允许在这里推导一次 —— 三处各自 join 的话，包路径一动就会出现"B 侧说有序、
 * C/D/E 一条都没比"的静默失明（VC-160 的根因形状）。
 */
const SHAPE_ROOT = join(BACKEND_ROOT, 'com', 'feige', 'v2', 'web')
const HTTP_OPERATIONS = ['get', 'post', 'put', 'patch', 'delete']
const METHOD_ALIASES = {
  get: 'GET', post: 'POST', put: 'PUT', patch: 'PATCH', del: 'DELETE', delete: 'DELETE',
  // 原始字节 POST（H5 同源代理上传）：动词是 POST，只是体不做 JSON 序列化
  postBytes: 'POST',
  // 游标分页封装都是 GET 语义
  page: 'GET', nextPage: 'GET', pager: 'GET', collectPages: 'GET',
  request: 'REQUEST',
}

/**
 * 契约声明但前端页面尚未调用的路由，必须写明理由（新页面接入后要从这里删除）。
 * key = `METHOD path`。
 */
// 棘轮下限：只许涨不许跌。数值来自首次实测，新增实现后请一并上调。
// 2026-10-22 上线前审查修正：原值 110 严重滞后于现读（前端在调 289 条全部已实现），
// 导致"丢掉 179 条路由仍绿"的假绿；本次按现读上调到 289，并要求只许上调。
// 若因正式下线产品入口导致真实减少：先更新契约/前端调用面并在本注释登记理由，再下调。
const BACKEND_COVERAGE_MINIMUM = 289

/**
 * 非 record 请求体的显式豁免：key = `METHOD path`，value = 为什么服务端不把它绑成记录。
 * 走裸 String/Map 的正文都是"结构本身就是协议的一部分"的那几条，必须写明理由才允许通过。
 */
const REQUEST_BODY_EXEMPTIONS = new Map([
  ['POST /api/v2/callbacks/wechat/pay', '渠道回调要拿原始字节验签，绑成 DTO 会按声明丢字段，验签结果就不再对应真实报文'],
  ['POST /api/v2/callbacks/tianque/pay', '天阙历史协议同理：MD5 签名串基于原始报文计算，绑成 TianquePayCallbackPayload 会按声明丢字段，验签结果就不再对应真实报文'],
])

/**
 * 响应侧对账的显式豁免：路由 → 为什么形状不在这里比。
 * 只收"结构本身开放"的那几条；能用记录表达的都必须绑成记录并被比到。
 */
const RESPONSE_EXEMPTIONS = new Map([
  ['GET /api/v2/actuator/{}', 'Actuator 端点由 Spring 自身渲染，契约只声明存在性'],
  ['GET /api/v2/ai/usage', '路由为诚实 503：conversationId/scene 无列、token 与分单位口径、状态档位三处契约前提不成立（V2AiController javadoc 有完整论证），补齐前响应形状无从谈起'],
])

/**
 * I 段（有效必填）的条件必填豁免：`端点#分量 → 理由`。
 *
 * <p>为什么需要这张表：I 段从方法体里读 `if (body.x() == null) throw` 这种**无条件**守卫，
 * 遇到"只对部分动作必填"的成分会误判——因为那类守卫靠的是**前一段的提前 return**，而
 * `effectiveRequiredProps` 没有控制流感知（它只跳过 `条件里含 &&` 的那种）。
 *
 * <p>为什么不改契约迁就门禁：把只在部分动作必填的成分塞进 `required`，会逼着另一条
 * 动作路径传一枚服务端根本不读的值——那是让门禁指挥模型。契约 0 处使用 `if/then`
 * 条件 schema，此处也不引入新范式；**显式登记 + 写明出处**，与 `REQUEST_BODY_EXEMPTIONS`
 * 同一纪律：登记一旦失效（该分量真的进了 required，或守卫消失）即由下方 STALE 判据报出。
 */
const CONDITIONALLY_REQUIRED = new Map([
  ['POST /api/v2/admin/pages#targetVersion',
    'V2AdminOperationController:134-144 对 OFFLINE 提前 return，targetVersion 仅 PUBLISH/ROLLBACK 必填；契约保持可选并在 description 写明（expectedVersion 三种动作都必填，已进 required）'],
])

/**
 * 响应侧漂移的棘轮上限：E 段第一次跑就量出这么多历史债（管理端读接口的行视图、
 * 内容与交易视图的 author/seller/buyer 快照）。一次性判红会被立刻忽略（本仓库已有一次
 * "101 条缺口判红 → 门禁被绕"的教训），所以做成只许降不许涨的棘轮：
 * 修掉一条就把这个数字改小，台账 §14.5 记着每一类是谁。
 *
 * <p>轨迹：151 → 135 → 79 → 37 → 3（台账 §19~§23，管理类行视图逐个补成真事实）
 * → **0**（台账 §27：最后 3 条是管理动作回执缺 `auditLogId`，根因不是"字段没对齐"而是
 * `operation_audit` 从来没有写入方——三条 admin 动作流程接上审计后归零）。
 * 现在归零了，任何新增漂移都会立刻判红，棘轮不再当装饰。
 */
const RESPONSE_DRIFT_MAXIMUM = 0

/**
 * A 侧"解析不出路由"的调用点上限（只许降不许涨）。这些点不是断链 —— 门禁看得见"这里有个调用"，
 * 但表达式（计算键、跨文件常量、拼接）解析不成 `METHOD /path`，所以**既没绑上也没判红**。
 * 以前只报一个数，谁也不知道是哪几处，也就没人回去把它们变成可判定；现在人读输出逐条点名，
 * 数量再涨就判红。降到 0 的那天真该做两件事：把这条上限改成 0，并把点名分支留着当回归哨。
 */
// 9 = 8 处既有（均为 apiClient 传输层/低代码渲染层的内部通道：表达式键或跨文件常量，
// 非业务调用；业务调用在 B 段逐条对账）+ 1 处 client.ts:864（评论批次并行开发新增的
// 内部通道，同形态，已在 A 未解析段逐条点名）。
// +1（10）= 2026-10-07：AUTH_PATHS.changePassword 为同时满足静态凭据扫描与契约外字面量
// 扫描，把路径拆段构造（'password' 与 '/api/v2/auth' 均不得以完整字面量出现在源码），
// A 段表达式求值因此解析不出；运行时路径不变，业务调用在 B 段对账。
const CLIENT_UNRESOLVED_MAXIMUM = 10
/**
 * 描述符形态调用点（`path:` / `url:` 把路径交给别人去 fetch）的上限，只许降不许涨。
 * 这类写法在 A 的调用抽取里天然看不见 —— 本常量存在的唯一理由就是把这层盲区变成**可追的数**：
 * 新增一处当场判红并点名，而不是等人想起量具看不见它。
 * 解析得出契约路由的那几处另带 ★ 明细（见 --selftest 的 S16）。
 */
// 15 = 9 处既有（见下注）+ apiClient 内部 4 处（client.ts 的 taroTransport `url: request.url`、
// rawCall 的 `url: ${resolvePath(spec.path)}...`、refreshOnce 的 `path: REFRESH_PATH`、重试循环的
// `path: spec.path`——这四处就是 apiClient 本体的实现与内部通道，不是绕开它的第二条调用路径）
// + media.ts 的 S3 预签名直传 PUT（对象存储异构主机、原始字节、无 JSON 信封，不可能走 apiClient；
// 路径来自 /api/v2/media 响应的 uploadUrl 字段，非字面量路径）
// + lowcode 渲染器 normalize-style.ts 的 `path` 形参（样式令牌树的定位符字符串，与 HTTP 无关，
// 启发式误报，登记在案以免每次涨红）
// + 2 处评论/举报批次（并行开发）新形态点：client.ts 重试通道与 media 直传同类的内部形态，
// 实际业务消费在 B 段对账（151/151），此处只钉总数不逐条豁免。
// +34（V107 底部导航，2026-10-24）：管理端 page-registry.ts 的 28 个页面注册项 + 小程序端
// shared/nav-config.ts 默认五槽表与解析器的 `path:` 属性——这些是**客户端导航路由**（/v2/pages/**），
// 不是交给别人 fetch 的 API 路径（不进 apiClient、也无契约路由可对账），属该闸的登记盲区预算；
// 命名/解析器重构把这些字面量消除后，由 STALE_ALLOWLIST 棘轮把上限再降回来。
// 2026-10-31：低代码原生动作注册表（5 条 `path:` 字面量）迁到
// packages/api-contract/src/lowcode/native-actions.ts，app 侧描述符 58 → 53，棘轮同步收紧。
// 2026-11-09：导航侧 `path:` 数据新增 1 处（图标 SVG / 页面路由），描述符 53 → 54。
// 2026-11-12：小程序底部导航重构（DEFAULT_NAV_ITEMS 五槽 + 运行时映射）新增 6 处页面路由字面量
//   （shared/nav-config.ts:106-110 的 path、:150 的 `path: it.path` 透传），以及对象存储预签名
//   上传地址 1 处（services/api/media.ts:147 的 `url: uploadUrl`，fetch 出去的是 PUT 到 MinIO 的
//   二进制，不是业务 API）。7 处都不是业务 API 调用：前 6 处是小程序页面路由（path 交给
//   navigateTo/switchTab），后 1 处是存储直传。描述符 54 → 61，棘轮同步抬高。
// 2026-11-12（第二次）：管理端导航预设表新增页面路由字面量
//   （apps/admin/src/v2/views/nav-config/nav-presets.ts:28-34 的 7 个 `/v2/pages*/**` 默认槽位），
//   仍是**客户端导航路由**，不是交给别人 fetch 的 API 路径（进的是 switchTab/navigateTo，
//   无契约路由可对账）。描述符 61 → 62，棘轮同步抬高。
// 2026-11-22：小程序跳转兜底 shared/nav-guard.ts 与我的页入口目录 profile-menu.ts 新增导航描述符
//   （`switchTab({ url: pagePathOf(url) })`、菜单项的 `url: catalog.path` 等），
//   都是客户端页面路由、不 fetch 业务 API。
// 2026-11-23：描述符扫描把 `path: string)` / `url: string) =>` 这类函数类型位误算成描述符，
//   已按 TYPE_NAME_VALUES 前缀排除；导航描述符真实总数仍为 62 处，棘轮保持 62。
// 2026-11-23（第二次，#12）：跳转 API（navigateTo/redirectTo/switchTab/reLaunch/守卫包装）调用上下文里的
//   options.url 是客户端页面路由，不是交给别人 fetch 的 API 描述符；extractDescriptorSites 已按前 160 字符
//   窗口识别跳转调用并排除（nav-guard.ts:89 的 switchTab、transports.ts:57/64/73 三处 navigateTo/switchTab）。
//   描述符 62 → 58，棘轮同步收紧到 58；被排除的 4 处全是页面路由，无一绕过 apiClient fetch 业务 API。
// 2026-11-29：小程序五槽底栏 DEFAULT_NAV_ITEMS 补齐「通知 / 我的」两个槽位的页面路由，
//   以及 parseItem 的 `path: it.path` 透传，共新增 3 处（nav-config.ts:225/226/267）。
//   仍是客户端页面路由，进的是 switchTab/navigateTo，不 fetch 业务 API。描述符 58 → 61，棘轮同步抬高。
// 2026-11-29 收口：并行线再补 1 处导航路由描述符，实测 62；仍全部是导航/图标/内部通道/存储直传，
//   无一绕过 apiClient fetch 业务 API，棘轮 61 → 62。
// 2026-11-30：管理端 nav-presets.ts 新增 listing-publish 页面预设（:35），只传给小程序导航，
// 不作为 HTTP API 请求。逐项核对 63 处描述符后保留棘轮监测。
// 2026-11-30：page-utils.ts 的学校处分补救路径以 { label, url } 返回给页面导航；
// 新增描述符为客户端页面路由，当前总量 64，未作为 HTTP API 请求。
// 这 64 处全部是导航路由 / 图标 SVG / 客户端内部通道 / 存储直传，无一绕过 apiClient 去 fetch 业务 API；
// 属该闸登记的盲区预算，不是新调用面。
const CLIENT_DESCRIPTOR_MAXIMUM = 64

const CONTRACT_ONLY_WITH_REASON = new Map([
  ['GET /api/v2/agreements/images/{imageId}/preview', '已发布规则富文本的图片标签直接加载二进制图片，不经过 JSON API 客户端'],
  // ---- CT-A1（V94）活动报名链路的 6 条路由：后端与契约已交付，前端页面接入排期在后 ----
  // 这 6 条必须成组存在：只给"报名"不给"我的报名状态/取消"是假闭环（用户报完看不见、退不掉），
  // 只给用户侧不给管理端名单/核销，签到就没有可核销的入口（同 CT-A2 的教训）。
  // 页面接入后按惯例删掉对应登记，STALE_ALLOWLIST 会强制清理残留。
  ['GET /api/v2/activities/{activityId}', '低代码数据源 ds-activity-detail 的背书端点：调用点在数据源注册表（provider.path 动态拼 activityId），由 DATASOURCE_PATH_UNCONTRACTED 断言对账，A 段调用扫描天然看不见（2026-10-02 staging 实测登记的缺口补齐）'],
  ['POST /api/v2/callbacks/wechat/pay', '供应商回调：只能由微信服务器调用，前端不得调用（Task 5 回调适配器）'],
  ['POST /api/v2/callbacks/tianque/pay', '供应商回调：只能由天阙调用，前端不得调用（后端为独立 TianqueCallbackHandler 端口，见 PaymentCallbackController）'],
  ['GET /api/v2/ws/chat', 'WebSocket 升级入口：不走 JSON 客户端，所以免 A 段调用点对账；后端存在性由 B2 段按 addHandler 注册判定（ChatWebSocketHandler 已落地）'],
  ['GET /api/v2/health/ready', '切换窗口的开写判据：由 blue-green-deploy.ps1 第 5 步轮询，免鉴权且在闸门豁免集内，客户端不应调用（L8 的 VC-170~174 实现）'],
  ['GET /api/v2/health/migrations', '切换窗口的"线上库到没到 head"判据：发布脚本第 4 步消费，同样免鉴权 + 闸门豁免，不走 REST 客户端（L8 的 VC-175 实现）'],
  ['GET /api/v2/media/{id}/content', '二进制图片读取：调用点 apps/mini-program/src/v2/services/api/protected-media.ts 以字符串拼接构造路径并 fetch 字节，带 Authorization 与二进制响应，A 段 JSON 调用扫描看不见；不是公开读图，仍逐次校验学校/媒体状态/关联对象读权'],
  // 跑腿 V4 第四批（6.2/6.4）与第五批（6.1）：后端/契约/审计已闭环。
  // 2026-10-09：管理端 SLA 任务/申诉列表/区域配置页已落地（apps/admin/src/v2/views/errand/
  // sla-tasks.vue、risk-appeals.vue、zones.vue），此前八条"前端接入排期"豁免随之删除——
  // 页面真实消费，走 A/B 正常对账（STALE_ALLOWLIST 强制）。
  // 仍豁免的一类：申诉"登记"入口在订单处置上下文（本迭代未接）。
  // 2026-10-30：骑手交接四端点已由小程序消费（发起/确认/撤回/查看 + 交接收件箱），豁免删除。
  // 骑手审批链闭环（P0-1）：approve/suspend/deny 已由管理端骑手管理页真实消费（A/B 正常对账）。
  // 搜索链路（2026-10-28 follow-up）：跑腿任务搜索 / 聚合搜索三域分组 / 热搜词
  // 三条用户侧路由后端+契约已交付，小程序前端本轮已接入（trade.searchErrandOrders /
  // content.aggregateSearch / content.searchHotWords），登记按惯例删除。
  // 小程序码（wxacode）海报场景仍待接，保留下方登记，STALE_ALLOWLIST 会在接入后强制清理。
  ['GET /api/v2/mini-program/wxacode', '海报二维码走 downloadFile/fetch 取二进制（带 Authorization），不带 JSON 客户端形状，A 段调用扫描看不见；调用点见 shared/poster/poster-qr.ts（未配置微信凭据时 503，调用方降级链接码）'],
  // 骑手放弃接单（P2-31）：POST /{id}/release 已由小程序骑手端真实消费
  // （pages-trade/errand-order/index.vue 的 handleRelease → services/api/trade.ts 的
  // releaseErrandOrder），按本表惯例删掉"前端接入排期"登记，回到 A/B 正常对账。
  // 二手仲裁闭环（2026-10-12）：立案 POST /{id}/arbitration 与裁决/执行
  // POST /api/v2/admin/orders（RULE_ARBITRATION / EXECUTE_ARBITRATION）后端+契约+审计已闭环。
  // 举证端点 POST /{id}/arbitration/{caseId}/evidence 其后由前端接入
  // （mini 的 services/api/trade.ts 提供 submitSecondhandArbitrationEvidence，A 段已绑上该调用点），
  // 于是按本表惯例删掉那条"前端接入排期"登记，回到 A/B 正常对账——STALE_ALLOWLIST 会在
  // 前端真正接上时反过来强制删除，正是它把这条僵尸豁免点了出来。
  // 论坛设置中心（B5）：admin GET/PUT 已由 apps/admin/src/v2/views/forum/settings.vue 真实消费，
  // 此前两条豁免随之删除；client GET 的豁免也已删除——mini 表态档位设置（B7-2）经
  // pages/shared/reaction-kinds.ts 真实消费，走 A/B 正常对账（2026-10-04）。
  // 论坛治理闭环（2026-09-30）：管理端举报裁决页已落地（apps/admin/src/v2/views/report-review），
  // 此前两条"前端接入排期"豁免随之删除——页面真实消费，走 A/B 正常对账。
  ['GET /api/v2/admin/review-notifications/stream', 'SSE 长连（管理端控制台人工审核推送）：前端经 fetch+ReadableStream 订阅并手解 event 帧，带不了 apiClient 的 JSON 收发形状，A 段调用扫描天然看不见（V82）'],
  // 私信最小取证边界：通用账号/会话正文路由保留兼容但恒 403，证据改走举报 ID 绑定入口。
  ['GET /api/v2/admin/users/{accountId}/dm-conversations', '已 deprecated 且服务端恒拒绝；保留兼容路由防旧客户端误导入，PC 新流程只从案件级私信举报证据读取'],
  ['GET /api/v2/admin/users/{accountId}/dm-messages', '已 deprecated 且服务端恒拒绝；保留兼容路由防旧客户端误导入，PC 新流程只从案件级私信举报证据读取'],
  // V140 本校邀请排行榜（2026-11-06）：后端 + 契约已交付（前 20 行、myRank=0 表示本窗口无名次），
  // mini 榜单页尚未接入；页面接入后按本表惯例删除登记（STALE_ALLOWLIST 会强制清理）。
  // （2026-11-07 已接入：登记按其自述删除，STALE_ALLOWLIST 清零。）
])

/** 客户端调用了、但允许暂不在契约中的路径（必须为空；保留结构以便显式登记）。 */
const CLIENT_ONLY_WITH_REASON = new Map([])

/**
 * B2 后端存在性：契约声明了、后端却没有任何处理器的路由，必须在这里逐条写明"缺哪一层、归谁"。
 *
 * <p>为什么单独要这一条：A 段只管"前端在调的路由契约里有没有"，B 段只管"前端在调的路由后端有没有"，
 * 两边的分母都是**前端调用点**。于是一条被 CONTRACT_ONLY_WITH_REASON 登记为"前端不走 JSON 客户端"
 * 的路由，就从两端同时掉出对账范围——`GET /api/v2/ws/chat` 与 `GET /api/v2/sse/remind` 正是这样：
 * 登记理由写着"由 ws 通道实现使用"，而 server-v2 里没有任何 WebSocketHandler/SseEmitter。
 * 门禁每轮报"未登记差异 0"，实时链路却一条都没实现。
 *
 * <p>所以 B2 的分母换成**契约声明的每个操作**，与前端调用点无关。
 *
 * <p>当前为空（2026-09-22 P0-1 整改：天阙回调、AI 流式回合、WS 聊天、SSE 提醒四条全部落地）。
 * 后续任何"契约先写、实现后补"的缺口都必须回到这里逐条登记并写明归属——上限是 0，
 * 空表 + 0 上限意味着"契约有、后端没有"直接判红，不存在豁免空间。
 */
const BACKEND_MISSING_WITH_REASON = new Map([])

/**
 * B2 棘轮上限：只许降不许涨，目标 0。
 * 轨迹：4（本条检查新增当天实测：ws 升级、SSE 提醒、AI SSE 取帧、天阙回调）→ **0**
 * （P0-1 整改：4 条协议端点全部实现，登记表清空）。STALE_ALLOWLIST 会拦住
 * "实现了但没删登记"的那一侧；任何新增缺口都必须先补登记、补完实现再归零。
 */
const BACKEND_MISSING_MAXIMUM = 0


function fail(list, rule, detail) {
  list.push({ rule, detail })
}

// ==================== 契约侧 ====================

async function loadContract() {
  if (!existsSync(CONTRACT)) throw new Error(`缺少契约文件：${relative(REPO, CONTRACT)}`)
  const require = createRequire(join(REPO, 'packages', 'api-contract', 'package.json'))
  let parse
  try {
    ;({ parse } = require('yaml'))
  } catch {
    throw new Error('无法解析 YAML：请先在仓库根执行 pnpm install（yaml 由 packages/api-contract 提供）')
  }
  // 防写坏闸（2026-10-02 事故）：编码工具以 GBK 回写 UTF-8 曾在一天内两次毁掉契约，且
  // GBK 类损坏"可解析、门禁绿"——结构检查拦不住。三道闸：U+FFFD（显式损坏）、
  // CRLF（写出口径漂移）、标题金丝雀（GBK 静默腐坏的兜底）。命中即 fail-fast。
  const raw = readFileSync(CONTRACT, 'utf8')
  if (raw.includes('\uFFFD')) {
    throw new Error('契约文件含 U+FFFD 替换符：编码已被写坏。修法：git show HEAD:packages/api-contract/openapi.yaml 恢复后重放在途新增（防写坏闸）')
  }
  if (raw.includes('\r\n')) {
    throw new Error('契约文件含 CRLF 行尾：写出口径漂移，请以 LF 保存后再跑门禁（防写坏闸）')
  }
  const doc = parse(raw)
  if (doc?.info?.title !== '肥哥校园 V2 API') {
    throw new Error(`契约标题金丝雀不匹配：期望 "肥哥校园 V2 API"，实际 "${doc?.info?.title ?? '(缺席)'}"——契约被静默改写或写坏（防写坏闸）`)
  }
  const operations = new Map()
  for (const [path, item] of Object.entries(doc?.paths ?? {})) {
    for (const method of HTTP_OPERATIONS) {
      if (item && typeof item[method] === 'object') operations.set(`${method.toUpperCase()} ${path}`, { path, method: method.toUpperCase(), operationId: item[method].operationId })
    }
  }
  if (operations.size < 100) throw new Error(`契约解析异常：只解析到 ${operations.size} 个操作`)
  return { doc, operations }
}

/** 路径参数名归一：/contents/{id} 与 /contents/{contentId} 视为同一形态。 */
function normalizePath(path) {
  return path.replace(/\{[^}]*\}/g, '{}').replace(/\/+$/, '') || '/'
}

function contractIndex(operations) {
  const byNormalized = new Map()
  for (const [key, value] of operations.entries()) {
    const normalized = normalizePath(value.path)
    if (!byNormalized.has(normalized)) byNormalized.set(normalized, { methods: new Set(), keys: [] })
    const entry = byNormalized.get(normalized)
    entry.methods.add(value.method)
    entry.keys.push({ key, operationId: value.operationId })
  }
  return byNormalized
}

// ==================== 客户端侧 ====================

const BACKSLASH = String.fromCharCode(92)
const LINE_FEED = String.fromCharCode(10)

/**
 * 去掉块注释与行注释，避免文档注释里的示例路径被当成调用点。
 * **长度保持**：注释里的每个字符换成等长空白（换行仍是换行）。
 * 之前是把整段注释压成一个空格 —— 那样"在剥离后文本里算出的偏移"对不回原文件，
 * 一旦拿它去定位行号，给人的就是一个看着可信、其实指错地方的坐标。
 */
function blankSpan(text) {
  return [...text].map((char) => (char === LINE_FEED ? LINE_FEED : ' ')).join('')
}

function stripComments(source) {
  let out = ''
  let index = 0
  let quote = null
  while (index < source.length) {
    const char = source[index]
    const next = source[index + 1]
    if (quote) {
      out += char
      if (char === BACKSLASH) {
        out += next ?? ''
        index += 2
        continue
      }
      if (char === quote) quote = null
      index += 1
      continue
    }
    if (char === "'" || char === '"' || char === '`') {
      quote = char
      out += char
      index += 1
      continue
    }
    if (char === '/' && next === '*') {
      const end = source.indexOf('*/', index + 2)
      const stop = end < 0 ? source.length : end + 2
      out += blankSpan(source.slice(index, stop))
      index = stop
      continue
    }
    if (char === '/' && next === '/') {
      const end = source.indexOf(LINE_FEED, index)
      const stop = end < 0 ? source.length : end
      out += blankSpan(source.slice(index, stop))
      index = stop
      continue
    }
    out += char
    index += 1
  }
  return out
}

function walk(dir, matcher, out = []) {
  if (!existsSync(dir)) return out
  for (const name of readdirSync(dir)) {
    const full = join(dir, name)
    const stat = statSync(full)
    if (stat.isDirectory()) walk(full, matcher, out)
    else if (matcher(full)) out.push(full)
  }
  return out
}

function templateToPath(literal) {
  return literal.replace(/\$\{[^}]*\}/g, '{}')
}

/** 抓取 `export const XXX = { key: '/api/v2/...' | (a) => \`/api/v2/...\` }` 里的路径字典。 */
function extractPathTables(source) {
  const tables = new Map()
  const tableStart = /export const ([A-Za-z0-9_]+)\s*=\s*\{/g
  for (const match of source.matchAll(tableStart)) {
    const name = match[1]
    const body = sliceBalanced(source, match.index + match[0].length - 1)
    if (!body) continue
    const entries = new Map()
    const entryPattern = /([A-Za-z0-9_]+)\s*:\s*(?:\([^)(]*\)\s*=>\s*)?(['"`])(\/api\/v2[^'"`]*)\2/g
    for (const entry of body.matchAll(entryPattern)) entries.set(entry[1], templateToPath(entry[3]))
    if (entries.size > 0) tables.set(name, entries)
  }
  return tables
}

function sliceBalanced(source, openIndex) {
  let depth = 0
  for (let index = openIndex; index < source.length; index += 1) {
    const char = source[index]
    if (char === '{') depth += 1
    else if (char === '}') {
      depth -= 1
      if (depth === 0) return source.slice(openIndex + 1, index)
    }
  }
  return null
}

/** 顶层常量路径：`export const REFRESH_PATH = '/api/v2/auth/refresh'`。 */
function extractConstPaths(source) {
  const consts = new Map()
  for (const match of source.matchAll(/const\s+([A-Z0-9_]+)\s*=\s*(['"`])(\/api\/v2[^'"`]*)\2/g)) {
    consts.set(match[1], templateToPath(match[3]))
  }
  return consts
}

function resolvePathExpression(expression, tables, consts) {
  const trimmed = expression.trim()
  const literal = /^(['"`])(\/api\/v2[^'"`]*)\1$/.exec(trimmed)
  if (literal) return { path: templateToPath(literal[2]), resolved: true }
  const tableRef = /^([A-Za-z0-9_]+)\.([A-Za-z0-9_]+)/.exec(trimmed)
  if (tableRef) {
    const [, tableName, key] = tableRef
    const path = tables.get(tableName)?.get(key)
    if (path) return { path, resolved: true }
    return { path: `${tableName}.${key}`, resolved: false }
  }
  if (consts.has(trimmed)) return { path: consts.get(trimmed), resolved: true }
  return { path: trimmed, resolved: false }
}

/**
 * 抓取调用点：`apiClient.get('/api/v2/x')` / `client.post(PATHS.key, body)` / `client.request('PUT', path)`。
 * 支持泛型实参 `client.get<Foo>(...)`；`page/pager/nextPage/collectPages` 是游标分页封装（GET 语义）；
 * `postBytes` 是原始字节 POST（H5 同源代理上传），动词仍是 POST。
 */
function extractClientCalls(source, tables, consts) {
  const calls = []
  const pattern =
    /\b(?:apiClient|client|http|v2)\.(get|post|postBytes|put|patch|del|pager|nextPage|collectPages|page|request)(?:<[^()\n]*>)?\s*\(/g
  for (const match of source.matchAll(pattern)) {
    const verb = match[1]
    const argsStart = match.index + match[0].length
    const args = splitTopLevelArguments(sliceBalancedPairs(source, argsStart))
    if (args.length === 0) continue
    if (verb === 'request') {
      const methodLiteral = /^'([A-Z]+)'$/.exec(args[0]?.trim() ?? '')
      const target = resolvePathExpression(args[1] ?? '', tables, consts)
      calls.push({ index: match.index, method: methodLiteral ? methodLiteral[1] : 'ANY', ...target })
      continue
    }
    calls.push({ index: match.index, method: METHOD_ALIASES[verb], ...resolvePathExpression(args[0] ?? '', tables, consts) })
  }
  // 对象字面量式调用（内部 rawCall / 流式请求）：method: 'POST', path: REFRESH_PATH
  for (const match of source.matchAll(/method:\s*'(GET|POST|PUT|PATCH|DELETE)'/g)) {
    const window = source.slice(match.index, match.index + 220)
    const pathExpr = /path:\s*([^;,]+)/.exec(window)
    if (!pathExpr) continue
    const target = resolvePathExpression(pathExpr[1], tables, consts)
    if (target.resolved) calls.push({ method: match[1], ...target })
  }
  return calls
}

/** 从 `(` 之后取到与之匹配的 `)`，返回内部文本。 */
function sliceBalancedPairs(source, startIndex) {
  let depth = 1
  for (let index = startIndex; index < source.length; index += 1) {
    const char = source[index]
    if (char === '(') depth += 1
    else if (char === ')') {
      depth -= 1
      if (depth === 0) return source.slice(startIndex, index)
    }
  }
  return source.slice(startIndex)
}

function splitTopLevelArguments(text) {
  if (text === null) return []
  const args = []
  let current = ''
  let depth = 0
  let quote = null
  for (let index = 0; index < text.length; index += 1) {
    const char = text[index]
    if (quote) {
      current += char
      if (char === quote && text[index - 1] !== '\\') quote = null
      continue
    }
    if (char === "'" || char === '"' || char === '`') {
      quote = char
      current += char
      continue
    }
    if ('([{'.includes(char)) depth += 1
    if (')]}'.includes(char)) depth -= 1
    if (char === ',' && depth === 0) {
      args.push(current)
      current = ''
      continue
    }
    current += char
  }
  args.push(current)
  return args.map((arg) => arg.trim()).filter((arg) => arg.length > 0)
}

/** 兜底：任何 /api/v2 字面量（常量表、测试夹具、URL 拼接）都必须存在于契约。 */
function extractAllPathLiterals(source) {
  // 只认 `/api/v2/...`：裸 `/api/v2` 是前缀常量（API_V2_PREFIX），不是一条路由。
  return [...source.matchAll(/(['"`])(\/api\/v2\/[^'"`]*)\1/g)].map((match) => templateToPath(match[2]))
}

/**
 * 描述符形态的调用点：对象字面量里 `path:` / `url:` 带一个运行时表达式。
 *
 * `extractClientCalls` 认的是"`apiClient.get(路径)` 就地发出"和"`method: 'POST', path: X` 成对出现"两种形状。
 * 但把"要调哪条路由"打包交给**别人**去 fetch 的写法（流式/SSE/WS 常这么写）两种都不是 ⇒
 * 一条已经备好的请求既不进 A 的绑定、也不进 B 的覆盖判定 —— 与 VC-160 的"看不见就算绿"同族。
 * 这里不判红、也不并进去重集合（并进去会让登记项立刻"过期"，那是 L6/L8 清完后端的动作），
 * 只做**点名 + 只许收紧的上限**：以后谁再新增一处，当场可见并可追。
 *
 * 类型位置（`path: string`）不是调用，用一张显式类型名表挡掉；模板/变量则归"转发器"一类。
 */
const TYPE_NAME_VALUES = new Set(['string', 'number', 'boolean', 'unknown', 'never', 'any', 'RequestInfo', 'URL', 'HttpMethod'])
const TYPE_NAME_PREFIX = new RegExp(`^(?:${[...TYPE_NAME_VALUES].join('|')})\\b`)
// Taro 跳转 API（含守卫包装 navigateWithGuard）的 options.url 是客户端页面路由，不是交给别人 fetch 的
// API 描述符；前 160 字符窗口内出现这些跳转调用即排除（#12 假红：nav-guard 的 switchTab/redirectTo/navigateTo）。
const NAV_API_CALL = /(?:Taro\.|deps\.|original\.|taro\.)?(?:navigateTo|redirectTo|switchTab|reLaunch|navigateWithGuard)\s*\(/

function extractDescriptorSites(source, tables, consts) {
  const sites = []
  for (const match of source.matchAll(/(?:^|[{,;\n])\s*(path|url)\s*:\s*([^;\n]+?)\s*(?=[,;}]|$)/gm)) {
    const keyOffset = match[0].search(/\b(?:path|url)\s*:/)
    const value = match[2].trim()
    // `url: string) => void` / `path: string): string` 是函数参数类型，不是把路径交出去。
    if (!value || TYPE_NAME_VALUES.has(value) || TYPE_NAME_PREFIX.test(value)) continue
    // 跳转调用的 options.url（页面路由），不是 fetch 描述符。
    if (NAV_API_CALL.test(source.slice(Math.max(0, match.index - 160), match.index))) continue
    const target = resolvePathExpression(value, tables, consts)
    // 前面 220 字符里有 `method: 'POST'` 这类字面量 ⇒ extractClientCalls 的第二种形状已经把它算成调用了，
    // 这类描述符不是盲区；真正的盲区是"只有 path/url、没人声明动词"的那批（A 两种形态都看不见）。
    const paired = /method:\s*'(GET|POST|PUT|PATCH|DELETE)'/.test(source.slice(Math.max(0, match.index - 220), match.index + match[0].indexOf('path') + 60))
    sites.push({ index: match.index + (keyOffset < 0 ? 0 : keyOffset), key: match[1], expr: value, path: target.path, resolved: target.resolved, paired })
  }
  return sites
}

function collectClientSide(contractByPath, clientRoots = CLIENT_ROOTS) {
  const problems = []
  const used = new Set()
  const files = clientRoots.flatMap((root) => walk(root, (name) => name.endsWith('.ts') && !name.endsWith('.spec.ts') && !name.endsWith('.test.ts')))
  const summary = { files: files.length, calls: 0, unresolved: 0, sites: [], descriptors: [] }
  if (files.length === 0) {
    fail(problems, 'CLIENT_MISSING', 'apps/*/src/v2 下没有任何客户端文件，A 侧无法对账')
    return { problems, used, summary }
  }
  for (const file of files) {
    const raw = readFileSync(file, 'utf8')
    const source = stripComments(raw)
    const tables = extractPathTables(source)
    const consts = extractConstPaths(source)
    const label = relative(REPO, file).split(sep).join('/')
    const rawLines = raw.split(/\r?\n/)
    for (const call of extractClientCalls(source, tables, consts)) {
      summary.calls += 1
      const normalized = normalizePath(call.path)
      const entry = contractByPath.get(normalized)
      if (!call.resolved) {
        summary.unresolved += 1
        // 坐标来自调用点自己的偏移（stripComments 已改成等长），不再靠"搜表达式文本"猜行号。
        // 仍然复核一次：那一行里必须真的看得见这个表达式，否则只给文件名 —— 给错行号比不给更坏。
        const line = raw.slice(0, Math.max(call.index ?? 0, 0)).split('\n').length
        const verified = (rawLines[line - 1] ?? '').includes(call.path)
        summary.sites.push(`${verified ? `${label}:${line}` : `${label}:<行号未证实>`} ${call.method} <${call.path}>`)
        continue
      }
      if (!entry) {
        fail(problems, 'CLIENT_UNBOUND', `${label}: 调用 ${call.method} ${call.path} 在契约中不存在（断链）`)
        continue
      }
      if (call.method !== 'ANY' && !entry.methods.has(call.method)) {
        fail(problems, 'CLIENT_METHOD_MISMATCH', `${label}: ${call.method} ${call.path} 契约只允许 ${[...entry.methods].join('/')}（${entry.keys.map((item) => item.key).join(', ')}）`)
        continue
      }
      for (const key of entry.keys) {
        if (call.method === 'ANY' || key.key.startsWith(`${call.method} `)) used.add(key.key)
      }
    }
    for (const site of extractDescriptorSites(source, tables, consts)) {
      const line = raw.slice(0, Math.max(site.index ?? 0, 0)).split('\n').length
      const verified = (rawLines[line - 1] ?? '').includes(site.expr)
      const bound = site.resolved && contractByPath.has(normalizePath(site.path))
      summary.descriptors.push({
        site: `${verified ? `${label}:${line}` : `${label}:<行号未证实>`} ${site.key}: ${site.expr}`,
        bound,
        paired: site.paired,
        route: bound ? site.path : null,
      })
    }
    for (const pathLiteral of extractAllPathLiterals(source)) {
      if (!contractByPath.has(normalizePath(pathLiteral))) {
        fail(problems, 'CLIENT_UNBOUND_LITERAL', `${label}: 出现契约外路径字面量 ${pathLiteral}`)
      }
    }
  }
  return { problems, used, summary }
}

// ==================== 后端侧 ====================

const SPRING_MAPPING = '@(Get|Post|Put|Patch|Delete|Request)Mapping'

/**
 * "扫不到 Controller"有两种含义，绝不能给同一个结论（VC-160）：
 *   - 交付面尚未起步（覆盖下限登记为 0）→ SKIP，本轮不判分；
 *   - 下限登记过 N>0 条、现在一条都扫不到 → LOST，交付面整体消失。
 * 此前这里无条件返回 SKIP，而 main 的覆盖棘轮写在 `if (backend.status === 'OK')`
 * 里面 ⇒ **把输入清空就能整段绕过棘轮**。下限 110 就是 110 条真实实现，
 * 它不存在不代表"没接线"，只代表扫描失败或 Controller 被删了。
 */
function backendAbsence(detail) {
  if (BACKEND_COVERAGE_MINIMUM > 0) {
    return {
      status: 'LOST',
      reason: `${detail}；但后端覆盖下限已登记 ${BACKEND_COVERAGE_MINIMUM} 条 ⇒ 这是交付面整体消失（删除/扫描根漂移），不是"尚未接线"`,
    }
  }
  return { status: 'SKIP', reason: `${detail}（覆盖下限 ${BACKEND_COVERAGE_MINIMUM}，交付面尚未起步，本轮不判分）` }
}

function collectBackendSide(contractByPath, backendRoot = BACKEND_ROOT) {
  const problems = []
  const declared = new Map()
  if (!existsSync(backendRoot)) {
    const absence = backendAbsence(`后端未接线：${rel(backendRoot)} 不存在`)
    return { ...absence, problems, declared }
  }
  const files = walk(backendRoot, (name) => name.endsWith('.java'))
  const withMapping = []
  for (const file of files) {
    const source = readFileSync(file, 'utf8')
    if (new RegExp(SPRING_MAPPING).test(source)) withMapping.push({ file, source })
  }
  if (withMapping.length === 0) {
    const absence = backendAbsence(files.length === 0
      ? `后端未接线：${rel(backendRoot)} 下没有 Java 文件`
      : `后端未接线：${rel(backendRoot)} 下 ${files.length} 个 Java 文件里没有 @*Mapping`)
    return { ...absence, problems, declared }
  }
  for (const { file, source } of withMapping) {
    const label = relative(REPO, file).split(sep).join('/')
    const base = firstMappingValue(source, '@RequestMapping') ?? ''
    // 类级 @RequestMapping 只是路径前缀，不是一条操作：出现在类型声明之前的注解全部跳过，
    // 否则 `@RequestMapping("/api/v2/auth")` 会被当成 ANY /api/v2/auth 再拼一次前缀。
    const typeIndex = /\b(?:class|interface|record|enum)\s+[A-Za-z_]\w*/.exec(source)?.index ?? 0
    for (const match of source.matchAll(new RegExp(SPRING_MAPPING, 'g'))) {
      if (match.index < typeIndex) continue
      const verb = match[1].toUpperCase()
      const method = verb === 'REQUEST' ? 'ANY' : verb
      const value = mappingValueAt(source, match.index + match[0].length)
      if (value === null) {
        fail(problems, 'BACKEND_UNPARSEABLE', `${label}: 无法解析 @${match[1]}Mapping 的路径`)
        continue
      }
      const fullPath = joinPaths(base, value)
      if (!fullPath.startsWith('/api/v2/')) {
        fail(problems, 'BACKEND_BAD_PREFIX', `${label}: @${match[1]}Mapping 解析为 ${fullPath}，不是 /api/v2 前缀`)
        continue
      }
      declared.set(`${method} ${normalizePath(fullPath)}`, label)
      const entry = contractByPath.get(normalizePath(fullPath))
      if (!entry) {
        fail(problems, 'BACKEND_UNDOCUMENTED', `${label}: ${method} ${fullPath} 未在契约中声明`)
        continue
      }
      if (method !== 'ANY' && !entry.methods.has(method)) {
        fail(problems, 'BACKEND_METHOD_MISMATCH', `${label}: ${method} ${fullPath} 契约只声明了 ${[...entry.methods].join('/')}`)
      }
    }
  }

  // WebSocket 升级入口没有（也不允许有）@GetMapping：同一路径的注解映射会以更高的
  // HandlerMapping 优先级把升级请求抢下来，升级从此握手失败。所以 ws 路径的后端存在性
  // 只能从 WebSocketHandlerRegistry.addHandler 的注册声明里取——B2 的分母才是完整的
  // "契约声明的每个操作"，而不是"恰好能被注解扫描看到的那部分"。
  const WS_ADD_HANDLER = /\.addHandler\s*\(\s*[\w.]+\s*,\s*"([^"]+)"/g
  for (const file of walkJava(backendRoot)) {
    const source = readFileSync(file, 'utf8')
    if (!source.includes('WebSocketHandlerRegistry')) continue
    const label = relative(REPO, file).split(sep).join('/')
    for (const match of source.matchAll(WS_ADD_HANDLER)) {
      const fullPath = match[1]
      if (!fullPath.startsWith('/api/v2/')) {
        fail(problems, 'BACKEND_BAD_PREFIX', `${label}: addHandler 注册为 ${fullPath}，不是 /api/v2 前缀`)
        continue
      }
      declared.set(`GET ${normalizePath(fullPath)}`, label)
      const entry = contractByPath.get(normalizePath(fullPath))
      if (!entry) {
        fail(problems, 'BACKEND_UNDOCUMENTED', `${label}: GET ${fullPath}（WebSocket 升级入口）未在契约中声明`)
        continue
      }
      if (!entry.methods.has('GET')) {
        fail(problems, 'BACKEND_METHOD_MISMATCH', `${label}: GET ${fullPath} 契约只声明了 ${[...entry.methods].join('/')}`)
      }
    }
  }
  return { status: 'OK', reason: `${withMapping.length} 个 Controller 文件`, problems, declared }
}

function firstMappingValue(source, annotation) {
  const index = source.indexOf(annotation)
  if (index < 0) return null
  return mappingValueAt(source, index + annotation.length)
}

/** 读 `("...")` / `(value = "...")` / `({"a","b"})` 的第一个路径，无参数时返回 ''。 */
function mappingValueAt(source, startIndex) {
  let index = startIndex
  while (index < source.length && /\s/.test(source[index])) index += 1
  if (source[index] !== '(') return ''
  const body = sliceParen(source, index)
  if (body === null) return null
  const strings = [...body.matchAll(/"([^"]*)"/g)].map((match) => match[1])
  if (strings.length === 0) return ''
  const explicit = /(?:value|path)\s*=\s*"([^"]*)"/.exec(body)
  return explicit ? explicit[1] : strings[0]
}

function sliceParen(source, openIndex) {
  let depth = 0
  for (let index = openIndex; index < source.length; index += 1) {
    const char = source[index]
    if (char === '(') depth += 1
    else if (char === ')') {
      depth -= 1
      if (depth === 0) return source.slice(openIndex + 1, index)
    }
  }
  return null
}

function joinPaths(base, value) {
  const clean = (segment) => segment.replace(/\{\s*[^}]+\s*\}/g, '{}').replace(/\/+/g, '/')
  const left = base ? `/${clean(base)}` : ''
  const right = value ? `/${clean(value)}` : ''
  return `${left}${right}`.replace(/\/{2,}/g, '/') || '/'
}

// ==================== 主流程 ====================

/**
 * 扫描交付层视图记录里以数值形态承载的 tenantId。
 *
 * 只匹配"声明形态"（`long tenantId` / `Long tenantId`），不匹配局部变量用法以外的东西：
 * 记录组件声明与构造参数是唯一能稳定成形的写法，命中即应改成 `String tenantId` +
 * `V2Wire.tenant(...)`（见 server-v2/feige-web/.../rest/V2Wire.java）。
 */
function scanTenantIdWireType(shape) {
  const hits = []
  if (shape.status !== 'OK') return { hits, records: 0, files: 0, status: 'SKIP' }
  let records = 0
  for (const file of shape.paths) {
    const source = readFileSync(file, 'utf8')
    // 只看记录组件声明：方法参数里的 `long tenantId` 是服务入参/中间量，与线格式无关
    // （V2Wire.tenant(long) 自己就必须是数值形参）。
    for (const match of source.matchAll(/\brecord\s+\w+\s*(<[^>]*>)?\s*\(((?:[^()]|\([^()]*\))*)\)/gs)) {
      records += 1
      const components = match[2]
      const drift = /\b(long|Long)\s+tenantId\b/.exec(components)
      if (!drift) continue
      const line = source.slice(0, match.index).split(/\r?\n/).length
      hits.push({ file: rel(file), line, type: drift[1] })
    }
  }
  return { hits, records, files: shape.files, status: 'OK' }
}

/**
 * F 段：管理端列表筛选的取值域三方对账。
 *
 * 契约枚举 →（AdminStateVocabularyTest）→ 服务端值域 →（领域常量反射）→ 领域枚举，
 * 这一段管最后两跳：**契约枚举 ⇄ 前端下拉数组**，以及**查询参数的枚举与行 schema 的枚举是不是同一枚**。
 *
 * 判据全部按"点名 + 分母"写：一条对不上就报哪一条，少了一条（改了名、删了数组）也报——
 * 否则一次重命名就能让这一段悄悄变成空转。
 */
const ADMIN_DOMAIN_PAIRS = [
  ['AdminErrandPreviewAction', 'ERRAND_PREVIEW_ACTION_DOMAIN'],
  ['AdminContentState', 'CONTENT_STATE_DOMAIN'],
  ['AdminAnnouncementState', 'ANNOUNCEMENT_STATE_DOMAIN'],
  ['AdminPageState', 'PAGE_STATE_DOMAIN'],
  ['AdminActivityState', 'ACTIVITY_STATE_DOMAIN'],
  ['AdminFeedbackState', 'FEEDBACK_STATE_DOMAIN'],
  ['AdminRatingState', 'RATING_STATE_DOMAIN'],
  ['AdminOrderState', 'ORDER_STATE_DOMAIN'],
  ['AdminAuditFilterState', 'AUDIT_FILTER_STATE_DOMAIN'],
  // V129 审批中心：审批单状态机（PENDING/APPROVED/REJECTED/EXECUTED/EXPIRED）下拉抄本
  ['AdminApprovalState', 'APPROVAL_STATE_DOMAIN'],
  // 审批动作目录（与 SensitiveAction 订单族同词表）：筛选侧与响应侧共用同一枚
  ['AdminApprovalAction', 'APPROVAL_ACTION_DOMAIN'],
  // 认证状态不是 Admin* 前缀的那批：它与身份侧、审核队列共用同一枚枚举。
  // 值域链路对前缀无感——下拉里的值来自契约，那契约叫什么都得钉住（§70）。
  ['VerificationStatus', 'VERIFICATION_STATUS_DOMAIN'],
  ['VerificationEvidenceProgress', 'VERIFICATION_EVIDENCE_PROGRESS_DOMAIN'],
  // 这一枚不是下拉（列表路由没有 kind 参数），是**标签表的定义域**：页面按它给中文，
  // 少一格就是审核台上的一串英文原文。F 段的判据本来就只管"契约枚举 ⇄ 前端这一份抄本"，
  // 抄本被用如下拉还是用作标签，由 H 段与前端各自的用例去区分。
  ['AdminContentKind', 'ADMIN_CONTENT_KIND_DOMAIN'],
  // 跑腿工作台（V4 第二批）的筛选值域抄本
  ['ErrandAutoCompletionBlockReason', 'ERRAND_BLOCK_REASON_DOMAIN'],
  ['ErrandRiskLevel', 'ERRAND_RISK_LEVEL_DOMAIN'],
  // 跑腿 V154：来源类型（NONE = 直接发单，SECONDHAND_ORDER = 二手订单）。行内这一格恒下发，
  // 下拉三格（全部 / 直接发单 / 二手订单）与行 schema 同一枚枚举。
  ['AdminErrandOrderSourceKind', 'ERRAND_SOURCE_KIND_DOMAIN'],
  // S9 后台交接历史：在途与已取货两个阶段（交接只允许这两种订单态）。
  ['AdminErrandHandoffStage', 'ADMIN_ERRAND_HANDOFF_STAGE_DOMAIN'],
  // V155 关单方式筛选：与行内同词序的抄本（关闭原因从"只看得见"升级成"能筛"）
  ['AdminErrandOrderCloseKind', 'ERRAND_CLOSE_KIND_DOMAIN'],
  // 跑腿 V4 第四批（6.2/6.4）：SLA 任务/申诉的值域抄本
  ['ErrandSlaTaskKind', 'ERRAND_SLA_KIND_DOMAIN'],
  ['ErrandSlaLayer', 'ERRAND_SLA_LAYER_DOMAIN'],
  ['ErrandSlaTaskStatus', 'ERRAND_SLA_STATUS_DOMAIN'],
  ['ErrandRiskAppealStatus', 'ERRAND_APPEAL_STATUS_DOMAIN'],
  // 二手商品审核队列（V43）的筛选值域抄本
  ['AdminSecondhandListingState', 'SECONDHAND_LISTING_STATE_DOMAIN'],
  // 历史匿名保留审批申请状态机
  ['AdminSecondhandLegacyPolicyApprovalState', 'SECONDHAND_LEGACY_POLICY_APPROVAL_STATE_DOMAIN'],
  // 资金流水（本校全账本）：来源/方向两枚筛选的值域抄本
  ['LedgerSourceType', 'LEDGER_SOURCE_TYPE_DOMAIN'],
  ['LedgerDirection', 'LEDGER_DIRECTION_DOMAIN'],
  // 骑手列表（V4 后续）：骑手生命周期派生态的值域抄本
  ['AdminRiderState', 'RIDER_STATE_DOMAIN'],
  // 提现队列（V77）：裁决队列的筛选值域抄本
  ['AdminWithdrawalState', 'WITHDRAWAL_STATE_DOMAIN'],
  // 资金补偿工单（2026-10-29）：状态筛选与行 schema 共用同一枚枚举
  ['CompensationCaseState', 'COMPENSATION_STATE_DOMAIN'],
  // 媒体审核台（P0-4）：机审结论筛选的抄本。这枚不叫 Admin*State，派生判据
  // （/^Admin.*State$/）扫不到它，靠下面 ADMIN_ENUM_PARAM_PAIRS 那条把值域链钉住。
  ['ModerationMachineDecision', 'MODERATION_MACHINE_DECISION_DOMAIN'],
  // V120 客户端错误上报：错误类型 / 处理状态两枚筛选值域抄本
  ['ClientErrorReportType', 'CLIENT_ERROR_TYPE_DOMAIN'],
  ['ClientErrorReportStatus', 'CLIENT_ERROR_STATUS_DOMAIN'],
  ['SecondhandChannelComplaintChannel', 'SECONDHAND_CHANNEL_COMPLAINT_CHANNEL_DOMAIN'],
  // V135 积分商城：目录上下架与兑换状态机两枚筛选值域抄本
  ['AdminRewardState', 'REWARD_STATE_DOMAIN'],
  ['AdminRewardRedemptionState', 'REWARD_REDEMPTION_STATE_DOMAIN'],
]

/** 有枚举但没有前端下拉数组的例外，必须写清"为什么没有"，否则 F 段的派生判据直接报红。 */
const ENUM_WITHOUT_FRONTEND_DOMAIN = {
  // board.state 是 active 位推导出来的展示值，那一列不是可筛事实（JooqAdminReadGateway#filterable 会拒收）
  AdminBoardState: '板块状态可显示不可筛：它是 active 位的推导值，没有对应的列',
}

/**
 * 筛选侧是响应侧**真子集**的路由：多出来的每一格都要点名，并写明"为什么筛不了"。
 * 这类路由不能塞进 ADMIN_PARAM_PAIRS（那条判据是"两侧逐字逐序相等"），但也不能因为
 * "形状不一样"就干脆不登记——那正是审计结论这一格当初漏掉的原因。
 */
const ADMIN_PARAM_SUBSET_PAIRS = [
  // 二手商品审核队列（V43）：筛不掉 DRAFT——草稿保留枚举但无入口，库里永远没有那一格
  ['/api/v2/admin/secondhand/listings', 'SecondhandListing', 'AdminSecondhandListingState', ['DRAFT']],
  // FAILED 只在响应枚举里：库里今天没有写入方，按它筛必然 0 行（服务端绑的是 StateFilter 三值枚举）
  ['/api/v2/admin/audit-logs', 'AuditLog', 'AdminAuditFilterState', ['FAILED']],
]

/** 列表路由：查询参数 state 与行 schema 的 state 必须是同一枚枚举。 */
const ADMIN_PARAM_PAIRS = [
  ['/api/v2/admin/contents', 'AdminContentRecord', 'AdminContentState'],
  ['/api/v2/admin/announcements', 'Announcement', 'AdminAnnouncementState'],
  ['/api/v2/admin/pages', 'PageTemplate', 'AdminPageState'],
  ['/api/v2/admin/activities', 'Activity', 'AdminActivityState'],
  ['/api/v2/admin/ratings', 'Rating', 'AdminRatingState'],
  ['/api/v2/admin/feedback', 'Feedback', 'AdminFeedbackState'],
  ['/api/v2/admin/orders', 'AdminOrderRecord', 'AdminOrderState'],
  // 跑腿工作台（V4 第二批）：state 筛选与 AdminOrderRecord 共用 AdminOrderState 并集
  ['/api/v2/admin/errand/orders', 'AdminErrandOrderRow', 'AdminOrderState'],
  // 骑手列表：state 筛选与行 schema 的 state 同一枚（骑手生命周期派生态）
  ['/api/v2/admin/errand/riders', 'AdminRiderRow', 'AdminRiderState'],
  // 提现队列（V77）：typed 控制器直查 settlement_record，state 与行 schema 同一枚
  // 仲裁队列（2026-11-28）：state 筛选与行 schema 的 state 同为 ArbitrationCaseState——三档都在队列里出现
  ['/api/v2/admin/secondhand/disputes', 'DisputeQueueRow', 'ArbitrationCaseState'],
  ['/api/v2/admin/withdrawals', 'AdminWithdrawalRecord', 'AdminWithdrawalState'],
  // 资金补偿工单（2026-10-29）：state 筛选与行 schema 同一枚
  ['/api/v2/admin/funds/compensation-cases', 'AdminCompensationCase', 'CompensationCaseState'],
  // V129 审批中心：state 筛选与行 schema 共用 AdminApprovalState
  ['/api/v2/admin/approvals', 'AdminApproval', 'AdminApprovalState'],
  // 匿名内容 SOFT_DELETE 策略的独立审批队列
  ['/api/v2/admin/secondhand/legacy-anonymous-policy-approvals', 'SecondhandLegacyPolicyApproval',
    'AdminSecondhandLegacyPolicyApprovalState'],
  // V135 积分商城：目录与兑换队列的 state 筛选各自与行 schema 同一枚枚举
  ['/api/v2/admin/rewards', 'AdminRewardEntry', 'AdminRewardState'],
  ['/api/v2/admin/rewards/redemptions', 'AdminRewardRedemptionEntry', 'AdminRewardRedemptionState'],
]

/**
 * 参数名**不叫 state** 的那一类：[路由, 行 schema, 参数名, 枚举名]。
 *
 * §70 的 `GET /api/v2/admin/users?verification` 是第一条。把它单列而不是塞进上面那张表，
 * 是因为上面那条判据钉的是"state 这一枚"；而"查询参数与行字段共用一枚枚举、且那一格必须下发"
 * 这条规矩跟参数叫什么名字无关——下一枚叫 `category`、叫 `channel` 的都得走同一条路。
 */
const ADMIN_ENUM_PARAM_PAIRS = [
  ['/api/v2/admin/errand/orders/{id}/action-preview', 'AdminErrandActionPreview', 'action', 'AdminErrandPreviewAction'],
  ['/api/v2/admin/users', 'AdminUserRecord', 'verification', 'VerificationStatus'],
  // 认证队列那枚下拉比 users 早存在（参数叫 status，行里也叫 status）：
  // 这条判据一上线就把它也拽进对账，说明"值域链路"本来就该覆盖它，不是为 §70 特设的。
  ['/api/v2/admin/verifications', 'StudentVerification', 'status', 'VerificationStatus'],
  ['/api/v2/admin/verifications', 'StudentVerification', 'evidenceProgress', 'VerificationEvidenceProgress'],
  // 跑腿工作台（V4 第二批）：blockReason/riskLevel 两枚 + 救援队列的阻断原因（同名同枚）。
  // completionMethod 不设筛选——完成方式与 state 一一对应（COMPLETED_MANUAL/AUTO/ADMIN），
  // 多一枚冗余筛选只会让"按方式筛"与"按态筛"各说一套。
  ['/api/v2/admin/errand/orders', 'AdminErrandOrderRow', 'blockReason', 'ErrandAutoCompletionBlockReason'],
  ['/api/v2/admin/errand/orders', 'AdminErrandOrderRow', 'sourceKind', 'AdminErrandOrderSourceKind'],
  ['/api/v2/admin/errand/orders', 'AdminErrandOrderRow', 'riskLevel', 'ErrandRiskLevel'],
  // V155 关单方式筛选：行内 closeKind 与筛选侧同词表（这枚参数让"为什么关"从只读变可筛）
  ['/api/v2/admin/errand/orders', 'AdminErrandOrderRow', 'closeKind', 'AdminErrandOrderCloseKind'],
  ['/api/v2/admin/errand/rescue-queue', 'AdminErrandOrderRow', 'blockReason', 'ErrandAutoCompletionBlockReason'],
  // 跑腿 V4 第四批（6.2/6.4）：SLA 任务队列三枚 + 申诉状态一枚
  ['/api/v2/admin/errand/sla-tasks', 'AdminErrandSlaTaskRow', 'status', 'ErrandSlaTaskStatus'],
  ['/api/v2/admin/errand/sla-tasks', 'AdminErrandSlaTaskRow', 'layer', 'ErrandSlaLayer'],
  ['/api/v2/admin/errand/sla-tasks', 'AdminErrandSlaTaskRow', 'kind', 'ErrandSlaTaskKind'],
  ['/api/v2/admin/errand/risk-appeals', 'AdminErrandRiskAppealRow', 'status', 'ErrandRiskAppealStatus'],
  // 媒体审核台（P0-4）：入参名与行属性名同名（machineDecision），两侧共用同一枚 $ref，
  // 所以两侧一旦各抄一份枚举，"筛得出的值读不回来"立刻可见。
  ['/api/v2/admin/media/moderation-queue', 'AdminMediaModerationItem', 'machineDecision', 'ModerationMachineDecision'],
  // 资金流水（本校全账本）：来源/方向两枚筛选与行内同格共用同一枚 $ref。
  ['/api/v2/admin/funds/ledger', 'AdminFundsLedgerEntry', 'sourceType', 'LedgerSourceType'],
  ['/api/v2/admin/funds/ledger', 'AdminFundsLedgerEntry', 'direction', 'LedgerDirection'],
  // V120 客户端错误上报：errorType/status 两枚筛选与行内同格共用同一枚 $ref。
  ['/api/v2/admin/client-errors', 'ClientErrorReport', 'errorType', 'ClientErrorReportType'],
  ['/api/v2/admin/client-errors', 'ClientErrorReport', 'status', 'ClientErrorReportStatus'],
  // V129 审批中心：action 既是筛选参数也是响应行必发格，两侧必须 $ref 同一枚枚举。
  ['/api/v2/admin/approvals', 'AdminApproval', 'action', 'AdminApprovalAction'],
  ['/api/v2/admin/secondhand/channel-complaints/policy', 'SecondhandChannelComplaintPolicyView', 'channel', 'SecondhandChannelComplaintChannel'],
]

function resolveSchema(doc, refOrSchema, problems, where) {
  if (!refOrSchema) return null
  if (Array.isArray(refOrSchema.enum)) return refOrSchema
  // Nullable enum cells are represented as oneOf([$ref, {type: null}]).
  // Compare the non-null branch with the query enum instead of treating the
  // wrapper as a second, unrelated domain.
  if (Array.isArray(refOrSchema.oneOf)) {
    const alternatives = refOrSchema.oneOf
    const nonNull = alternatives.filter((candidate) => candidate?.type !== 'null')
    if (alternatives.length !== 2 || nonNull.length !== 1
        || !alternatives.some((candidate) => candidate?.type === 'null')) return null
    return resolveSchema(doc, nonNull[0], problems, where)
  }
  const ref = refOrSchema.$ref
  if (typeof ref !== 'string' || !ref.startsWith('#/')) return null
  const node = ref.slice(2).split('/').reduce((acc, part) => (acc ? acc[part.replace(/~/g, '/')] : undefined), doc)
  if (!node) fail(problems, 'STATE_DOMAIN_UNRESOLVABLE', `${where} 的 $ref 指向不存在的位置：${ref}`)
  return node
}

function checkAdminStateDomains(doc) {
  const problems = []
  const schemas = doc?.components?.schemas ?? {}
  const formatFile = join(REPO, 'apps', 'admin', 'src', 'v2', 'views', 'shared', 'format.ts')
  if (!existsSync(formatFile)) {
    fail(problems, 'STATE_DOMAIN_SOURCE_MISSING', `找不到前端值域文件：${relative(REPO, formatFile)}`)
    return { problems, compared: 0, coverageFloor: 0, derivedParams: 0, derivedEnums: 0 }
  }
  const format = readFileSync(formatFile, 'utf8')

  let compared = 0
  for (const [enumName, arrayName] of ADMIN_DOMAIN_PAIRS) {
    const declared = schemas[enumName]?.enum
    if (!Array.isArray(declared)) {
      fail(problems, 'STATE_ENUM_MISSING', `契约里没有 ${enumName} 或它不是枚举（F 段的分母塌了）`)
      continue
    }
    const block = new RegExp(`export const ${arrayName}\\s*:[^=]*=\\s*\\[([^\\]]*)\\]`).exec(format)
    if (!block) {
      fail(problems, 'STATE_DOMAIN_ARRAY_MISSING',
        `前端值域数组 ${arrayName} 不存在或形状不是"字面量数组"：下拉就没被契约钉住`)
      continue
    }
    const listed = [...block[1].matchAll(/'([^']*)'/g)].map((match) => match[1])
    if (listed.join('|') !== declared.join('|')) {
      fail(problems, 'STATE_DOMAIN_DRIFT',
        `${arrayName} 与契约 ${enumName} 不一致（顺序也是契约的一部分：它就是下拉的显示顺序）\n`
        + `        契约：${declared.join(', ')}\n        前端：${listed.join(', ')}`)
    }
    compared += 1
  }

  for (const [path, recordName, enumName] of ADMIN_PARAM_PAIRS) {
    const params = doc?.paths?.[path]?.get?.parameters ?? []
    const state = params.find((param) => param?.name === 'state')
    const paramSchema = resolveSchema(doc, state?.schema, problems, `${path}#state`)
    const recordState = schemas[recordName]?.properties?.state
    const recordSchema = resolveSchema(doc, recordState, problems, `${recordName}.state`)
    for (const [label, schema] of [[`GET ${path}#state`, paramSchema], [`${recordName}.state`, recordSchema]]) {
      if (!schema) {
        // "解析不到"不能等同于"没得比"：把 state 参数退回裸 string 正是这一格最省事的退化方式
        fail(problems, 'STATE_DOMAIN_SIDE_MISSING',
          `${label} 已经没有取值域（既不是枚举也 $ref 不到枚举）：筛选侧或响应侧脱链了`)
        continue
      }
      if (!Array.isArray(schema.enum) || schema.enum.join('|') !== schemas[enumName]?.enum?.join('|')) {
        fail(problems, 'STATE_DOMAIN_SIDE_DRIFT',
          `${label} 与 ${enumName} 不是同一套值：筛选侧与响应侧各说一套，页面就会显出一个筛不中的值`)
      }
    }
    compared += 1
  }
  // 不叫 state 的枚举入参：同一枚枚举要同时站在筛选侧与响应侧，而且响应侧那格必须恒下发
  for (const [route, recordName, paramName, enumName] of ADMIN_ENUM_PARAM_PAIRS) {
    const params = doc?.paths?.[route]?.get?.parameters ?? []
    const declared = params.find((item) => item?.name === paramName)
    if (!declared) {
      fail(problems, 'ENUM_PARAM_PAIR_STALE',
        `F 段登记的 GET ${route}#${paramName} 在契约里已经没有这枚查询参数了：筛选被撤走却没删登记`)
      continue
    }
    const paramSchema = resolveSchema(doc, declared.schema, problems, `${route}#${paramName}`)
    const rowSchema = resolveSchema(doc, schemas[recordName]?.properties?.[paramName], problems,
      `${recordName}.${paramName}`)
    const canonical = schemas[enumName]
    // 判"同一枚"而不是"同一套取值"：内容相同的两份内联枚举会各自漂移，那正是 §62 的成因
    for (const [label, schema] of [[`GET ${route}#${paramName}`, paramSchema], [`${recordName}.${paramName}`, rowSchema]]) {
      if (schema !== canonical) {
        fail(problems, 'ENUM_PARAM_SIDE_DRIFT',
          `${label} 不是 $ref 到 ${enumName} 本身：两侧一旦各抄一份，"筛得出的值读不回来"就没人管了`)
      }
    }
    if (!Array.isArray(schemas[recordName]?.required)
      || !schemas[recordName].required.includes(paramName)) {
      fail(problems, 'ENUM_PARAM_ROW_NOT_REQUIRED',
        `${recordName}.${paramName} 是筛选入参却不在 required 里：能按它筛的那一格必须每行都下发，`
        + '否则页面就得为「服务端到底发没发」再猜一次（§69 那条 users#verification 登记就是这么长出来的）')
    }
    if (!ADMIN_DOMAIN_PAIRS.some((pair) => pair[0] === enumName)) {
      fail(problems, 'ENUM_PARAM_DOMAIN_UNPAIRED',
        `${enumName} 被 ${route}#${paramName} 用来筛值，却没有配对应的前端下拉数组：值域链路断在最前面那一跳`)
    }
    compared += 1
  }
  // 真子集那一类路由：两侧不许"各说一套"，但要允许响应侧多出**点名过的那几格**
  for (const [path, recordName, enumName, extras] of ADMIN_PARAM_SUBSET_PAIRS) {
    const params = doc?.paths?.[path]?.get?.parameters ?? []
    const state = params.find((param) => param?.name === 'state')
    const paramSchema = resolveSchema(doc, state?.schema, problems, `${path}#state`)
    const recordSchema = resolveSchema(doc, schemas[recordName]?.properties?.state, problems, `${recordName}.state`)
    const filterValues = schemas[enumName]?.enum
    if (!Array.isArray(filterValues)) {
      fail(problems, 'STATE_ENUM_MISSING', `契约里没有 ${enumName} 或它不是枚举（${path} 的筛选侧没有值域可对账）`)
      continue
    }
    if (paramSchema && Array.isArray(paramSchema.enum) && paramSchema.enum.join('|') !== filterValues.join('|')) {
      fail(problems, 'STATE_DOMAIN_SIDE_DRIFT',
        `GET ${path}#state 与 ${enumName} 不是同一套值：筛选入参绕开了自己的取值域`)
    }
    if (recordSchema && Array.isArray(recordSchema.enum)) {
      const missing = filterValues.filter((value) => !recordSchema.enum.includes(value))
      if (missing.length > 0) {
        fail(problems, 'STATE_DOMAIN_SIDE_DRIFT',
          `${recordName}.state 少了筛选侧的 ${missing.join(', ')}：能按它筛却永远读不到那一格`)
      }
      const undeclared = recordSchema.enum.filter((value) => !filterValues.includes(value) && !extras.includes(value))
      const unheld = extras.filter((value) => !recordSchema.enum.includes(value))
      if (undeclared.length > 0 || unheld.length > 0) {
        fail(problems, 'STATE_DOMAIN_SIDE_DRIFT',
          `${path} 的响应侧比筛选侧多出的格子与登记不符（响应多：${undeclared.join(', ') || '无'}；`
          + `登记已不在响应里：${unheld.join(', ') || '无'}）：多筛出来的每一格都要写明"为什么筛不了"`)
      }
    }
    compared += 1
  }
  // 分母不能由清单自己说了算：两条清单各自从契约里**派生**一遍，派生出来却没登记的、
  // 登记了却派生不出来的，都是事故。否则把 ADMIN_PARAM_PAIRS 删一行就能让这一段对某条路由永久空转，
  // 而上面那条 coverage 判据（compared < 清单长度）恰恰看不见这种"自我调适"的缩小。
  const derivedParamPaths = Object.entries(doc?.paths ?? {})
    .filter(([path, operation]) => path.startsWith('/api/v2/admin/')
      && (operation?.get?.parameters ?? []).some((param) => param?.name === 'state'))
    .map(([path]) => path).sort()
  const registeredPaths = [...ADMIN_PARAM_PAIRS.map((pair) => pair[0]),
    ...ADMIN_PARAM_SUBSET_PAIRS.map((pair) => pair[0])].sort()
  for (const path of derivedParamPaths) {
    if (!registeredPaths.includes(path)) {
      fail(problems, 'STATE_PARAM_UNREGISTERED',
        `GET ${path} 声明了 state 查询参数却没登记进 F 段：这一段不会再对账它，清单是被人为缩小的`)
    }
  }
  for (const path of registeredPaths) {
    if (!derivedParamPaths.includes(path)) {
      fail(problems, 'STATE_PARAM_STALE',
        `F 段登记的 ${path} 在契约里已经没有 state 参数了：要么路由改名，要么这条筛选已经没了`)
    }
  }
  // 同一套"清单 ⇄ 派生"的规矩，管的是**不叫 state** 的枚举入参（§70 起才有第二条腿）：
  // 契约里每一枚带值域的管理端查询参数都必须在 ADMIN_ENUM_PARAM_PAIRS 里有一条，
  // 反过来在册的每条都得还能从契约里派生出来。少了这一圈，"新接一枚枚举筛选却没人对账值域"
  // 就又成了一条只能靠人记得的暗路。
  const derivedEnumParams = []
  for (const [route, operation] of Object.entries(doc?.paths ?? {})) {
    if (!route.startsWith('/api/v2/admin/')) continue
    for (const item of operation?.get?.parameters ?? []) {
      const ref = item?.schema?.$ref
      if (typeof ref !== 'string' || !ref.startsWith('#/')) continue
      const target = ref.slice(2).split('/').reduce((acc, part) => (acc ? acc[part.replace(/~/g, '/')] : undefined), doc)
      if (Array.isArray(target?.enum)) derivedEnumParams.push({ route, name: item?.name, enumName: ref.split('/').pop() })
    }
  }
  const registeredEnumParams = ADMIN_ENUM_PARAM_PAIRS.map(([route, , name]) => ({ route, name }))
  for (const found of derivedEnumParams.filter((item) => item.name !== 'state')) {
    if (!registeredEnumParams.some((reg) => reg.route === found.route && reg.name === found.name)) {
      fail(problems, 'ENUM_PARAM_UNREGISTERED',
        `GET ${found.route}#${found.name} 的取值域是枚举（${found.enumName}）却没登记进 F 段：`
        + '这枚下拉里的值从此没人对账')
    }
  }
  for (const reg of registeredEnumParams) {
    if (!derivedEnumParams.some((found) => found.route === reg.route && found.name === reg.name)) {
      fail(problems, 'ENUM_PARAM_STALE',
        `F 段登记的 ${reg.route}#${reg.name} 在契约里已经不是枚举形状的查询参数了：改名或撤参数都要同步清单`)
    }
  }
  // 契约里每一枚 Admin*State 都必须有对应的前端下拉数组；例外逐条写明出处，不写例外名一律算事故
  const derivedStateEnums = Object.keys(schemas).filter((name) => /^Admin.*State$/.test(name)).sort()
  const pairedEnums = ADMIN_DOMAIN_PAIRS.map((pair) => pair[0]).sort()
  for (const enumName of derivedStateEnums) {
    if (!pairedEnums.includes(enumName) && !ENUM_WITHOUT_FRONTEND_DOMAIN[enumName]) {
      fail(problems, 'STATE_ENUM_UNPAIRED',
        `契约枚举 ${enumName} 既没有前端下拉数组，也没登记"为什么可以没有"：新加的值域就此没人对账`)
    }
  }
  for (const enumName of pairedEnums) {
    // 反向判据不能拿名字形状当依据： paired 清单里可以出现非 Admin* 前缀的共用枚举
    // （VerificationStatus 就是），只要它在契约里真的还是一枚枚举。
    if (!Array.isArray(schemas[enumName]?.enum)) {
      fail(problems, 'STATE_ENUM_PAIR_STALE',
        `F 段登记的 ${enumName} 在契约里已经不是一枚枚举了（改名或取值被内联进 schema）`)
    }
  }
  // 分母：四条清单都要逐条对上，少一条就是改名/删条目级别的事故。
  // 两侧各补过一格：我这边把子集路由（ADMIN_PARAM_SUBSET_PAIRS）算进来（实测见 `f-floor-before-after.txt`：
  //   旧地板只算两条清单，掏空子集那段循环体，门禁在现网代码上仍 exit=0 且自称"15/15 项对账"），
  //   对方那侧加了"契约参数"（ADMIN_ENUM_PARAM_PAIRS）。取并集而不是各留一边：地板少算哪一段，那一段
  //   就能被整段掏空而不响 —— 清单缩小不该由地板管（地板跟着缩），地板管的正是"清单没短、却没比那么多"。
  const coverageFloor = ADMIN_DOMAIN_PAIRS.length + ADMIN_PARAM_PAIRS.length + ADMIN_PARAM_SUBSET_PAIRS.length + ADMIN_ENUM_PARAM_PAIRS.length
  if (compared < coverageFloor) {
    fail(problems, 'STATE_DOMAIN_COVERAGE_REGRESSION',
      `F 段对账从 ${coverageFloor} 降到 ${compared}：值域链路上有人改了名或删了数组（含子集路由与"契约参数"那两段）`)
  }
  return { problems, compared, coverageFloor, derivedParams: derivedParamPaths.length, derivedEnums: derivedStateEnums.length,
    derivedEnumParams: derivedEnumParams.filter((item) => item.name !== 'state').length }
}

// ==================== G 段：查询参数是否真的参与查询 ====================

/**
 * G 段管的是 F 段管不到的那一类形状：**契约声明了查询参数，服务端收下就丢**。
 *
 * 三边关系，缺任何一边都是一格"能传却筛不动"：
 *   契约有参数 + 处理器读了它               ⇒ 正常
 *   契约有参数 + 处理器没读 + 登记表点名了   ⇒ 已登记的能力缺口（页面据此退回本地筛并显示口径）
 *   契约有参数 + 处理器没读 + 没登记         ⇒ 参数被静默丢掉，管理员看到的是"筛了，没变化"
 * 反向两条同样要判：登记表点名了一枚契约里已经不存在的查询参数（那条登记是死的，页面的退回逻辑还挂着），
 * 以及登记表说"服务端不参与"而处理器其实在读——§70 之前 users#verification 正是这个形状：
 * 服务端早已能筛，登记没删，于是页面永远退回本地筛。当时只靠前端一条 vitest 按住，这里补上服务端侧。
 *
 * 为什么 F 段没盖住这一格：F 判的是**取值域**，只对带 enum 形状（或 $ref 到枚举）的参数有兴趣，
 * 一枚裸 string 参数正好从它脚下滑过去；把 `state` 退回裸 string 就能同时躲开两段。
 * 所以 G 段刻意**不看值的形状**，只看"读没读"——两段各有各的盲区，互为补集。
 *
 * 只判管理端（/api/v2/admin/）：三边里的第三边（能力登记表）是 apps/admin 独有的，小程序侧没有
 * "这一格服务端不筛"的登记面。非管理端那些带查询参数的 GET 如实记为本段未覆盖，见台账 §72.7。
 */
const ADMIN_QUERY_SCOPE = '/api/v2/admin/'

/** 分页两根不参与筛选，每条列表路由都要读它们；逐条登记只会把真缺口淹在分母里。 */
const QUERY_STRUCTURAL_PARAMS = new Set(['cursor', 'limit'])

/** `@RequestParam(...)` 的声明形状：注解（可带属性）+ 类型（可泛型/数组）+ 参数名。 */
const REQUEST_PARAM_DECL = /@RequestParam\b(\s*\((?:[^()]|\([^()]*\))*\))?\s*([\w.$<>[\], ?]+?)\s+(\w+)\b/g

/** `@PathVariable` 同一形状；它常见地**不带括号**（`@PathVariable String id`），那时要走第二支。 */
const PATH_VARIABLE_DECL = /@PathVariable\b(\s*\((?:[^()]|\([^()]*\))*\))?\s*(?:final\s+)?([\w.$<>[\], ?]+?)\s+(\w+)\b/g

/** `#/components/parameters/Cursor` → 那个节点；不是本地 $ref 就原样返回。 */
function refTarget(doc, node) {
  const ref = node?.$ref
  if (typeof ref !== 'string' || !ref.startsWith('#/')) return node ?? null
  return ref.slice(2).split('/').reduce((acc, part) => (acc ? acc[part.replace(/~/g, '/')] : undefined), doc) ?? null
}

/**
 * 一条操作声明的查询参数名（先把 `$ref` 落地，再按 `in: query` 取）。
 *
 * 之所以自己走这一步：`cursor` / `limit` 在契约里是 `$ref: '#/components/parameters/Cursor'`，
 * 只看 `item.name` 会读到 undefined——那等于把分页两根之外的所有参数都当成"契约没声明"，
 * 整段判据会绿得毫无内容。解析不出的参数（`in` 不是 query 之外还读不到 name）一律点名，不按"没有"处理。
 */
function contractQueryParamNames(doc, operation, problems, where) {
  const names = []
  for (const raw of operation?.parameters ?? []) {
    const resolved = refTarget(doc, raw)
    if (!resolved) {
      fail(problems, 'QUERY_PARAM_UNRESOLVABLE', `${where} 的一枚参数 $ref 落不到节点：无法判断它是否参与查询`)
      continue
    }
    if (typeof resolved.name !== 'string') {
      fail(problems, 'QUERY_PARAM_UNRESOLVABLE', `${where} 的一枚参数没有 name：无法判断它是否参与查询`)
      continue
    }
    if (resolved.in === 'query') names.push(resolved.name)
  }
  return names
}

/**
 * 从 openIndex 处的 `(` 或 `{` 走到配对的闭合符，返回**闭合符之后**的下标；-1 表示不配对。
 *
 * 只数同一种括号，字符串与字符字面量整段跳过（`AuthTokensView{...}` 那类 toString 里的花括号、
 * `'{'` 这类字符字面量都不参与计数）。
 */
function endOfBalanced(source, openIndex) {
  const opener = source[openIndex]
  if (opener !== '(' && opener !== '{') return -1
  const closer = opener === '(' ? ')' : '}'
  let depth = 0
  let quote = null
  for (let index = openIndex; index < source.length; index += 1) {
    const char = source[index]
    if (quote) {
      if (char === BACKSLASH) index += 1
      else if (char === quote) quote = null
      continue
    }
    if (char === '"' || char === '\'') { quote = char; continue }
    if (char === opener) depth += 1
    else if (char === closer) {
      depth -= 1
      if (depth === 0) return index + 1
    }
  }
  return -1
}

/**
 * 从注解之后扫到方法体结束：先跳过方法级注解（连同它们的括号），再取参数表与花括号体。
 *
 * 读不出形状时返回 null，由调用方报成红——"签名读不出来"绝不等"这一格没有参数要判"。
 */
function parseHandlerSignature(source, from) {
  let index = from
  let quote = null
  let paramsOpen = -1
  let bodyOpen = -1
  while (index < source.length) {
    const char = source[index]
    if (quote) {
      if (char === BACKSLASH) index += 1
      else if (char === quote) quote = null
      index += 1
      continue
    }
    if (char === '"' || char === '\'') { quote = char; index += 1; continue }
    if (char === '@') {
      let scan = index + 1
      while (scan < source.length && /[\w.]/.test(source[scan])) scan += 1
      while (scan < source.length && /\s/.test(source[scan])) scan += 1
      if (source[scan] === '(') {
        const after = endOfBalanced(source, scan)
        if (after < 0) return null
        index = after
        continue
      }
      index = scan
      continue
    }
    if (char === '(') { paramsOpen = index; break }
    if (char === '{') { bodyOpen = index; break }
    index += 1
  }
  if (paramsOpen < 0 && bodyOpen < 0) return null
  let params = ''
  if (bodyOpen < 0) {
    const afterParams = endOfBalanced(source, paramsOpen)
    if (afterParams < 0) return null
    params = source.slice(paramsOpen + 1, afterParams - 1)
    bodyOpen = source.indexOf('{', afterParams)
    if (bodyOpen < 0) return null
  }
  const bodyEnd = endOfBalanced(source, bodyOpen)
  if (bodyEnd < 0) return null
  const head = source.slice(from, paramsOpen >= 0 ? paramsOpen : bodyOpen).replace(/\s+/g, ' ').trim()
  return {
    method: /\b(\w+)$/.exec(head)?.[1] ?? '(匿名)',
    params,
    body: source.slice(bodyOpen, bodyEnd),
  }
}

/**
 * 每个 GET 处理器的"声明了哪些查询参数、方法体里读没读"。
 *
 * 判"读没读"是在**剥掉注释的方法体**上按标识符找的：§70 那条 keyword 的说明注释里写着
 * "keyword 仍不参与查询"，不剥注释就会把注释当读取，把唯一的真缺口读成绿。
 */
function collectQueryHandlers(problems) {
  const handlers = new Map()
  if (!existsSync(BACKEND_ROOT)) return handlers
  for (const file of walkJava(BACKEND_ROOT)) {
    const raw = readFileSync(file, 'utf8')
    if (!new RegExp(SPRING_MAPPING).test(raw)) continue
    const label = relative(REPO, file).split(sep).join('/')
    const source = stripComments(raw)
    const typeIndex = /\b(?:class|interface|record|enum)\s+[A-Za-z_]\w*/.exec(source)?.index ?? 0
    const base = firstMappingValue(source, '@RequestMapping') ?? ''
    for (const match of source.matchAll(new RegExp(SPRING_MAPPING, 'g'))) {
      // 类级 @RequestMapping 只是前缀（与 B 段同一口径：类型声明之前的注解全部跳过）
      if (match.index < typeIndex) continue
      // GET 之外也要收：查询参数那半截只判 GET，而"路径模板与绑定对不对得上"与动词无关
      // （POST /verifications/{id}/approve 漏绑 id 同样是一个真缺陷）。
      const verb = match[1].toUpperCase()
      if (verb === 'REQUEST') continue
      const value = mappingValueAt(source, match.index + match[0].length)
      if (value === null) continue // B 段已经报过 BACKEND_UNPARSEABLE，不在这里重复
      const afterAnnotation = endOfBalanced(source, skipSpace(source, match.index + match[0].length))
      const anchor = source[skipSpace(source, match.index + match[0].length)] === '(' && afterAnnotation > 0
        ? afterAnnotation : match.index + match[0].length
      const fullPath = joinPaths(base, value)
      if (!fullPath.startsWith('/api/v2/')) continue
      const signature = parseHandlerSignature(source, anchor)
      if (!signature) {
        fail(problems, 'QUERY_HANDLER_UNPARSEABLE',
          `${label}: GET ${fullPath} 的方法签名或方法体读不出来——本段不能把它当作"参数都读了"`)
        continue
      }
      const declared = []
      for (const decl of signature.params.matchAll(REQUEST_PARAM_DECL)) {
        const attributes = decl[1] ?? ''
        const explicit = /(?:value|name)\s*=\s*"([^"]*)"/.exec(attributes)
          ?? (/^\s*\(\s*"([^"]*)"/.exec(attributes) ?? [])
        declared.push({
          wire: explicit?.[1] ?? decl[3],
          java: decl[3],
          read: new RegExp(`\\b${decl[3]}\\b`).test(signature.body),
        })
      }
      // 路径变量单独收一份：判据不同——它不与契约的**名字**对账（URL 是按位置匹配的，
      // 契约叫 folderId 而代码叫 id 只是客户端标签不一致），对账的是**代码自己的模板与绑定**：
      // 模板里有 {x} 而方法没绑 x ⇒ 那个 id 被静默忽略；绑了 x 而模板里没有 ⇒ Spring 当场
      // MissingPathVariableException（500）。两种都是真缺陷，且都不需要读契约就能判。
      const pathVars = []
      for (const decl of signature.params.matchAll(PATH_VARIABLE_DECL)) {
        const attributes = decl[1] ?? ''
        const explicit = /(?:value|name)\s*=\s*"([^"]*)"/.exec(attributes)
          ?? (/^\s*\(\s*"([^"]*)"/.exec(attributes) ?? [])
        pathVars.push({
          wire: (explicit?.[1] ?? decl[3]).replace(/^\//, ''),
          java: decl[3],
          read: new RegExp(`\\b${decl[3]}\\b`).test(signature.body),
        })
      }
      const markers = (signature.params.match(/@RequestParam\b/g) ?? []).length
      const pathMarkers = (signature.params.match(/@PathVariable\b/g) ?? []).length
      if (pathMarkers !== pathVars.length) {
        fail(problems, 'QUERY_PATHVAR_DECL_UNPARSEABLE',
          `${label}#${signature.method}: 参数表里有 ${pathMarkers} 枚 @PathVariable，只解析出 ${pathVars.length} 条声明`)
        continue
      }
      if (markers !== declared.length) {
        fail(problems, 'QUERY_PARAM_DECL_UNPARSEABLE',
          `${label}#${signature.method}: 参数表里有 ${markers} 枚 @RequestParam，只解析出 ${declared.length} 条声明：`
          + '形状外的那几枚会被当成"契约参数没人读"或"读了却没声明"，两种都是假结论')
        continue
      }
      const key = `${verb} ${normalizePath(fullPath)}`
      if (handlers.has(key)) {
        fail(problems, 'QUERY_HANDLER_DUPLICATE',
          `${key} 有两个 ${verb} 处理器（${handlers.get(key).label}#${handlers.get(key).method} 与 ${label}#${signature.method}）：`
          + '查询参数到底归谁读，这一段无法裁决')
        continue
      }
      handlers.set(key, {
        label,
        method: signature.method,
        declared,
        pathVars,
        // 模板变量必须从**未归一**的路径上取：joinPaths 会把 `{id}` 统一压成 `{}`（那是给路由
        // 对账用的形状），拿它的输出找变量名会永远找到 0 个——本轮第一次跑就是这么造出 5 条假红的
        // （报文自己写着"模板变量是 无"，和同一行里的 `/schools/{}/access-policy` 当场矛盾，才被抓出来）。
        // 这里也别只取方法级 value：`@RequestMapping("/admin/x/{id}")` 把变量写在前缀上是合法形状。
        templateVars: [...new Set(
          [...`/${base}/${value}`.matchAll(/\{\s*([^{}]+?)\s*\}/g)]
            // Spring 允许 `{id:\d+}` 这种带正则约束的写法，变量名只是冒号前那半截
            .map((match) => match[1].split(':')[0].trim()),
        )],
      })
    }
  }
  return handlers
}

function skipSpace(source, index) {
  let cursor = index
  while (cursor < source.length && /\s/.test(source[cursor])) cursor += 1
  return cursor
}

/**
 * 整张能力登记表（key → kind）。G 段只要 filter 那一族，H 段要 field 那一族（"这一格根本不发"），
 * 所以读文件与形状自检只做一次、两侧共用——同一份脏文件不许一边读得出一边读不出。
 *
 * 解析不出配对（改了字段顺序、加了注释隔行）时报红并让整段跳过，绝不按"零条登记"继续判。
 */
function collectCapabilityGaps(problems) {
  const file = join(REPO, 'apps', 'admin', 'src', 'v2', 'views', 'shared', 'capability.ts')
  if (!existsSync(file)) {
    fail(problems, 'QUERY_REGISTRY_MISSING', `找不到能力登记表：${relative(REPO, file)}——G/H 段没有第三边可对账`)
    return null
  }
  const source = readFileSync(file, 'utf8')
  const pairs = [...source.matchAll(/key:\s*'([^']+)'\s*,\s*(?:\/\/[^\n]*\n\s*)*kind:\s*'(\w+)'/g)]
    .map((match) => ({ key: match[1], kind: match[2] }))
  // 计数那一侧要拿**同一枚键**去对，否则"少解析出一条"只报两个数字：登记表有三十条，
  // 谁也没法从"30 条 key、29 条配对"里知道是哪一条的形状改了（本卡 §九 那族"只报计数"的最后一处）。
  const keyNames = [...source.matchAll(/^\s+key:\s*'([^']+)'/gm)].map((match) => match[1])
  if (pairs.length !== keyNames.length) {
    const parsed = new Set(pairs.map((pair) => pair.key))
    const lost = keyNames.filter((name) => !parsed.has(name))
    fail(problems, 'QUERY_REGISTRY_UNPARSEABLE',
      `能力登记表有 ${keyNames.length} 条 key，只解析出 ${pairs.length} 条 key+kind 配对：G/H 段的第三边读不出来，不能当作通过。`
      + `\n        对不上的键：${lost.join('、') || '（一条都没少，是有键重复配对了——检查 kind 的引号/字段顺序/隔行的注释）'}`)
    return null
  }
  const byKey = new Map()
  for (const pair of pairs) byKey.set(pair.key, pair.kind)
  return byKey
}

/**
 * 能力登记表里 `kind: 'filter'` 的那些 `GET 路由#参数` 键——即"这一格服务端不参与查询"的点名。
 *
 * 只认 filter：`field`/`action` 那两类 `#` 说的是响应字段或动作码，不是查询参数，
 * 把它们混进来会把一条合法的响应字段登记判成"契约里没有这枚参数"，逼着人删掉一条真登记。
 */
function collectFilterGapRegistry(problems) {
  const byKey = collectCapabilityGaps(problems)
  if (!byKey) return null
  const filters = new Map()
  for (const [key, kind] of byKey) if (kind === 'filter') filters.set(key, { key, kind })
  return filters
}

function checkAdminQueryParams(doc, backendReady, measureNonAdmin) {
  const problems = []
  const probe = { routes: 0, params: 0, unread: [], noHandler: [], undocumented: [] }
  const empty = { problems, probe, routes: 0, params: 0, bound: 0, registered: 0, skipped: true, reason: '' }
  if (!backendReady) {
    return { ...empty, reason: '后端 Controller 未接线（B 段 SKIP），查询参数无处可判' }
  }
  const registry = collectFilterGapRegistry(problems)
  const handlers = collectQueryHandlers(problems)
  if (registry === null) return { ...empty, reason: '能力登记表读不出来' }
  if (handlers.size === 0) {
    return { ...empty, reason: 'server-v2/feige-web 下一个处理器都没解析出来——尺子断了，不是没有参数' }
  }

  let routes = 0
  let params = 0
  let bound = 0
  let registered = 0
  const contractParams = new Map()
  const table = []
  for (const [route, item] of Object.entries(doc?.paths ?? {})) {
    if (!route.startsWith(ADMIN_QUERY_SCOPE)) continue
    const operation = item?.get
    if (!operation) continue
    const normalized = normalizePath(route)
    const names = contractQueryParamNames(doc, operation, problems, `GET ${route}`).filter((name) => name !== '')
    const filtered = names.filter((name) => !QUERY_STRUCTURAL_PARAMS.has(name))
    // 反向那一条要拿**全量**参数表去核对：登记表的键若指向 `limit` 这类结构参数，
    // 用剔除后的清单判会报成"契约里没有这枚参数"，把人推向删一条其实没写错的登记。
    contractParams.set(normalized, names)
    if (filtered.length === 0) continue
    routes += 1
    params += filtered.length
    const handler = handlers.get(`GET ${normalized}`)
    if (!handler) {
      // 处理器整个不存在：B2 那段管"有没有实现"，这里管"参数去哪了"，两边都要出声，
      // 否则一条没实现的路由会在 G 段留下一个没人认领的"未判分"。
      for (const name of filtered) {
        fail(problems, 'QUERY_PARAM_NO_HANDLER',
          `GET ${route}#${name} 契约声明了这枚查询参数，但找不到对应的处理器，也没有登记它不参与查询`)
      }
      continue
    }
    for (const name of filtered) {
      const key = `GET ${normalized}#${name}`
      const found = handler.declared.find((decl) => decl.wire === name)
      if (registry.has(key) && found?.read) {
        fail(problems, 'QUERY_GAP_DEAD',
          `${key} 登记着"服务端不参与筛选"，但 ${handler.label.replace(/^.*\//, '')}#${handler.method} 的方法体里真的读了它。`
          + '条目要整条删除：留着它，页面会继续挂本地谓词并写"本地筛选"，把一条已经能筛的用例锁死（§70 的成因）')
        registered += 1
        continue
      }
      if (registry.has(key)) {
        registered += 1
        table.push({ route, param: name, verdict: found ? '登记缺口(声明未读)' : '登记缺口(未声明)' })
        continue
      }
      if (!found) {
        fail(problems, 'QUERY_PARAM_NOT_DECLARED',
          `GET ${route}#${name}：处理器 ${handler.label.replace(/^.*\//, '')}#${handler.method} 的参数表里没有这一枚`
          + `（在册的是 ${handler.declared.map((decl) => decl.wire).join(', ') || '无'}），Spring 会直接把它丢掉。`
          + '要么接进查询，要么在 capability.ts 登记一条 filter 缺口并写明为什么不做')
        continue
      }
      if (!found.read) {
        fail(problems, 'QUERY_PARAM_UNBOUND',
          `GET ${route}#${name}：${handler.method} 收了它却没用（方法体里再也找不到这个标识符），`
          + '管理员看到的是"筛了，没变化"。要么接进查询，要么登记成 filter 缺口')
        continue
      }
      bound += 1
      table.push({ route, param: name, verdict: `${handler.method}() 已读` })
    }
  }

  // 反向第二半：**处理器收了契约说不出来的查询参数**。
  // B 段管的是"后端声明了契约外的**路径**"，一枚契约外的 @RequestParam 从来没人管——
  // 而它恰恰是未文档化的输入面：客户端能传、Spring 会绑、契约与生成的类型都不知道它存在，
  // 于是这条参数既不在前端下拉里、也不在导出/审计的口径里，只在源码里活着。
  let reverseHandlers = 0
  let reverseDeclarations = 0
  let reverseUndocumented = 0
  for (const [key, handler] of handlers) {
    if (!key.startsWith(`GET ${ADMIN_QUERY_SCOPE}`)) continue
    const route = key.slice('GET '.length)
    const declared = contractParams.get(route)
    if (!declared) continue // 这条路由本身不在契约里：B 段的 BACKEND_UNDOCUMENTED 才是它的真因
    reverseHandlers += 1
    reverseDeclarations += handler.declared.length
    for (const decl of handler.declared) {
      if (declared.includes(decl.wire)) continue
      reverseUndocumented += 1
      fail(problems, 'QUERY_PARAM_UNDOCUMENTED',
        `${key}：${handler.method} 声明并绑定了查询参数 "${decl.wire}"（Java 形参 ${decl.java}），`
        + `而契约里这条路由的查询参数只有 ${declared.join(', ') || '无'}。要么补进契约（并同步生成类型），`
        + '要么把它改名/撤掉——留在源码里的参数是一个没人审计得到的输入面')
    }
  }
  // "0 条违规"只有在**确实扫过东西**时才叫通过：键前缀写错、handlers 里全是非管理端路由，
  // 都会让这半个反向判据静默空转。所以分母自己也要有牙（正向那 12 条路由在册而这里 0 ⇒ 尺子断了）。
  if (routes > 0 && reverseHandlers === 0) {
    fail(problems, 'QUERY_REVERSE_EMPTY',
      `正向判到 ${routes} 条管理端路由，反向却一个处理器都没扫到（解析面 ${handlers.size} 个处理器）：`
      + '这一半判据在空转，"0 条契约外参数"不作数')
  }

  // 路径变量那一格：**代码自己的** URI 模板与 @PathVariable 绑定必须互相对得上。
  // 这半截完全不需要读契约（URL 是按位置匹配的，契约里变量叫什么只影响客户端标签），
  // 判的是两种真缺陷：模板有 {id} 而方法没绑/绑了不用 ⇒ 那个 id 被静默忽略；
  // 绑了 {id} 而模板里没有 ⇒ Spring 解析不到占位符，当场 MissingPathVariableException（500）。
  let pathHandlers = 0
  let pathFindings = 0
  for (const [key, handler] of handlers) {
    const adminRoute = key.slice(key.indexOf(' ') + 1).startsWith(ADMIN_QUERY_SCOPE)
    if (handler.templateVars.length === 0 && handler.pathVars.length === 0) continue
    if (adminRoute) pathHandlers += 1
    const bound = new Set(handler.pathVars.map((item) => item.wire))
    for (const name of handler.templateVars) {
      if (!adminRoute) continue
      if (!bound.has(name)) {
        pathFindings += 1
        fail(problems, 'PATH_VAR_UNBOUND',
          `${key}：URI 模板里有 "{${name}}"，但 ${handler.method} 没有绑定它`
          + `（绑的是 ${handler.pathVars.map((item) => item.wire).join(', ') || '无'}）——`
          + '路径里那一段被静默忽略，任何 id 都会拿到同一个结果')
        continue
      }
      const item = handler.pathVars.find((candidate) => candidate.wire === name)
      if (!item.read) {
        pathFindings += 1
        fail(problems, 'PATH_VAR_UNUSED',
          `${key}：${handler.method} 绑定了 "{${name}}" 却没有任何分量用它 ——`
          + '路径里的这个 id 收了就丢，与查询参数不参与查询是同一格缺陷')
      }
    }
    for (const item of handler.pathVars) {
      if (!adminRoute) continue
      if (!handler.templateVars.includes(item.wire)) {
        pathFindings += 1
        fail(problems, 'PATH_VAR_NOT_IN_TEMPLATE',
          `${key}：${handler.method} 绑定了 @PathVariable "${item.wire}"，但该处理器的 URI 模板里`
          + `没有这一段（模板变量是 ${handler.templateVars.join(', ') || '无'}）——`
          + 'Spring 解析不到占位符，这条路由真打过来是 500 MissingPathVariable')
      }
    }
  }

  // 反向：登记表点名的每一格，契约里必须还真有这枚查询参数
  for (const key of registry.keys()) {
    const parsed = /^GET\s+(\S+)#([^#]+)$/.exec(key)
    if (!parsed) {
      fail(problems, 'QUERY_GAP_KEY_SHAPE',
        `能力登记表的键 ${key} 形如 GET 路由#参数 却不是这个形状：页面的退回开关按这一约定拼键`)
      continue
    }
    const normalized = normalizePath(parsed[1])
    const declared = contractParams.get(normalized)
    if (!declared) {
      fail(problems, 'QUERY_GAP_STALE',
        `${key} 登记的是筛选缺口，但契约里 GET ${parsed[1]} 已经没有这枚查询参数（路由改名或参数被撤）`)
      continue
    }
    if (!declared.includes(parsed[2])) {
      fail(problems, 'QUERY_GAP_STALE',
        `${key} 在契约里已经没有这枚查询参数了（GET ${parsed[1]} 的查询参数是 ${declared.join(', ') || '无'}）：`
        + '登记不删，页面的本地谓词和"本地筛选"说明就永远挂着')
    }
  }

  // 只测量、不判分的那一半：非管理端 GET 路由同样被同一个解析器读一遍，但**不进 problems**。
  // 为什么不顺手也闸上：三边关系在这里缺第三边——小程序侧没有"这一格服务端不筛"的登记面，
  // 判红只能逼着人去改别人在飞的控制器。为什么不干脆不测：那样这条未决就只能靠猜。
  // 于是留成一份可复跑的数字，出处与归属写在台账 §72.7。
  if (measureNonAdmin) {
    for (const [route, item] of Object.entries(doc?.paths ?? {})) {
      if (route.startsWith(ADMIN_QUERY_SCOPE)) continue
      const operation = item?.get
      if (!operation) continue
      const names = contractQueryParamNames(doc, operation, [], `GET ${route}`)
        .filter((name) => name && !QUERY_STRUCTURAL_PARAMS.has(name))
      if (names.length === 0) continue
      probe.routes += 1
      probe.params += names.length
      const handler = handlers.get(`GET ${normalizePath(route)}`)
      if (!handler) {
        probe.noHandler.push(`${route}（${names.join(', ')}）`)
        continue
      }
      for (const name of names) {
        const found = handler.declared.find((decl) => decl.wire === name)
        if (!found || !found.read) probe.unread.push(`${route}#${name} —— ${!found ? '参数表里没有' : '收了未读'}`)
      }
      // 同一把尺子的另一半：那边声明了而契约里说不出来的参数（同样只测量）
      const declaredNames = contractQueryParamNames(doc, operation, [], `GET ${route}`)
      for (const decl of handler.declared) {
        if (!declaredNames.includes(decl.wire)) probe.undocumented.push(`${route}#${decl.wire} —— ${decl.java}`)
      }
    }
  }

  return {
    problems, routes, params, bound, registered, skipped: false, reason: '', table, probe,
    reverseHandlers, reverseDeclarations, reverseUndocumented, pathHandlers, pathFindings,
    registryFilters: registry.size, handlers: handlers.size,
  }

}

// ==================== H 段：契约声明的出参枚举格 ⇄ 服务端登记 ⇄ 调用点 ====================

/**
 * F/G 段管"进来的值"：查询参数有没有值域、收下了有没有真去筛。H 段管**出去的值**——
 * 契约在管理端响应里承诺的每一枚枚举属性，服务端要么过出参闸下发，要么显式登记"这一格今天不发"。
 *
 * | 契约声明 | 服务端登记并接线 | 出口与 required 一致 | 前端登记不发 | 结论 |
 * | --- | --- | --- | --- | --- |
 * | 是 | 是 | 是 | — | 正常 |
 * | 是 | 否 | — | 是 | 已登记的"根本不发"：页面不会等到一格里没有的东西 |
 * | 是 | 是 | 否 | — | 必发格被省略 / 可选格把整页打死 |
 * | 是 | 否 | — | 否 | **违约面**：值原样出去（可能越界），或者这一格悄悄没人管 |
 * | 是 | 是 | 是 | 是 | 那条登记是死的（EMIT_GAP_STALE） |
 * | 否 | 是 | — | — | 那条登记是死的（EMIT_CELL_STALE） |
 *
 * 出口模式不许由人手工挑：它等于"这一格域外时页面是报错还是少一列"，
 * 判据取契约自己的 {@code required} 列表——两侧同源于契约，才有对账可言。
 */
const VOCABULARY_FILE = join(BACKEND_ROOT, 'com', 'feige', 'v2', 'web', 'rest', 'admin', 'AdminStateVocabulary.java')
const ADMIN_REST_DIR = join(BACKEND_ROOT, 'com', 'feige', 'v2', 'web', 'rest', 'admin')
/** 折算的唯一出处（§76 把两族 ×N 收进来的那个文件）；第四刀拿它的**方法体**当事实源。 */
const WIRE_FILE = join(BACKEND_ROOT, 'com', 'feige', 'v2', 'web', 'rest', 'V2Wire.java')

const SCALED_SUFFIX = /(Bps|Basis|BasisPoints|Minor)$/
const DECLARED_SCALE = /×\s*(\d{2,7})/
const VIA_WIRE = /\bV2Wire\s*\.\s*(\w+)\s*\(/
const MOVE_POINT = /movePoint(Right|Left)\s*\(\s*(\d+)\s*\)/
/**
 * 页面把线上的整数除回可读值：{@code formatBps(asRow(row).creditBps, 100)}。
 *
 * <p>第一个实参里允许有括号（{@code asRow(row).creditBps} 就是页面里的真写法），只不许有逗号——
 * 一有逗号就跨到下一个实参去了。反面实测：早期写成 `[^,()]*?` 时三处只认出一处，
 * 而"认出一处"照样过掉 inert 那枚哨兵（见 §78.3），所以通过行里把"认出几处 / 比上几处"两个数都打出来。
 */
const PAGE_DIVIDE = /formatBps\(\s*[^,]*?\.(\w+)\s*,\s*(\d+)\s*\)/g
/** 就地解引用：$ref 落到 components.schemas，非 $ref 的节点原样返回（内联对象也算一个 schema）。 */
function contractEmissionDeref(doc, node) {
  if (!node || typeof node !== 'object') return null
  if (typeof node.$ref !== 'string') return node
  if (!node.$ref.startsWith('#/')) return null
  return node.$ref.slice(2).split('/').reduce((acc, part) => (acc ? acc[part.replace(/~/g, '/')] : undefined), doc) ?? null
}

/**
 * 契约面：管理端 2xx 响应行 schema 里的每一枚枚举属性，**含行内一层 $ref 指出去的那个子对象**。
 *
 * 返回两样东西，H 段的两刀各用一样：
 *   {@code cells} —— `行.属性 → {required, enumName, values, routes}`：第一刀的分母（登记 ⇄ 出口模式 ⇄ 前端"不发"）；
 *   {@code rows}  —— 每张行 schema 的**全量属性集**与其中的枚举行号：第二刀用它按分量集反查发射形状。
 *
 * 为什么第二刀要全量属性、又为什么要按名字之外的事来定位发射点：Java 视图记录只发契约声明的一部分
 * （AdminUserRecord 声明 10 格、AdminUserView 只有 8 格——另两格无事实源），所以"这张行由哪个 record
 * 承载"只能是**子集**关系；而类名靠不住——ActionReceipt / AnnouncementView / RatingView / FeedbackView
 * 各在两个控制器里重名且形状不同（探针读数见 audit-evidence/task-11/w1-probe-75*.mjs）。
 */
function collectContractEmissionCells(doc, problems) {
  const cells = new Map()
  const rows = new Map()
  /** 一枚行 schema 进索引：属性全集、其中的枚举行号、出现在哪些路由上。 */
  const noteRow = (index, name, schema, route) => {
    const cur = index.get(name) ?? {
      props: new Set(), enums: new Set(), req: new Set(), routes: new Set(), hosts: new Set(),
      scales: new Map(), scaledBy: new Set(),
    }
    for (const prop of Object.keys(schema.properties ?? {})) {
      const target = contractEmissionDeref(doc, schema.properties[prop])
      cur.props.add(prop)
      if (Array.isArray(target?.enum)) cur.enums.add(prop)
      // 名字带倍率后缀的格：契约说了 ×N 的进第四刀分母，没说的只进"缺口"读数（不判红，见 SCALE_UNDECLARED）
      if (SCALED_SUFFIX.test(prop)) {
        const declared = DECLARED_SCALE.exec(String(target?.description ?? ''))
        if (declared) cur.scales.set(prop, Number(declared[1]))
        else cur.scaledBy.add(prop)
      }
    }
    // 契约的 required 清单（含非枚举格）：第三刀"必发的格必须有值到场"的分母由这里派生
    for (const prop of Array.isArray(schema.required) ? schema.required : []) {
      if (cur.props.has(prop)) cur.req.add(prop)
    }
    cur.routes.add(route)
    index.set(name, cur)
    return cur
  }
  /** 一枚枚举属性进分母。同名格从多条路由汇进来时只补路由，不另设判据（同 §74 的理由）。 */
  const noteCell = (rowName, prop, def, requiredList, route, via) => {
    const target = contractEmissionDeref(doc, def)
    if (!target || !Array.isArray(target.enum)) return
    const key = `${rowName}.${prop}`
    const known = cells.get(key)
    if (known) {
      // 行 schema 是按**名字**解引用的，所以 required 与值集只可能有一份——"两条路由对同一格
      // 说法不同"在这里结构上就构造不出来。（能构造出来的那种分裂是响应里内联一行 schema，
      // 那由 EMIT_SCHEMA_UNNAMED 点名。）这里只补路由，写了永远不会红的判据等于自造假覆盖。
      known.routes.add(route)
      if (via) known.via.add(via)
      return
    }
    cells.set(key, {
      required: requiredList.includes(prop),
      enumName: typeof def.$ref === 'string' ? def.$ref.split('/').pop() : '(inline)',
      values: target.enum,
      routes: new Set([route]),
      via: new Set(via ? [via] : []),
      row: rowName,
    })
  }
  for (const [route, item] of Object.entries(doc?.paths ?? {})) {
    if (!route.startsWith(ADMIN_QUERY_SCOPE)) continue
    for (const [verb, operation] of Object.entries(item ?? {})) {
      if (!['get', 'post', 'put', 'patch', 'delete'].includes(verb) || !operation?.responses) continue
      for (const [code, response] of Object.entries(operation.responses)) {
        if (!/^2/.test(String(code))) continue
        const declared = response?.content?.['application/json']?.schema
        if (!declared) continue
        // 这里不用 F 段那枚 resolveSchema：它只认 $ref 与内联 enum，遇到**内联对象**返回 null，
        // 于是"响应行 schema 是内联写的"这一形状会被整段跳过——正是要抓的那种漏法。
        const top = contractEmissionDeref(doc, declared)
        if (!top) continue
        // 列表响应：行 schema 在 items 的 items 里；单资源响应：顶层就是那一行
        const rowRef = top.properties?.items?.items ?? null
        const rowName = typeof rowRef?.$ref === 'string' ? rowRef.$ref.split('/').pop()
          : (typeof declared.$ref === 'string' ? declared.$ref.split('/').pop() : null)
        const row = rowRef ? contractEmissionDeref(doc, rowRef) : top
        if (!row) continue
        if (!rowName) {
          fail(problems, 'EMIT_SCHEMA_UNNAMED',
            `${verb.toUpperCase()} ${route} 的响应行 schema 是内联对象（${code}）：`
            + '没有名字就无法与服务端登记表对上坐标，这一段的分母会漏掉它')
          continue
        }
        if (!row.properties) continue
        const op = `${verb.toUpperCase()} ${route}`
        noteRow(rows, rowName, row, op)
        const requiredList = Array.isArray(row.required) ? row.required : []
        for (const [prop, def] of Object.entries(row.properties)) {
          noteCell(rowName, prop, def, requiredList, op)
          // 行内一层 $ref：嵌在行里的子对象同样发给页面，它的枚举格若不进分母，
          // "外层每一格都过闸、内层原样透"就成了没人管的漏点（实测的第一例见台账 §75）。
          // 行内的数组子对象（properties.<p>.items.$ref）：同样是逐行发给页面的东西，
          // 只扒一层 $ref 时它的枚举格整段不进分母，内层原样透就成了没人管的漏点。
          // 必须放在下面"非对象就 continue"之前——数组属性没有 $ref，先 continue 就永远走不到这里。
          // 行内的数组子对象（properties.<p>.items.$ref）：按项目既定口径**不递归**——
          // V2AdminErrandRiderController 在证件行上写明"门禁的契约枚举格扫描不递归进 documents[]"，
          // 数组子行里已登记的坐标由下方 EMIT_CELL_ARRAY_INNER 显式豁免（登记盲区，不是通过）。
          // 要递归时，审批结论 / 骑手证件 / 商品留言一整批形状会同时从"不可见"变成"未登记"，
          // 那是独立的覆盖工程，不该搭在一次契约补全里顺手抬上来。
          const itemsRef = def?.type === 'array' && typeof def.items?.$ref === 'string' ? def.items.$ref : null
          if (itemsRef) continue
          const nestedName = typeof def.$ref === 'string' ? def.$ref.split('/').pop() : null
          const nested = nestedName ? contractEmissionDeref(doc, def) : null
          if (!nested?.properties || Array.isArray(nested.enum)) continue
          const nestedIndex = noteRow(rows, nestedName, nested, op)
          nestedIndex.hosts.add(`${rowName}.${prop}`)
          for (const [child, childDef] of Object.entries(nested.properties)) {
            noteCell(nestedName, child, childDef,
              Array.isArray(nested.required) ? nested.required : [], op, `${rowName}.${prop}`)
          }
        }
      }
    }
  }
  return { cells, rows }
}

/**
 * Java 登记面：{@code AdminStateVocabulary.EMITTED} 的键与它指向的常量。
 *
 * 值集只有在"常量是字面量 List.of(\"A\", ...)"时才在这里比；写成 {@code names(Xxx.values())}
 * 或引用别的类的字符串常量的那些，值域由 {@code AdminStateVocabularyTest} 反射钉——
 * 这里读不懂不等于没人管，所以那些格的 values 记成 null（跳过值比对，仍比键与出口模式）。
 */
function collectEmissionRegistry(problems) {
  if (!existsSync(VOCABULARY_FILE)) {
    fail(problems, 'EMIT_REGISTRY_MISSING',
      `找不到出参登记表：${relative(REPO, VOCABULARY_FILE)}——H 段没有第二边可对账`)
    return null
  }
  const source = stripComments(readFileSync(VOCABULARY_FILE, 'utf8'))
  const anchor = source.search(/\bMap<\s*String\s*,\s*List<\s*String\s*>\s*>\s+EMITTED\s*=/)
  const open = anchor < 0 ? -1 : source.indexOf('(', source.indexOf('Map.ofEntries', anchor))
  const close = open < 0 ? -1 : endOfBalanced(source, open)
  if (close < 0) {
    fail(problems, 'EMIT_REGISTRY_UNPARSEABLE',
      '读不出 EMITTED = Map.ofEntries(...) 的配对括号：H 段的第二边读不出来，不能当作通过')
    return null
  }
  const body = source.slice(open + 1, close - 1)
  const entries = [...body.matchAll(/Map\.entry\(\s*"([^"]+)"\s*,\s*([A-Za-z_][\w.]*)\s*\)/g)]
    .map((match) => ({ cell: match[1], constant: match[2] }))
  const declared = (body.match(/Map\.entry\(\s*"/g) ?? []).length
  if (entries.length !== declared) {
    fail(problems, 'EMIT_REGISTRY_UNPARSEABLE',
      `EMITTED 里有 ${declared} 条 Map.entry，只解析出 ${entries.length} 对"键+常量"：`
      + '登记形状不认识的那几条不会参与对账，整段判为读不出来')
    return null
  }
  const constants = new Map()
  for (const match of source.matchAll(/List<\s*String\s*>\s+([A-Z_0-9]+)\s*=\s*([\s\S]*?);/g)) {
    const initializer = match[2]
    const literals = [...initializer.matchAll(/"([^"]*)"/g)].map((item) => item[1])
    // 只有"清一色字符串字面量"才算读得出值集：掺了 X.CONST 那种跨类常量的交给 Java 反射那条判据
    const crossClass = /[A-Za-z_][\w]*\.[A-Z_]/.test(initializer)
    constants.set(match[1], literals.length > 0 && !crossClass ? literals : null)
  }
  const cells = new Map()
  for (const entry of entries) {
    const resolved = constants.has(entry.constant) ? constants.get(entry.constant) : undefined
    cells.set(entry.cell, {
      constant: entry.constant,
      values: resolved ?? null,
      unresolved: resolved === undefined,
    })
  }
  return cells
}

const PRIMITIVE_TYPES = new Set(['boolean', 'int', 'long', 'double', 'float', 'short', 'byte', 'char'])
/** record 头 → 分量表（**按声明顺序**，第三刀要靠序位对齐构造实参）。读不出来返回 null。 */
function recordComponents(header) {
  const open = header.indexOf('(')
  if (open < 0) return null
  const close = endOfBalanced(header, open)
  if (close < 0) return null
  return splitTopLevel(header.slice(open + 1, close - 1)).map((part) => {
    const tokens = part.trim().split(/[\s<>,]+/).filter(Boolean)
    if (tokens.length < 2) return null
    // 原生类型（boolean/int/long…）按定义不可能发 null，这一格不需要到场闸
    return { name: tokens[tokens.length - 1], primitive: PRIMITIVE_TYPES.has(tokens[0]) }
  }).filter(Boolean)
}

/** 按顶层逗号切分（括号/方括号/花括号/尖括号内不切）——分量表与构造实参共用。 */
function splitTopLevel(text) {
  const parts = []
  let buf = '', depth = 0
  for (const char of text) {
    if ('<([{'.includes(char)) depth += 1
    else if ('>)]}'.includes(char)) depth -= 1
    if (char === ',' && depth === 0) { parts.push(buf); buf = '' } else buf += char
  }
  parts.push(buf)
  return parts.map((part) => part.trim()).filter(Boolean)
}

/**
 * 发射点自承可空的读法：这些表达式自己写着"这里可能没有值"。
 * 契约说必发而发射点这么写，两边只能有一个对——第三刀就是来逼这一处表态的。
 *
 * <p>这里按**名字**认这几枚 helper，是个可被绕过的口径（把 `field` 改叫 `maybeField` 就躲开了）。
 * 所以同一刀还配了 {@link nullableHelpersInFile}：按声明体判，与名字无关。两者取并集。
 */
const NULLABLE_READ = /\b(?:field|instant|longField|integer|boolField|booleanField)\(\s*row\s*,|\?\s*null\s*:|\.orElse\(\s*null\s*\)/

/**
 * 第四刀（折算口径）的三面事实源。
 *
 * <p>为什么单独一刀：值域闸判得出"这一格越界没有"，判不出"服务端乘的是不是一千、页面除的是一千还是
 * 一万"。§76 那两枚 ×10000（{@code Rating.scoreBps} 与 {@code Course.creditBps}）都是这么来的，
 * 而且都在**可选格**上——第三刀按契约 required 走分母，压根不访问它们，所以当时只能靠手抓。
 */

/**
 * {@code V2Wire} 里每一枚折算方法实际乘了多少（{@code movePointRight(k)} ⇒ 10^k）。
 *
 * <p>取**方法体**而不是注释：{@code stripComments} 先过一遍，否则 javadoc 里那句
 * "倍数写岔过一次（×10000 那条…）"会被读成这一枚方法就是 ×10000——历史上确实岔过，
 * 但判据要问的是现在。认不出倍数的方法（{@code tenant} 那类只做字符串化）记 null，
 * 由调用方退回"判不了"，绝不当成一致。
 */
function wireScaleMethods(problems) {
  const out = new Map()
  if (!existsSync(WIRE_FILE)) {
    fail(problems, 'SCALE_WIRE_FILE_MISSING', `折算的单一出处读不到：${relative(REPO, WIRE_FILE)}`)
    return out
  }
  const source = stripComments(readFileSync(WIRE_FILE, 'utf8'))
  for (const match of source.matchAll(/\bstatic\s+[\w<>,.[\]?\s]+?\s(\w+)\s*\(([^)]*)\)\s*\{/g)) {
    const brace = match.index + match[0].length - 1
    const end = endOfBalanced(source, brace)
    if (end < 0) continue
    const body = source.slice(brace + 1, end)
    const move = MOVE_POINT.exec(body)
    let multiplier = null
    let moveText = ''
    if (move) {
      const digits = Number(move[2])
      multiplier = move[1] === 'Right' ? 10 ** digits : 10 ** -digits
      moveText = move[0]
    }
    out.set(match[1], { multiplier, moveText, body: body.replace(/\s+/g, ' ').trim().slice(0, 120) })
  }
  return out
}

/** 管理端页面里"除回可读值"的那些格：`格名 → [{文件, 除数}]`（同名格可能出现在多个页面）。 */
function collectPageDivisors(problems) {
  const out = new Map()
  const adminRoot = CLIENT_ROOTS[0]
  const files = walk(adminRoot, (name) => name.endsWith('.vue'))
  for (const file of files) {
    const source = readFileSync(file, 'utf8')
    for (const match of source.matchAll(PAGE_DIVIDE)) {
      const list = out.get(match[1]) ?? []
      list.push({ file: relative(REPO, file).split(sep).join('/'), divisor: Number(match[2]) })
      out.set(match[1], list)
    }
  }
  if (out.size === 0) {
    fail(problems, 'SCALE_PAGE_SCAN_EMPTY',
      `管理端页面里一枚 formatBps(格, 除数) 都没读到（扫了 ${files.length} 份 .vue）：`
      + '要么页面改了写法、要么 PAGE_DIVIDE 这个量具塌了——两种都会让"除数与契约一致"这句变成空话')
  }
  return out
}

/**
 * 本文件里声明的、**声明体自己写着可能返回 null** 的静态 helper 名。
 *
 * <p>判据只朝一个方向用：认出一枚 helper 可空，就把"必发格从它取值"判红；认不出（方法在别的模块、
 * 或体里没有 null 字样）一律退回"判不了"的提示，绝不当成"这一格必然到场"——声明体不含 null
 * 并不等于不返回 null（`return row.createdAt();` 就是反例），所以这一枚量具只对红负责，不对绿负责。
 */
function nullableHelpersInFile(source) {
  const names = new Set()
  for (const match of source.matchAll(/\bstatic\s+(?:final\s+)?[\w.]+(?:<[^;{]*?>)?\s+(\w+)\s*\([^;{]*\)\s*\{/g)) {
    const open = source.indexOf('{', match.index + match[0].length - 1)
    const close = endOfBalanced(source, open)
    if (close < 0) continue // 读不出体就算认不出，不猜
    const body = source.slice(open, close)
    if (/\breturn\b[^;]*\bnull\b/.test(body) || /\?\s*null\s*:/.test(body)) names.add(match[1])
  }
  return names
}

/**
 * Java 发射面（H 段第二刀的两个视图，同一次扫描产出）：
 *
 *   {@code shapes} —— rest/admin 下每条 record 声明的**分量名集合**。形状的身份是 `(文件, 记录名)`，
 *     不能只按名字：ActionReceipt / AnnouncementView / RatingView / FeedbackView 各在两个控制器里
 *     重名而形状不同，只按名字 join 会把 A 文件的构造点算到 B 文件头上（探针 II 实测）。
 *   {@code sites}  —— 每一处 {@code new R(...)} 的实参区间里过了哪几枚闸、用的哪个出口。
 *     内层构造表达式的区间<b>要扣掉</b>：外层 span 天然包含内层，不扣的话内层那一次的闸调用
 *     会被算到外层头上，正是一个"看着判了其实没判"的假绿形状。
 *   {@code nullableHelpers} —— 每份文件里"声明体自承可空"的静态 helper 名（第三刀的按名认法的补集）。
 *
 * 为什么只认"长在构造表达式实参里的闸"：探针实测（w1-probe-75c）rest/admin 下每一枚闸键今天都在
 * 某一处 {@code new R(} 的实参区间里，所以这个口径不会误伤现有写法；反过来，先算好值再传进来的写法
 * 会被判成"没接线"——门禁无法证明那枚值真进了这一次构造，把闸调用写在实参里既是最省的写法也是可判的写法。
 */
function collectAdminEmissionFaces(problems) {
  const shapes = []
  const sites = []
  const nullableHelpers = new Map()
  const sources = new Map()
  for (const file of walkJava(ADMIN_REST_DIR)) {
    const label = relative(REPO, file).split(sep).join('/').replace(/^server-v2\/feige-web\/src\/main\/java\/com\/feige\/v2\/web\/rest\/admin\//, '')
    const source = stripComments(readFileSync(file, 'utf8'))
    nullableHelpers.set(label, nullableHelpersInFile(source))
    for (const match of source.matchAll(/\brecord\s+([A-Z]\w*)\s*(?:<[^>]*>)?\s*\(/g)) {
      const components = recordComponents(source.slice(match.index, match.index + 4000))
      if (!components) {
        fail(problems, 'EMIT_SHAPE_UNPARSEABLE',
          `${label} 里的 record ${match[1]} 的分量表读不出来（括号配不上或超出读取窗口）：`
          + '这一格承载不了任何对账，读不出来判红而不是跳过')
        continue
      }
      shapes.push({
        file: label,
        record: match[1],
        components,
        names: new Set(components.map((component) => component.name)),
      })
    }
    const spans = []
    for (const match of source.matchAll(/\bnew\s+([A-Z]\w*)\s*\(/g)) {
      const open = match.index + match[0].length - 1
      const close = endOfBalanced(source, open)
      if (close < 0) {
        fail(problems, 'EMIT_SHAPE_UNPARSEABLE',
          `${label} 里的 new ${match[1]}( 括号配不上：这一处发射的实参区间读不出来，不能当作已过闸`)
        continue
      }
      spans.push({ record: match[1], open, close })
    }
    for (const span of spans) {
      const nested = spans.filter((other) => other !== span
        && other.open >= span.open && other.close <= span.close)
      const gates = new Map()
      const gateText = source.slice(span.open, span.close)
      for (const gate of gateText.matchAll(/\b(requireEmitted|requirePresent|emitOrOmit)\(\s*"([^"]+)"/g)) {
        const at = span.open + gate.index
        if (nested.some((other) => at >= other.open && at < other.close)) continue
        gates.set(gate[2], gate[1] === 'requireEmitted' ? 'require'
          : gate[1] === 'requirePresent' ? 'present' : 'omit')
      }
      // 实参按顶层逗号切，与 record 分量表**同序**——第三刀要问的就是"这一格的槽位上写的是什么"
      sites.push({
        file: label,
        record: span.record,
        at: span.open,
        gates,
        args: splitTopLevel(gateText.slice(1, gateText.length - 1)),
      })
    }
    sources.set(label, source)
  }
  const byCell = new Map()
  for (const site of sites) {
    for (const [cell, mode] of site.gates) {
      if (!byCell.has(cell)) byCell.set(cell, new Map())
      const modes = byCell.get(cell)
      if (!modes.has(mode)) modes.set(mode, [])
      modes.get(mode).push(`${site.file}#${site.record}`)
    }
  }
  return { shapes, sites, byCell, nullableHelpers, sources }
}

/**
 * 槽位上是一枚裸标识符时，回看它在同一文件里<b>最近一次</b>的声明赋值，取右侧表达式。
 *
 * <p>这一支是给第三刀补躲法的：把 {@code field(row, "x")} 提成一句
 * {@code Long x = value == null ? null : ...;} 再传裸名字，槽位本身看着人畜无害，
 * 实测这一格就是这么把 {@code Rating.scoreBps} 的可空读法藏过去的（§76）。
 * 找不到赋值（形参、字段、跨方法作用域）就返回 null——照旧退回"判不了"的提示，不作数。
 */
function nearestAssignment(faces, file, beforeIndex, identifier) {
  const source = faces.sources.get(file)
  if (!source || !/^[a-z_$][\w$]*$/.test(identifier)) return null
  let found = null
  const pattern = new RegExp(
    '\\b[A-Za-z_$][\\w.$]*(?:<[^;=]*?>)?(?:\\[\\])?\\s+' + identifier + '\\s*=\\s*([^;]{1,400});', 'g')
  for (const match of source.matchAll(pattern)) {
    if (match.index < beforeIndex) found = match[1].trim()
    else break
  }
  return found
}

/** 一个 Java 形状是否承载这张契约行：分量集是行属性集的**子集**，且含其中至少一枚枚举行号。 */
function carriersOfRow(shapes, row) {
  return shapes.filter((shape) => [...shape.names].every((c) => row.props.has(c))
    && [...shape.names].some((c) => row.enums.has(c)))
}

function checkAdminEmittedDomains(doc, backendReady) {
  const problems = []
  if (!backendReady) {
    return { skipped: true, problems, cells: 0, reason: '后端 C 侧本轮 SKIP（feige-web 下没有 @*Mapping 处理器），出参面对账无从谈起' }
  }
  const { cells, rows } = collectContractEmissionCells(doc, problems)
  if (cells.size === 0) {
    fail(problems, 'EMIT_CELLS_EMPTY',
      '从契约里一枚管理端枚举格都没派生出来：分母塌了，这一段从此对任何路由空转')
    return { skipped: true, problems, cells: 0, reason: '契约侧分母为 0（见 EMIT_CELLS_EMPTY），H 段不判分' }
  }
  const registry = collectEmissionRegistry(problems)
  if (!registry) {
    return {
      skipped: true, problems, cells: cells.size,
      reason: '出参登记表读不出来（见 EMIT_REGISTRY_*），H 段不判分',
    }
  }
  const faces = collectAdminEmissionFaces(problems)
  const sites = faces.byCell
  const gaps = collectCapabilityGaps(problems)
  const fieldGaps = new Set(
    gaps ? [...gaps.entries()].filter(([, kind]) => kind === 'field').map(([key]) => key) : [])

  let gated = 0
  let declaredAbsent = 0
  /** 第一刀判成"登记不发"的格留给第二刀用：视图形状里若已经装了它，那条登记就是死的。 */
  const gapCells = new Map()
  const table = []
  for (const [cell, info] of [...cells.entries()].sort()) {
    const prop = cell.slice(cell.indexOf('.') + 1)
    // "这一格根本不发"这条退路只对**可选格**开：契约把某一格写进 required，就等于承诺它必到，
    // 拿一条 field 登记去按住它，等于让登记表推翻契约。
    // 这一条本来不是"严格一点"那么好讲——首轮实测撞出来的是一枚假红：
    // 既有的 POST /admin/feedback#state 登记说的是**请求体**那枚 state（结单原因不进事实），
    // 而 H 按"路由 + 属性名"去配，把它读成了响应行 Feedback 的 state 一格不发。
    // 坐标同名而两侧语义不同，只有"必发格不许登记成不发"这条规矩能把它稳稳切开。
    const gapKey = info.required ? undefined
      : [...info.routes].map((route) => `${route}#${prop}`).find((key) => fieldGaps.has(key))
    const entry = registry.get(cell)
    const modes = sites.get(cell)
    let verdict
    if (entry) {
      if (!modes || modes.size === 0) {
        fail(problems, 'EMIT_CELL_NO_CALLSITE',
          `${cell} 登记了值域（常量 ${entry.constant}）但 rest/admin 下没有任何调用点：闸门是空的，值仍原样出去`)
        verdict = '登记未接线'
      } else {
        const expected = info.required ? 'require' : 'omit'
        const wrong = [...modes.keys()].filter((mode) => mode !== expected)
        if (wrong.length > 0) {
          fail(problems, 'EMIT_MODE_WRONG',
            `${cell} 在契约里${info.required ? '是必发格，只能过 requireEmitted' : '是可选格，只能走 emitOrOmit'}，`
            + `实际用了 ${wrong.join(' + ')}（在册出口：${[...modes.keys()].join(' + ')}）——`
            + '必发格省略等于替管理员抹掉一列，可选格报错等于让一行脏数据打死整页')
        }
        if (entry.unresolved) {
          fail(problems, 'EMIT_CONST_UNRESOLVED',
            `${cell} 指向的常量 ${entry.constant} 在本文件里读不出定义：登记悬空，值域无从比对`)
        } else if (entry.values && entry.values.join('|') !== info.values.join('|')) {
          fail(problems, 'EMIT_DOMAIN_DRIFT',
            `${cell} 的值域与契约 ${info.enumName} 不一致（顺序也是契约的一部分）\n`
            + `        契约：${info.values.join(', ')}\n        登记：${entry.values.join(', ')}`)
        }
        if (wrong.length === 0) {
          gated += 1
          verdict = info.required ? '必发·过闸' : '可选·过闸'
        } else verdict = '出口模式不符'
        if (gapKey) {
          fail(problems, 'EMIT_GAP_STALE',
            `能力登记表还按 ${gapKey} 说"这一格不发"，但服务端已经有调用点在发它：登记该删——`
            + '留着它，将来这一格真出问题时会先被读成"已登记的缺口"')
        }
      }
    } else if (gapKey) {
      declaredAbsent += 1
      verdict = `登记不发（${gapKey}）`
      gapCells.set(cell, gapKey)
      if (sites.has(cell)) {
        fail(problems, 'EMIT_GAP_CALLSITE_CONFLICT',
          `${cell} 登记为"不发"，却又在 rest/admin 里有 ${[...sites.get(cell).keys()].join(' + ')} 调用点：两侧各说一遍`)
      }
    } else {
      fail(problems, 'EMIT_CELL_UNREGISTERED',
        `契约声明的出参枚举格 ${cell}（${info.enumName}，${[...info.routes].sort().join(', ')}）既没有登记值域，`
        + (info.required
          ? '也没有登记"这一格不发"——而它在契约里是必发格：要么接进出参闸，要么把这一格从 required 里拿掉再登记'
          : '也没有登记"这一格不发"：这一格发什么都不判，页面收到契约外的值只会渲染成空白'))
      verdict = '未登记'
    }
    table.push({ cell, verdict, required: info.required, routes: [...info.routes].sort().join(', ') })
  }

  // 数组子行（properties.<p>.items.$ref）里已登记的出参格：门禁**不递归**数组子行（项目既定口径，
  // 见 V2AdminErrandRiderController 证件行上"门禁的契约枚举格扫描不递归进 documents[]"那段注释），
  // 于是这些坐标在契约侧看得见、在 H 的分母里看不见。它们不是"通过"，是显式登记的盲区：
  // 逐条写清是哪一枚、为什么看不见、值被什么约束住。
  const ARRAY_INNER_BLIND = new Map([
    ['AdminArbitrationCase.state',
      'AdminOrderDetail.arbitrations[] 的元素状态（数组子行）；调用点已过 requireEmitted，'
      + '值域 = ArbitrationCase.State，只是契约格不进门禁分母'],
    ['AdminArbitrationCase.ruling',
      'AdminOrderDetail.arbitrations[] 的元素结论（数组子行）；同上，值域 = ArbitrationCase.Ruling'],
    ['AdminSecondhandCompletionGroup.deliveryMode',
      'AdminSecondhandCompletions.groups[] 的元素交付方式，requireEmitted 校验，由 AdminStateContractVocabularyTest 对账'],
    ['AdminSecondhandCompletionGroup.paymentChannel',
      'AdminSecondhandCompletions.groups[] 的元素到账渠道，requireEmitted 校验，由 AdminStateContractVocabularyTest 对账'],
  ])
  const arrayInnerBlind = []
  for (const cell of registry.keys()) {
    if (!cells.has(cell)) {
      if (ARRAY_INNER_BLIND.has(cell)) {
        arrayInnerBlind.push({ cell, note: ARRAY_INNER_BLIND.get(cell) })
        continue
      }
      fail(problems, 'EMIT_CELL_STALE',
        `出参登记表里的 ${cell} 在契约里已经不是管理端响应的枚举格了：改名/删格都要同步登记（留着它，`
        + '闸门会继续为一个不存在的坐标判值域，而真那一格仍然没人管）')
    }
  }
  for (const key of ARRAY_INNER_BLIND.keys()) {
    if (cells.has(key)) fail(problems, 'STALE_ALLOWLIST', `${key} 已经进了 H 的分母，请从 ARRAY_INNER_BLIND 里删掉`)
  }
  // 调用点上的键必须登记过：没登记的键在**运行时**是 domainOfEmitted 直接 500（fail-closed），
  // 但门禁这一侧看不见的话，一次拼写错误就能带着"全绿"上线，然后在第一次真打到那一页时炸。
  // 这一条与 EMIT_CELL_STALE 是一对：那边管"登记了没人发"，这边管"发了没登记"。
  //
  // 到场闸（requirePresent）不在这一对里：它判的是"值到没到"，没有值域可登记，登记表天然不认识它，
  // 拿登记表去卡它等于每接一处就多一枚假红。它自己的纪律在反半格（PRESENT_CELL_NOT_REQUIRED）：
  // 键必须真是契约 required 里的格，否则就是在给一枚合法缺席的格出 500。
  for (const [cell, modes] of sites) {
    const domain = [...modes.keys()].filter((mode) => mode !== 'present')
    if (domain.length === 0 || registry.has(cell)) continue
    fail(problems, 'EMIT_CALLSITE_UNREGISTERED',
      `rest/admin 里有调用点按 "${cell}" 过${domain.join('+')}闸，但出参登记表里没有这一格：运行时它必然 500（闸门只认识登记过的格），`
      + `而门禁全绿——键拼错了。登记在册的键：${[...registry.keys()].sort().join(', ')}`)
  }

  // ---- H 的第二刀：**每一处发射**都要过闸，而不是"这一格有人在某处过闸"
  // 第一刀把调用点读成"这一格有没有键"，于是同一枚格在第二个视图形状里漏接不会红：
  // 一处接闸 + 一处裸发 = 全绿（§74.7 登记的正是这一格）。要闭上它，得把契约行反查到 Java 形状上
  // （子集关系，理由见 collectAdminEmissionFaces 的注释），再逐处 new R(...) 的实参区间查这一枚键。
  const shapeLabel = (shape) => `${shape.file}#${shape.record}`
  const siteRead = new Map()
  const gapShapeNotes = []
  for (const [rowName, row] of [...rows.entries()].sort()) {
    const enumProps = [...row.enums].filter((prop) => cells.has(`${rowName}.${prop}`))
    if (!enumProps.length) continue
    const carriers = carriersOfRow(faces.shapes, row)
    if (!carriers.length) {
      fail(problems, 'EMIT_ROW_NO_SHAPE',
        `契约行 ${rowName} 声明了 ${enumProps.length} 枚枚举格（${enumProps.join(', ')}，${[...row.routes].join(', ')}），`
        + '而 rest/admin 下没有任何 record 的分量集是它的子集：这一行的发射点定位不了，'
        + '逐构造点的判据在它上面空转——视图换了形状（改名、换封装、改成 Map）就要把这里对上')
      continue
    }
    for (const shape of carriers) {
      const also = [...rows.keys()].filter((other) => other !== rowName
        && carriersOfRow([shape], rows.get(other)).length > 0)
      if (also.length > 0) {
        fail(problems, 'EMIT_SHAPE_AMBIGUOUS',
          `${shapeLabel(shape)} 的分量集同时是 ${rowName} 与 ${also.join(', ')} 的发射形状：`
        + '一枚形状服务两张行时，"这一处发射的是哪一格的值"没有答案，逐点判据只能空转。'
        + '让两侧的形状差一格（或在契约侧改属性名）再来对账——按名字猜不算对账')
        continue
      }
      for (const prop of enumProps.filter((p) => shape.names.has(p))) {
        const cell = `${rowName}.${prop}`
        // 登记为"不发"的格：视图形状里装了它，说明那条登记要么该删要么这一格在裸发。
        // 但分量在场不等于值到场（non_null 序列化下 null 就省略），这里比不了 ⇒ 提示而不是红。
        if (gapCells.has(cell)) {
          gapShapeNotes.push(`${cell} 登记不发（${gapCells.get(cell)}），而发射形状 ${shapeLabel(shape)} 里有这一枚分量：确认它是恒 null 还是该接闸`)
          continue
        }
        if (!registry.has(cell)) continue // 未登记的格由 EMIT_CELL_UNREGISTERED 点名，这里不重复
        const cur = siteRead.get(cell) ?? { total: 0, missing: [] }
        for (const site of faces.sites) {
          if (site.file !== shape.file || site.record !== shape.record) continue
          cur.total += 1
          if (!site.gates.has(cell)) cur.missing.push(shapeLabel(shape))
        }
        siteRead.set(cell, cur)
      }
    }
  }
  let siteTotal = 0
  let siteMissing = 0
  for (const [cell, read] of [...siteRead.entries()].sort()) {
    siteTotal += read.total
    siteMissing += read.missing.length
    if (read.missing.length > 0) {
      fail(problems, 'EMIT_SITE_NO_GATE',
        `${cell} 有 ${read.missing.length}/${read.total} 处发射没有过闸（${[...new Set(read.missing)].join(', ')}）：`
        + '同一枚格在别处接了闸不等于这一处也接了——值从这一处原样出去，页面按契约枚举建的标签表只会把它渲染成空白')
    } else if (read.total === 0) {
      fail(problems, 'EMIT_GATE_NOT_ON_SHAPE',
        `${cell} 登记了值域、也有闸调用，但没有一处落在这一行的发射形状上（候选形状：`
        + `${carriersOfRow(faces.shapes, rows.get(cell.slice(0, cell.indexOf('.')))).map(shapeLabel).join(', ')}）：`
        + '闸门没长在这一行的构造点上，值仍原样出去')
    }
  }
  for (const t of table) {
    const read = siteRead.get(t.cell)
    t.sites = read ? `${read.total - read.missing.length}/${read.total}` : '—'
  }

  // ---- H 的第三刀：契约 required 的**每一格**都要有值到场，不只是枚举那几格
  // §75 修掉的那枚缺陷（author 半空）的形状是"必发格发了 null ⇒ non_null 把整键省掉"，与值域无关，
  // 只判枚举行的 H 对它全看不见。这一刀问的是发射点自己：那一格的槽位上，写的可是一句"这里可能没有值"。
  let presentGated = 0
  let presentTyped = 0
  let presentBare = 0
  let presentOpaque = 0
  let presentUnlocated = 0
  let presentViaNullableHelper = 0
  const presentNotes = []
  // 肯定性断言：按声明体认可空的那一枚量具今天必须至少认出helper，否则"少了几枚提示"这种
  // 退化没人看得见——正则一坏，判不了的面就悄悄变成"看起来没问题"，那正是量具最危险的失效形状。
  const helperNames = [...new Set([...faces.nullableHelpers.values()].flatMap((set) => [...set]))].sort()
  if (helperNames.length === 0) {
    fail(problems, 'PRESENT_HELPER_SCAN_EMPTY',
      'rest/admin 下一枚"声明体自承可空"的静态 helper 都没认出来：要么真的没有（那 field/instant 那批读法'
      + '是怎么写的？），要么 nullableHelpersInFile 的解析塌了——两种都必须先看一眼，不能当作通过')
  }
  for (const [rowName, row] of [...rows.entries()].sort()) {
    for (const prop of [...row.req].filter((p) => !row.enums.has(p)).sort()) {
      const cell = `${rowName}.${prop}`
      let sitesJudged = 0
      const carriers = faces.shapes.filter((shape) => [...shape.names].every((c) => row.props.has(c))
        && shape.names.has(prop))
      for (const shape of carriers) {
        const slot = shape.components.findIndex((c) => c.name === prop)
        const primitive = shape.components[slot]?.primitive === true
        for (const site of faces.sites) {
          if (site.file !== shape.file || site.record !== shape.record) continue
          sitesJudged += 1
          if (site.gates.get(cell) === 'present' || site.gates.get(cell) === 'require') { presentGated += 1; continue }
          if (primitive) { presentTyped += 1; continue } // 原生类型按定义不可能发 null
          if (slot < 0 || site.args.length !== shape.components.length) {
            presentOpaque += 1
            presentNotes.push(`${cell} ⇄ ${shapeLabel(shape)} 槽位对不上（实参 ${site.args.length} 个 / 分量 ${shape.components.length} 个）：判不了，既不算通过也不算红`)
            continue
          }
          const expr = site.args[slot]
          // 裸标识符先回看它的赋值右侧：可空的读法提成一行局部变量，槽位上就只剩一个名字（§76 实测）
          const hoisted = nearestAssignment(faces, shape.file, site.at, expr)
          const judged = hoisted ?? expr
          const viaHelper = [...(faces.nullableHelpers.get(shape.file) ?? [])]
            .filter((name) => new RegExp(`\\b${name}\\s*\\(`).test(judged))
          if (NULLABLE_READ.test(judged) || viaHelper.length > 0) {
            presentBare += 1
            presentViaNullableHelper += viaHelper.length
            fail(problems, 'PRESENT_SITE_NULLABLE',
              `${cell} 在契约里是必发格，而 ${shapeLabel(shape)} 第 ${slot + 1} 槽写的是自承可空的读法 `
              + `"${expr}"${hoisted ? `（它的赋值右侧是 "${hoisted.slice(0, 80)}"）` : ''}`
              + (viaHelper.length ? `（其中的 ${viaHelper.join(' / ')} 声明体自己写着可能返回 null）` : '') + '：'
              + '值没到场时 non_null 会把这一整键省掉，响应体自己就违约（§75 那枚 author:{authorId} 空壳就是这么被真库 IT 抓出来的）。'
              + '两条出路选一条：列本就 NOT NULL ⇒ 接 requirePresent（读到 null 是读模型在说谎）；'
              + '列本来可为 NULL ⇒ 把这一格从契约 required 里拿掉（别替没发生过的事出值）')
          } else {
            presentOpaque += 1
            presentNotes.push(`${cell} 的槽位是 "${expr.slice(0, 60)}"`
              + (hoisted ? `（赋值右侧 "${judged.slice(0, 60)}"）` : '')
              + `（${shapeLabel(shape)}）：这一格到场与否本刀判不了，不计入通过`)
          }
        }
      }
      // 定位不到发射链的必发格：这一刀在它上面一行都没跑。不判红（形状归属要靠猜就等于假绿），
      // 但必须把枚数打印出来——否则"判不了 56 处"这句话会被读成"62 枚都判过了"。
      if (sitesJudged === 0) {
        presentUnlocated += 1
        presentNotes.push(`${cell} 定位不到任何构造点（载体形状 ${carriers.length} 条）：这一枚必发格今天没人判`)
      }
    }
  }
  // 反向半格：requirePresent 的键必须是契约真说了 required 的格。给一枚本来可为 NULL 的格接上到场闸，
  // 等于要求服务端替一条没发生过的事出值——§76 那两格（Announcement.publishedAt、
  // AdminContentRecord.submittedAt）正是这条判据要挡住的方向。
  for (const [cell, modes] of sites.entries()) {
    if (!modes.has('present')) continue
    const dot = cell.indexOf('.')
    const row = rows.get(cell.slice(0, dot))
    if (!row || !row.req.has(cell.slice(dot + 1))) {
      fail(problems, 'PRESENT_CELL_NOT_REQUIRED',
        `rest/admin 里按 requirePresent("${cell}") 判到场，但契约里这一格不在 required 清单中（行在册吗：`
        + `${row ? '在册，那一格是可选的' : '这一张行根本不在管理端响应里'}）：必发是契约说的，不是服务端自己挑的——`
        + '给可选格判到场，等于把"这一格可以没有"这句话收回')
    }
  }

  // ---- H 的第四刀：折算口径三向对账（契约 description 的 ×N ⇄ 发射槽位 ⇄ V2Wire 方法体 ⇄ 页面除数）
  // 值域闸只问"这一格越界没有"，不问"服务端乘的是不是一千、页面除的又是一千还是一万"。§76 那两枚 ×10000
  // 正是从这一缝里漏出去的，而且都落在**可选格**上——第三刀按契约 required 走分母，根本不访问它们。
  const wire = wireScaleMethods(problems)
  const pageDivisors = collectPageDivisors(problems)
  // 页面上"除回可读值"一共认出了几处、其中比上契约的几处——两个数一起打，只报后者会把
  // "量具认不出"读成"没有这种东西"（本轮实测：正则收窄时三处只认一处，比上的那 1 处照样过哨兵）
  const scalePageHits = [...pageDivisors.values()].reduce((sum, list) => sum + list.length, 0)
  let scaleJudged = 0
  let scalePageJudged = 0
  let scaleInline = 0
  let scaleUndeclared = 0
  const scaleNotes = []
  for (const [rowName, row] of [...rows.entries()].sort()) {
    scaleUndeclared += (row.scaledBy?.size ?? 0)
    for (const [prop, declared] of [...(row.scales ?? new Map()).entries()].sort()) {
      const cell = `${rowName}.${prop}`
      let compared = 0
      for (const shape of faces.shapes.filter((s) => [...s.names].every((c) => row.props.has(c)) && s.names.has(prop))) {
        const slot = shape.components.findIndex((c) => c.name === prop)
        for (const site of faces.sites) {
          if (site.file !== shape.file || site.record !== shape.record) continue
          if (slot < 0 || site.args.length !== shape.components.length) continue
          const expr = site.args[slot]
          const hoisted = nearestAssignment(faces, shape.file, site.at, expr)
          const judged = hoisted ?? expr
          const viaWire = VIA_WIRE.exec(judged)
          if (!viaWire) {
            if (MOVE_POINT.test(judged)) {
              scaleInline += 1
              fail(problems, 'SCALE_INLINE_CONVERSION',
                `${cell} 在 ${shapeLabel(shape)} 的槽位上自己写着折算算术 "${judged.slice(0, 90)}"：`
                + '折算必须收进 V2Wire 的单一出处——同一枚契约格在两条路上各乘一次时，值域闸只看得见'
                + '"越界没有"，看不见"两处同不同"（§76 的 ×10000 就是这个形状：列表乘一万、详情乘一千）')
            } else {
              scaleNotes.push(`${cell} 的槽位是 "${expr.slice(0, 60)}"`
                + (hoisted ? `（赋值右侧 "${judged.slice(0, 60)}"）` : '')
                + `（${shapeLabel(shape)}）：既没认出 V2Wire 折算也不含 movePoint*，这一格本刀判不了，不计入通过`)
            }
            continue
          }
          const method = wire.get(viaWire[1])
          if (!method) {
            fail(problems, 'SCALE_WIRE_METHOD_UNREADABLE',
              `${cell} 由 V2Wire.${viaWire[1]}() 供值，但 V2Wire.java 里读不出那一枚方法的体：`
              + '代码编得过而量具读不动，就是量具坏了（不是这一格没问题）')
            continue
          }
          if (method.multiplier === null) {
            scaleNotes.push(`${cell} 由 V2Wire.${viaWire[1]}() 供值，而那个方法体里没有 movePoint*（原样透传）：`
              + `契约声明的是 ×${declared} ⇒ 判不了，不计入通过`)
            continue
          }
          compared += 1
          if (method.multiplier === declared) {
            scaleJudged += 1
            continue
          }
          fail(problems, 'SCALE_MULTIPLIER_MISMATCH',
            `${cell} 契约 description 声明 ×${declared}，而 V2Wire.${viaWire[1]}() 实际是 ${method.moveText}`
            + `（= ${method.multiplier}；体：${method.body}）：上线口径与契约不符——`
            + `页面按 ×${declared} 除回去会把值读偏 ${method.multiplier / declared} 倍`
            + '（§76 那枚 4.5 星发成 45000 就是这条，只是当时没人判得出来）')
        }
      }
      if (compared === 0) {
        scaleNotes.push(`${cell} 没定位到任何"由 V2Wire 折算并比对成功"的发射点（载体形状 `
          + `${faces.shapes.filter((s) => s.names.has(prop)).length} 条）：这一枚折算格今天没人判`)
      }
      // 页面那一侧：除数与契约不符时，用户在页面上看到的数就是偏的，而后端一切读数全对。
      for (const hit of pageDivisors.get(prop) ?? []) {
        scalePageJudged += 1
        if (hit.divisor !== declared) {
          fail(problems, 'SCALE_PAGE_MISMATCH',
            `${cell} 契约声明 ×${declared}，而 ${hit.file} 里 formatBps(…, ${hit.divisor}) 除的是 ${hit.divisor}：`
            + `页面把这一格读成 ${(declared / hit.divisor).toFixed(4)} 倍的样子——`
            + '服务端与契约都对了也没用，这一格在页面上仍然是错的')
        }
      }
    }
  }
  // 页面上除了一枚契约没声明倍率的格：不判红（"契约没写"不等于"页面写错"），但必须数出来——
  // 否则"页面除数全部一致"这句话只对已经声明的那两格成立，读者会以为整面都判过了。
  const declaredProps = new Set([...rows.values()].flatMap((r) => [...(r.scales ?? new Map()).keys()]))
  for (const [prop, hits] of [...pageDivisors.entries()].sort()) {
    if (declaredProps.has(prop)) continue
    scaleNotes.push(`页面用 formatBps(<${prop}>, ${[...new Set(hits.map((h) => h.divisor))].join('/')}) 除这一格，`
      + `而契约的 description 没写 ×N（${hits.map((h) => h.file).join(' / ')}）：本刀判不了，不计入通过`)
  }
  // 量具的量具：这一刀必须至少真比过服务端与页面各一枚，否则"0 项红"只是扫描塌了。
  if (scaleJudged === 0) {
    fail(problems, 'SCALE_CUT_INERT',
      `服务端一侧一枚折算都没比对成功（认出 V2Wire 方法 ${wire.size} 枚、契约声明倍率的格 0 枚对上）：`
      + '不是"口径都一致"，是判据没跑起来——先查 DECLARED_SCALE / VIA_WIRE / nearestAssignment')
  }
  if (scalePageJudged === 0) {
    fail(problems, 'SCALE_CUT_INERT',
      `页面一侧一枚除数都没比对成功（读到 formatBps 的格 ${pageDivisors.size} 枚、其中契约声明过倍率 0 枚）：`
      + '同上，这句"0 项红"不作数')
  }

  return {
    skipped: false, reason: '', problems,
    cells: cells.size, gated, declaredAbsent, registered: registry.size,
    callSites: sites.size, fieldGaps: fieldGaps.size,
    rows: rows.size, shapes: faces.shapes.length, siteTotal, siteMissing,
    gapShapeNotes, arrayInnerBlind,
    presentGated, presentTyped, presentBare, presentOpaque, presentUnlocated, presentNotes,
    presentViaNullableHelper, nullableHelpers: helperNames,
    scaleJudged, scalePageJudged, scalePageHits, scaleInline, scaleUndeclared, scaleNotes,
    table,
  }
}

function walkJava(dir) {
  if (!existsSync(dir)) return []
  const out = []
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const full = join(dir, entry.name)
    if (entry.isDirectory()) out.push(...walkJava(full))
    else if (entry.name.endsWith('.java')) out.push(full)
  }
  return out
}

function rel(target) {
  return relative(REPO, target).split(sep).join('/')
}

/**
 * 交付层源集（C/D/E 三段的输入）。**空输入必须自带身份**：
 * 三段只拿"扫到什么"去比对，拿不到"该扫到什么"，所以根目录一旦为空，
 * 它们的输出与"全部一致"完全同形 —— 这就是 VC-160 的假绿通道。
 * status: OK=有源可读 | SKIP=根为空（是否判失败由 main 结合 B 侧结论决定）
 */
function inspectShapeRoot() {
  if (!existsSync(SHAPE_ROOT)) {
    const strays = strayMappingFiles()
    return {
      status: 'SKIP',
      files: 0,
      reason: strays > 0
        ? `${rel(SHAPE_ROOT)} 不存在，但扫描根之外有 ${strays} 个带 @*Mapping 的 Java 文件 ⇒ 交付层包路径漂移，C/D/E 三段本轮零对账`
        : `${rel(SHAPE_ROOT)} 不存在，C/D/E 三段本轮零对账`,
    }
  }
  const files = walkJava(SHAPE_ROOT)
  if (files.length === 0) {
    return { status: 'SKIP', files: 0, reason: `${rel(SHAPE_ROOT)} 存在但一个 .java 都没有，C/D/E 三段本轮零对账` }
  }
  return { status: 'OK', files: files.length, paths: files, reason: `${files.length} 个 Java 文件` }
}

/** 扫描根之外仍带 @*Mapping 的文件数：非 0 即说明"目录搬家"而非"没实现"。 */
function strayMappingFiles() {
  if (!existsSync(BACKEND_ROOT)) return 0
  return walkJava(BACKEND_ROOT).filter((file) => {
    const inside = relative(SHAPE_ROOT, file)
    if (inside && !inside.startsWith('..') && !isAbsolute(inside)) return false
    return new RegExp(SPRING_MAPPING).test(readFileSync(file, 'utf8'))
  }).length
}

/**
 * --selftest（2026-09-21 补；此前该旗标不被解析，带不带输出逐字节相同 = 空旗标，登记于 X-15②）。
 *
 * 本门禁的路由对账全靠**手写的解析器**（stripComments / templateToPath / extractPathTables /
 * extractConstPaths / resolvePathExpression / extractClientCalls / mappingValueAt / joinPaths），
 * 这类代码改一个字符就静默不匹配 —— 而它一旦不匹配，门禁会从"报红"退化成"看不到断链"（假绿）。
 * 所以自证的重点不是"能不能跑"，而是**每条规则在坏样本上确实报红、在正例上确实不报**。
 *
 * 做法：不引入任何环境变量开关（那等于给门禁开后门），而是走 collectClientSide /
 * collectBackendSide 的参数注入，夹具落在系统 Temp、跑完删。
 * 未覆盖：main() 里的三条棘轮（CONTRACT_UNCONSUMED / STALE_ALLOWLIST / BACKEND_COVERAGE_REGRESSION、
 * RESPONSE_DRIFT_REGRESSION）与 D/E 请求响应体对账 —— 它们依赖真实契约的规模与登记清单，
 * 要测得先把 loadContract 的 100 操作下限做成可调，那是在给门禁装旁路，本轮刻意不做。
 */
const SELFTEST = process.argv.includes('--selftest')

function selftestOps(list) {
  const m = new Map()
  for (const [method, path] of list) {
    m.set(`${method} ${path}`, { path, method, operationId: `${method.toLowerCase()}_${path}` })
  }
  return m
}

function selftestWrite(root, files) {
  for (const [rel, text] of Object.entries(files)) {
    const p = join(root, rel)
    mkdirSync(dirname(p), { recursive: true })
    writeFileSync(p, text, 'utf8')
  }
}

function runSelftest() {
  let bad = 0
  let total = 0
  const say = (ok, msg, extra) => {
    total += 1
    if (!ok) bad += 1
    console.log(`${ok ? 'OK  ' : 'FAIL'} ${msg}${ok ? '' : (extra ? `  ← 实际：${extra}` : '')}`)
  }
  const rulesOf = (problems) => [...new Set(problems.map((p) => p.rule))].join(',') || '（无）'
  const root = mkdtempSync(join(tmpdir(), 'v2-contract-sync-selftest-'))

  const OPS = [['GET', '/api/v2/things'], ['POST', '/api/v2/things'], ['GET', '/api/v2/things/{id}']]
  const idx = () => contractIndex(selftestOps(OPS))

  const GOOD_CLIENT = `export const list = () => apiClient.get('/api/v2/things')
export const create = () => apiClient.request('POST', '/api/v2/things')
export const one = (id: string) => apiClient.get(\`/api/v2/things/\${id}\`)
`
  const GOOD_JAVA = `package com.feige.v2.web;
@RestController
@RequestMapping("/api/v2")
public class ThingController {
    @GetMapping("/things")
    public String list() { return "x"; }
    @PostMapping("/things")
    public String create() { return "x"; }
    @GetMapping("/things/{id}")
    public String one() { return "x"; }
}
`
  const c = (dir, text) => collectClientSide(idx(), [dir])
  const putClient = (name, text) => {
    const dir = join(root, `client-${name}`)
    selftestWrite(dir, { 'api.ts': text })
    return dir
  }
  const putBackend = (name, text) => {
    const dir = join(root, `backend-${name}`)
    selftestWrite(dir, { 'com/feige/v2/web/ThingController.java': text })
    return dir
  }

  // 1) 正例：三方一致必须 0 问题（否则后面所有"报红"都无从归因）
  const okDir = putClient('aligned', GOOD_CLIENT)
  const okBackend = putBackend('aligned', GOOD_JAVA)
  const okClient = c(okDir, GOOD_CLIENT)
  const okBe = collectBackendSide(idx(), okBackend)
  say(okClient.problems.length === 0, `对照：客户端与契约一致 → 0 问题`, rulesOf(okClient.problems))
  say(okBe.problems.length === 0 && okBe.status === 'OK', `对照：后端与契约一致 → 0 问题且 status=OK`,
      `${rulesOf(okBe.problems)} status=${okBe.status}`)
  // 参数化路径要真的匹配上（模板 → {id} 的归一是这里最容易腐烂的地方）
  say(okClient.used.size === 3, `对照：三条调用全部归到契约操作上（used=${okClient.used.size}/3）`)

  // 2) 前端调了契约里不存在的路径
  const ghost = c(putClient('ghost', `export const g = () => apiClient.get('/api/v2/ghost')\n`))
  say(rulesOf(ghost.problems).includes('CLIENT_UNBOUND'), `破坏：契约外调用 → CLIENT_UNBOUND`, rulesOf(ghost.problems))

  // 3) 方法不匹配（契约该路径只有 GET）
  const wrongVerb = c(putClient('verb', `export const w = () => apiClient.post('/api/v2/things/{id}')\n`))
  say(rulesOf(wrongVerb.problems).includes('CLIENT_METHOD_MISMATCH'),
      `破坏：POST 打在只有 GET 的路径 → CLIENT_METHOD_MISMATCH`, rulesOf(wrongVerb.problems))

  // 4) 解析不回来的调用必须计入 unresolved，而不是"看不见就当通过"
  const dyn = c(putClient('dynamic', `export const d = (base: string) => apiClient.get(base)\n`))
  say(dyn.summary.unresolved === 1 && dyn.summary.calls === 1,
      `破坏不可静态判定 → 计入 unresolved（calls=${dyn.summary.calls} unresolved=${dyn.summary.unresolved}）`)

  // 5) 客户端根目录为空 → 显式 CLIENT_MISSING（fail-closed）
  mkdirSync(join(root, 'client-empty'), { recursive: true })
  const empty = collectClientSide(idx(), [join(root, 'client-empty')])
  say(rulesOf(empty.problems).includes('CLIENT_MISSING'), `破坏：客户端目录为空 → CLIENT_MISSING`, rulesOf(empty.problems))

  // 6) 后端实现了契约里没有的路由
  const undocumented = collectBackendSide(idx(), putBackend('undoc', `package com.feige.v2.web;
@RestController
@RequestMapping("/api/v2")
public class GhostController {
    @GetMapping("/ghost")
    public String g() { return "x"; }
}
`))
  say(rulesOf(undocumented.problems).includes('BACKEND_UNDOCUMENTED'),
      `破坏：后端有而契约未声明 → BACKEND_UNDOCUMENTED`, rulesOf(undocumented.problems))

  // 7) 后端方法不匹配
  const verbMismatch = collectBackendSide(idx(), putBackend('verb', `package com.feige.v2.web;
@RestController
@RequestMapping("/api/v2")
public class DelController {
    @DeleteMapping("/things")
    public String d() { return "x"; }
}
`))
  say(rulesOf(verbMismatch.problems).includes('BACKEND_METHOD_MISMATCH'),
      `破坏：契约只有 GET/POST，后端给 DELETE → BACKEND_METHOD_MISMATCH`, rulesOf(verbMismatch.problems))

  // 8) 非 /api/v2 前缀
  const badPrefix = collectBackendSide(idx(), putBackend('prefix', `package com.feige.v2.web;
@RestController
@RequestMapping("/api/v1")
public class OldController {
    @GetMapping("/things")
    public String o() { return "x"; }
}
`))
  say(rulesOf(badPrefix.problems).includes('BACKEND_BAD_PREFIX'),
      `破坏：@RequestMapping 是 /api/v1 → BACKEND_BAD_PREFIX`, rulesOf(badPrefix.problems))

  // 9) 后端根不存在 → 显式缺席，不能混成"通过"。集成口径（VC-160 反假绿）：覆盖下限已登记 >0 时
  //    判 LOST（交付面整体消失——清空输入不再能绕过棘轮），只有下限为 0 才允许 SKIP。
  const skipped = collectBackendSide(idx(), join(root, 'no-such-backend'))
  say(skipped.status === 'LOST', `破坏：后端根不存在 → status=LOST（下限已登记，缺席≠未接线）`, `status=${skipped.status}`)

  // 10) 纯解析函数的钉子：这些一旦腐烂，上面所有对账都会静默失真
  const enumCell = { type: 'string', enum: ['WECHAT', 'TIANQUE'] }
  const enumDoc = { components: { schemas: { Channel: enumCell } } }
  const enumRef = { $ref: '#/components/schemas/Channel' }
  say(resolveSchema(enumDoc, { oneOf: [enumRef, { type: 'null' }] }, [], 'nullable') === enumCell,
      '单元：nullable 枚举解析到唯一非 null 分支')
  say(resolveSchema(enumDoc, { oneOf: [{ type: 'null' }, enumRef] }, [], 'nullable-reversed') === enumCell,
      '单元：nullable 枚举不依赖 null 分支顺序')
  say(resolveSchema(enumDoc, { oneOf: [enumRef, { type: 'integer' }, { type: 'null' }] }, [], 'union') === null,
      '单元：真实多分支 oneOf 不得冒充单一枚举')
  say(resolveSchema(enumDoc, { oneOf: [enumRef, { type: 'integer' }] }, [], 'non-null-union') === null,
      '单元：没有 null 分支的 oneOf 不得解包为 nullable 枚举')
  say(normalizePath('/api/v2/contents/{id}') === normalizePath('/api/v2/contents/{contentId}'),
      `单元：不同参数名的路径参数视为同形`)
  say(normalizePath('/api/v2/things/') === '/api/v2/things', `单元：尾斜杠归一`)
  say(normalizePath('/') === '/', `单元：根路径归一不为空串`)
  // Spring 的语义是"类级前缀 + 方法级路径**拼接**"，不是"绝对值覆盖前缀"。
  // 这里钉的是拼接 + 重复斜杠折叠 + 路径参数归一，写错一个就整条路由对不上号。
  say(joinPaths('/api/v2', '/things') === '/api/v2/things', `单元：joinPaths 不重复斜杠`)
  say(joinPaths('/api/v2/things', '/extra') === '/api/v2/things/extra',
      `单元：joinPaths 按 Spring 语义拼接而不是覆盖`, `实际 ${joinPaths('/api/v2/things', '/extra')}`)
  // joinPaths 自己只折叠**内部**重复斜杠，尾部斜杠是 normalizePath 负责去掉的。
  // 单独断言"joinPaths 去尾斜杠"会是假命题（实测 '/api/v2/' + '/things/' → '/api/v2/things/'），
  // 所以钉的是两步复合之后的结果 —— 生产路径就是这两步连着走的。
  say(joinPaths('/api/v2//', '/things') === '/api/v2/things',
      `单元：joinPaths 折叠内部重复斜杠`, `实际 ${joinPaths('/api/v2//', '/things')}`)
  say(normalizePath(joinPaths('/api/v2/', '/things/')) === '/api/v2/things',
      `单元：joinPaths + normalizePath 复合后尾斜杠与重复斜杠都不残留`,
      `实际 ${normalizePath(joinPaths('/api/v2/', '/things/'))}`)
  say(joinPaths('/api/v2', '/things/{id}') === '/api/v2/things/{}',
      `单元：joinPaths 把路径参数归一成 {}`, `实际 ${joinPaths('/api/v2', '/things/{id}')}`)
  const tpl = extractClientCalls(`apiClient.get(\`/api/v2/things/\${id}\`)`, new Map(), new Map())
  say(tpl.length === 1 && tpl[0].resolved && tpl[0].path === '/api/v2/things/{}',
      `单元：模板串解析成 {} 形态`, JSON.stringify(tpl[0]))
  const viaConst = extractClientCalls(
    `const REF = '/api/v2/things'\nexport const g = () => apiClient.get(REF)\n`, new Map(), extractConstPaths(`const REF = '/api/v2/things'\n`))
  say(viaConst.length === 1 && viaConst[0].resolved && viaConst[0].path === '/api/v2/things',
      `单元：常量间接引用能解析回来`, JSON.stringify(viaConst[0]))
  // 注释剥离发生在 collectClientSide 里（它先 stripComments 再 extractClientCalls），
  // 单测 extractClientCalls 自己时也必须走同一条链，否则测的不是生产路径。
  const rawWithComment = `// apiClient.get('/api/v2/in-comment')\napiClient.get('/api/v2/things')`
  const commented = extractClientCalls(stripComments(rawWithComment), new Map(), new Map())
  say(commented.length === 1 && commented[0].path === '/api/v2/things',
      `单元：行注释里的示例路径不算调用点`, JSON.stringify(commented))
  // 反向钉子：如果 stripComments 腐烂成"整行删光"，真调用也会一起消失 ⇒ 门禁会假绿。
  // 所以同时断言"剥掉注释后正调用还在"（上面那条已含），以及块注释里的调用同样不计。
  const blockCommented = extractClientCalls(stripComments(`/*\napiClient.get('/api/v2/in-block')\n*/\napiClient.post('/api/v2/things')`), new Map(), new Map())
  say(blockCommented.length === 1 && blockCommented[0].method === 'POST',
      `单元：块注释里的调用不计、注释外的照计`, JSON.stringify(blockCommented))

  // E 段必须覆盖跨 Maven 模块的响应 record；Controller 可能只 import 外部模块模型。
  const responseRoot = join(root, 'response-import')
  const responseController = join(responseRoot, 'web', 'ProfileController.java')
  selftestWrite(responseRoot, {
    'web/ProfileController.java': `package com.example.web;\nimport com.example.identity.ProfileService;\n@RestController\n@RequestMapping("/api/v2")\nclass ProfileController {\n  @GetMapping("/profile")\n  public ProfileService.ProfileView profile() { return null; }\n}\n`,
    'identity/ProfileService.java': `package com.example.identity;\npublic class ProfileService {\n  public record ProfileView(String userId) {}\n}\n`,
  })
  const importedResponse = scanResponseFields({
    paths: {
      '/api/v2/profile': {
        get: {
          responses: {
            '200': {
              content: {
                'application/json': {
                  schema: { type: 'object', required: ['userId'], properties: { userId: { type: 'string' } } },
                },
              },
            },
          },
        },
      },
    },
  }, new Set(['GET /api/v2/profile']), {
    status: 'OK', paths: [responseController], files: 1,
    // 夹具在临时目录里，不在 server-v2 那棵树里；不给 sourceRoots，索引就只看得到现网源码，
    // 这条断言比的其实一直是"夹具根本没进视野"——所以必须把夹具根交进去。
    sourceRoots: [responseRoot],
  })
  say(importedResponse.compared === 1 && importedResponse.unresolved === 0,
      `E 段支持跨模块响应 record（compared=${importedResponse.compared}, unresolved=${importedResponse.unresolved}）`,
      JSON.stringify(importedResponse.notJudged))

  // 同包跨文件没有 import 可跟，现网就有这个形状：V2SecondhandInteractionController 返回
  // V2ListingController.ListingPageView，两者同在 com.feige.v2.web.rest.trade。
  // 正向必须"真比上"（把契约多要的必填项判成漂移），负向必须"记比不了"——两条一起才证明
  // 这一格不是靠"随便兜一个同名记录"蒙过去的。
  const samePkgRoot = join(root, 'response-same-package')
  const samePkgController = join(samePkgRoot, 'trade', 'InteractionController.java')
  selftestWrite(samePkgRoot, {
    'trade/InteractionController.java': `package com.example.trade;\n@RestController\n@RequestMapping("/api/v2/pbprobe")\npublic class InteractionController {\n  @GetMapping("/detail")\n  public ListingViews.ListingPageView detail() { return null; }\n  @GetMapping("/ghost")\n  public Ghost.Pair ghost() { return null; }\n}\n`,
    'trade/ListingViews.java': `package com.example.trade;\npublic class ListingViews {\n  public record ListingPageView(String itemId) {}\n}\n`,
  })
  const jsonOf = (required, props) => ({
    type: 'object', required, properties: Object.fromEntries(props.map((p) => [p, { type: 'string' }])),
  })
  const samePkgResponse = (schema) => ({
    get: { responses: { '200': { content: { 'application/json': { schema } } } } },
  })
  const samePkg = scanResponseFields({
    paths: {
      '/api/v2/pbprobe/detail': samePkgResponse(jsonOf(['itemId', 'absentInBackend'], ['itemId'])),
      '/api/v2/pbprobe/ghost': samePkgResponse(jsonOf(['anything'], ['anything'])),
    },
  }, new Set(['GET /api/v2/pbprobe/detail', 'GET /api/v2/pbprobe/ghost']), {
    status: 'OK', paths: [samePkgController], files: 1, sourceRoots: [samePkgRoot],
  })
  say(samePkg.compared === 1 && samePkg.problems.length === 1
      && samePkg.problems[0].rule === 'RESPONSE_FIELD_MISSING_IN_BACKEND',
      `E 段同包跨文件的嵌套 record 真比上了（compared=${samePkg.compared}，判出 ${samePkg.problems.map((p) => p.rule).join(',') || '无'}）`,
      JSON.stringify({ compared: samePkg.compared, problems: samePkg.problems, notJudged: samePkg.notJudged }))
  say(samePkg.unresolved === 1 && samePkg.notJudged.some((t) => t.includes('Ghost.Pair')),
      `E 段钉子：外类既不在同包也不在 import 里 ⇒ 只许记"比不了"（unresolved=${samePkg.unresolved}）`,
      JSON.stringify(samePkg.notJudged))

  rmSync(root, { recursive: true, force: true })
  // 断言条数由计数器给出，不写死 —— 写死的数字每次加用例都会变谎话
  console.log(bad ? `[check-contract-sync] --selftest 失败 ${bad}/${total} 项`
    : `[check-contract-sync] --selftest 通过：${total} 项断言（三方一致对照 + 9 类破坏必报红 + 解析器钉子）`)
  process.exit(bad ? 1 : 0)
}

// 自证不在顶层早跑（成功即 process.exit 会吞掉后序流程）：统一由文件尾部的 selftestFlag 派发与另一套（VC-160）一起执行。

async function main() {
  const requireBackend = process.argv.includes('--require-backend')
  const asJson = process.argv.includes('--json')
  const listQuery = process.argv.includes('--list-query')
  const listEmit = process.argv.includes('--list-emit')
  const { doc, operations } = await loadContract()
  const contractByPath = contractIndex(operations)
  const client = collectClientSide(contractByPath)
  const backend = collectBackendSide(contractByPath)
  const shape = inspectShapeRoot()
  const problems = [...client.problems, ...backend.problems]

  // A 侧"看得见调用、解析不出路由"的那批点：既没绑上契约也没判红，是门禁的盲区而非成果。
  // 和 RESPONSE_DRIFT 同一形状 —— 只许降不许涨，降了要同步把上限改小；
  // 但**不在 files===0 时给"改小"建议**（空输入下 unresolved 天然为 0，CLIENT_MISSING 已经在那条路上判红）。
  if (client.summary.unresolved > CLIENT_UNRESOLVED_MAXIMUM) {
    fail(problems, 'CLIENT_UNRESOLVED_GROWTH',
      `A 侧解析不出路由的调用点从 ${CLIENT_UNRESOLVED_MAXIMUM} 涨到 ${client.summary.unresolved}：新写的调用要走路径表/常量，或把这条改成显式登记（逐条点名见人读输出的 A 未解析段）`)
  } else if (client.summary.files > 0 && client.summary.unresolved < CLIENT_UNRESOLVED_MAXIMUM) {
    fail(problems, 'STALE_ALLOWLIST',
      `A 侧未解析调用点已降到 ${client.summary.unresolved}，请把 CLIENT_UNRESOLVED_MAXIMUM 同步改小（棘轮不许留着旧数字当装饰）`)
  }

  // 描述符形态同一形状：这类点 A 的调用抽取根本看不见，只能靠"上限 + 点名"防止盲区继续长。
  if (client.summary.descriptors.length > CLIENT_DESCRIPTOR_MAXIMUM) {
    const extra = client.summary.descriptors.slice(CLIENT_DESCRIPTOR_MAXIMUM).map((item) => item.site)
    fail(problems, 'CLIENT_DESCRIPTOR_GROWTH',
      `把路径交给别人去 fetch 的描述符从 ${CLIENT_DESCRIPTOR_MAXIMUM} 涨到 ${client.summary.descriptors.length}：新增的那几处走 apiClient（或路径表常量），否则这条请求永远不进 A/B 的对账 ⇒ ${extra.join('；')}`)
  } else if (client.summary.files > 0 && client.summary.descriptors.length < CLIENT_DESCRIPTOR_MAXIMUM) {
    fail(problems, 'STALE_ALLOWLIST',
      `描述符形态调用点已降到 ${client.summary.descriptors.length}，请把 CLIENT_DESCRIPTOR_MAXIMUM 同步改小（棘轮不许留着旧数字当装饰）`)
  }

  // 低代码数据源注册表：provider.path 必须有契约背书。2026-10-02 staging 实测：
  // ds-activity-detail 曾声明了契约里不存在的 /api/v2/activities/{activityId}，
  // 后端如实 404「接口不存在」，页面顶部裸出 RESOURCE_NOT_FOUND——注册表先于契约
  // 写了端点，而本门禁此前只对账路由表与调用点，不看数据源。路径参数名归一后比对。
  const registrySource = readFileSync(join(REPO, 'packages', 'api-contract', 'src', 'lowcode', 'data-source-registry.ts'), 'utf8')
  const declaredSources = [...registrySource.matchAll(/provider:\s*\{\s*method:\s*'(get|post)',\s*path:\s*'([^']+)'/g)]
  if (declaredSources.length === 0) {
    fail(problems, 'DATASOURCE_REGISTRY_EMPTY',
      '低代码数据源注册表里解析不到任何 provider 声明——文件被改写或正则失配，先修注册表再跑门禁')
  }
  for (const match of declaredSources) {
    const method = match[1].toUpperCase()
    const path = match[2]
    const entry = contractByPath.get(normalizePath(path))
    if (!entry || !entry.methods.has(method)) {
      fail(problems, 'DATASOURCE_PATH_UNCONTRACTED',
        `数据源声明了契约里不存在的端点 ${method} ${path}：先在 openapi.yaml 落契约（含脱敏口径），再让注册表引用；页面顶部的裸 RESOURCE_NOT_FOUND 就是这类声明在真实环境的下场`)
    }
  }

  // 契约声明但客户端未调用 → 必须在 CONTRACT_ONLY_WITH_REASON 里登记理由
  // 登记面要**逐条点名**：只报"登记未调用 N 条"等于把"哪五条、各是谁的理由"留给下一个人重查，
  // 与 §九 修掉的 A 未解析 / D 未对账 / E 未判分是同一族（这是最后一处只报计数的面）。
  const unregistered = []
  const registered = []
  for (const key of operations.keys()) {
    if (client.used.has(key)) continue
    if (CONTRACT_ONLY_WITH_REASON.has(key)) {
      registered.push(`${key} —— ${CONTRACT_ONLY_WITH_REASON.get(key)}`)
      continue
    }
    if (CLIENT_ONLY_WITH_REASON.has(key)) continue
    unregistered.push(key)
  }
  for (const key of unregistered) fail(problems, 'CONTRACT_UNCONSUMED', `契约路由 ${key} 既无前端调用也未登记理由（页面接入后请保持登记一致）`)

  // 反向对账：前端在调、契约也声明了，但后端没有实现。**这一条此前完全没人管**，
  // 于是 GET /api/v2/auth/me 这种"三端里只有后端缺"的路由可以一路绿灯穿过门禁。
  // 一次性判红会暴露上百条真实缺口（V2 后端交付面本来就还没铺开），那种门禁会被立刻忽略，
  // 所以做成棘轮：已实现条数不得低于登记的下限，且每次都把缺口如实打印出来。
  let coverage = null
  if (backend.status === 'OK') {
    const consumed = [...client.used]
    const missing = consumed.filter((key) => !declaredCovers(backend.declared, key))
    const implemented = consumed.length - missing.length
    if (implemented < BACKEND_COVERAGE_MINIMUM) {
      fail(problems, 'BACKEND_COVERAGE_REGRESSION',
        `后端已实现的前端在调路由从 ${BACKEND_COVERAGE_MINIMUM} 降到 ${implemented}：交付面不得收缩`)
    }
    coverage = { minimum: BACKEND_COVERAGE_MINIMUM, consumed: consumed.length, implemented, missing: missing.length, keys: missing }
  } else if (backend.status === 'LOST') {
    fail(problems, 'BACKEND_COVERAGE_LOST', backend.reason)
    coverage = { minimum: BACKEND_COVERAGE_MINIMUM, consumed: client.used.size, implemented: 0, missing: null, keys: [] }
  }

  // B2 后端存在性：分母换成契约声明的每个操作，与前端调用点无关（见 BACKEND_MISSING_WITH_REASON 注释）。
  const unbacked = []
  if (backend.status === 'OK') {
    for (const key of operations.keys()) {
      if (declaredCovers(backend.declared, key)) continue
      unbacked.push(key)
      if (!BACKEND_MISSING_WITH_REASON.has(key)) {
        fail(problems, 'CONTRACT_UNBACKED',
          `契约声明 ${key} 而后端没有任何处理器，且未登记缺哪一层：补齐实现，或登记进 BACKEND_MISSING_WITH_REASON 写明归属`)
      }
    }
    if (unbacked.length > BACKEND_MISSING_MAXIMUM) {
      fail(problems, 'BACKEND_MISSING_ABOVE_RATCHET',
        `契约有、后端没有 ${unbacked.length} 条 > 棘轮上限 ${BACKEND_MISSING_MAXIMUM}：`
        + unbacked.map((key) => `${key}（${BACKEND_MISSING_WITH_REASON.get(key) ?? '未登记'}）`).join('；'))
    }
    for (const key of BACKEND_MISSING_WITH_REASON.keys()) {
      if (!operations.has(key)) {
        fail(problems, 'STALE_ALLOWLIST', `${key} 已不在契约中，请从 BACKEND_MISSING_WITH_REASON 删除`)
      } else if (declaredCovers(backend.declared, key)) {
        fail(problems, 'STALE_ALLOWLIST',
          `${key} 后端已实现，请从 BACKEND_MISSING_WITH_REASON 删除，并把 BACKEND_MISSING_MAXIMUM 同步改小`)
      }
    }
  }

  // C 线格式：契约里 21 处 tenantId 全部引用 TenantId（十进制字符串），零 integer。
  // 路由对上了但字段类型不对，同样是断链——BIGINT 过 2^53 会在前端 JSON.parse 静失真，
  // 而 MockMvc 的 jsonPath 断言会把数值 101 与字符串 "101" 判等，所以测试也拦不住。
  // 这里按源码形态判：视图记录里出现 `long tenantId` / `Long tenantId` 即为漂移（用 V2Wire.tenant 转）。
  const wire = scanTenantIdWireType(shape)
  for (const hit of wire.hits) {
    fail(problems, 'TENANT_ID_WIRE_TYPE', `${hit.file}:${hit.line} 用 ${hit.type} 承载 tenantId，契约 TenantId 是字符串`)
  }

  // D 请求体字段：路由对了但字段名不对，同样是断链——而且比路由断链更阴，
  // 因为 MockMvc 用例直接构造服务端 DTO，前端类型又由契约生成，两边都测不到对方。
  const bodies = scanRequestBodyFields(doc, backend.declared, shape)
  for (const hit of bodies.problems) fail(problems, hit.rule, hit.detail)
  // D 段分母自证：既然每条要么被比、要么被点名，两边加起来就必须等于该比的总数。
  // 不闭合 ⇒ 有一处既没进 checked 也没进 skipped —— 那正是"静默出口"重新长出来的形状。
  if (bodies.status === 'OK' && bodies.checked + bodies.skipped.length !== bodies.total) {
    fail(problems, 'BODY_DENOMINATOR_BROKEN',
      `D 段分母不闭合：比了 ${bodies.checked} + 点名 ${bodies.skipped.length} ≠ 该比 ${bodies.total} ⇒ 有路由既没被比也没被点名（要么补点名分支，要么它被算了两次）`)
  }
  // E 响应体字段：请求体对上但响应少一位，客户端读到 undefined 且不报错——比断链更难发现。
  // 历史债按棘轮管：只许降不许涨，降了要同步改 RESPONSE_DRIFT_MAXIMUM。
  const responses = scanResponseFields(doc, backend.declared, shape)
  if (responses.problems.length > RESPONSE_DRIFT_MAXIMUM) {
    fail(problems, 'RESPONSE_DRIFT_REGRESSION', `响应体字段漂移从 ${RESPONSE_DRIFT_MAXIMUM} 涨到 ${responses.problems.length}：新增/改动的视图必须与契约同名同形`)
  } else if (responses.problems.length < RESPONSE_DRIFT_MAXIMUM && responses.compared > 0) {
    fail(problems, 'STALE_ALLOWLIST', `响应体漂移已降到 ${responses.problems.length}，请把 RESPONSE_DRIFT_MAXIMUM 同步改小（棘轮不许留着旧数字当装饰）`)
  }
  // E 段分母自证：进了"该比"集合的每条，要么真比了、要么被点名成未判分，两边必须闭合。
  if (responses.status === 'OK' && responses.compared + responses.unresolved !== responses.candidates) {
    fail(problems, 'RESPONSE_DENOMINATOR_BROKEN',
      `E 段分母不闭合：比了 ${responses.compared} + 未判分 ${responses.unresolved} ≠ 该比 ${responses.candidates} ⇒ 有路由进了候选集却没被任何一条分支接住`)
  }
  // `compared === 0` 时**不许**建议抬/降棘轮：空输入下 problems 天然为 0，照原样输出
  // "请把 RESPONSE_DRIFT_MAXIMUM 改小"会把操作者亲手推向棘轮=0 —— 那正是 VC-160 的假绿入口。

  // 空输入判据（VC-160 主修）：B 侧认定后端在跑，而 C/D/E 一段都没比到 ⇒
  // 是门禁丢了输入，不是"没有差异"。此前这条完全没人管，所以摘掉 @*Mapping
  // 或搬走 com.feige.v2.web 都能让整条后端形状对账静默消失。
  const shapeGaps = []
  if (shape.status !== 'OK') shapeGaps.push(shape.reason)
  if (backend.declared.size === 0) shapeGaps.push('B 侧 @*Mapping 解析出 0 条路由')
  if (bodies.checked + responses.compared + responses.unresolved === 0) {
    shapeGaps.push(`D 比了 ${bodies.checked}/${bodies.total} 条请求体、E 比了 ${responses.compared}/${responses.candidates} 条响应体、C 解析到 ${wire.records} 个记录声明`)
  }
  if (backend.status === 'OK' && shapeGaps.length > 0) {
    fail(problems, 'SHAPE_SCAN_LOST', `后端已扫到 ${backend.declared.size} 条 @*Mapping，交付层形状对账却为空 ⇒ 判"输入丢失"而非"无差异"：${shapeGaps.join('；')}`)
  }

  // 登记项若已被前端使用，属于"过期登记"，同样要报错
  for (const key of CONTRACT_ONLY_WITH_REASON.keys()) {
    if (client.used.has(key)) fail(problems, 'STALE_ALLOWLIST', `${key} 已被前端调用，请从 CONTRACT_ONLY_WITH_REASON 中删除`)
  }
  for (const key of CLIENT_ONLY_WITH_REASON.keys()) {
    if (operations.has(key)) fail(problems, 'STALE_ALLOWLIST', `${key} 已在契约中，请从 CLIENT_ONLY_WITH_REASON 中删除`)
  }

  // ==================== F 段：管理端筛选值域 ⇄ 前端下拉 ====================
  // 链条的最后一环：领域常量 →（AdminStateVocabularyTest）→ 服务端值域 →（同类的契约对账用例）→
  // 枚举 →（这一段）→ apps/admin 的下拉数组。少这一段，前端照样可以只列三枚而契约有六枚，
  // 于是"有一个真值筛不出来"，而且没人会红。
  const domains = checkAdminStateDomains(doc)
  problems.push(...domains.problems)

  // ==================== G 段：契约查询参数 ⇄ 服务端读没读 ⇄ 能力登记表 ====================
  // F 段只看带值域的那几枚；G 段不看形状，只看"收下了有没有真去筛"。
  const queries = checkAdminQueryParams(doc, backend.status === 'OK', process.argv.includes('--probe-nonadmin'))
  problems.push(...queries.problems)

  // ==================== H 段：契约出参枚举格 ⇄ 服务端登记 ⇄ 调用点出口 ⇄ 前端"不发"登记 =========
  const emissions = checkAdminEmittedDomains(doc, backend.status === 'OK')
  problems.push(...emissions.problems)

  // verdict 三态：PASS 之外一律不许被读成"已通过"（VC-160）。SKIP 段单独点名，
  // 这样 CI 与人都能区分"比了 101 条且一致"与"一条都没比"。
  const skipped = []
  if (backend.status !== 'OK') skipped.push(`B 后端=${backend.status}`)
  if (shape.status !== 'OK') skipped.push('C/D/E 交付层形状=SKIP')
  if (bodies.checked === 0) skipped.push('D 请求体=0 对账')
  if (responses.compared === 0) skipped.push('E 响应体=0 对账')
  const verdict = problems.length > 0 ? 'FAIL' : (skipped.length > 0 ? 'PASS_WITH_SKIP' : 'PASS')


  const summary = {
    // 每段的 status 只回答"输入可得吗"；"这轮到底比了多少"看同段的 checked/compared/candidates，
    // 一条都没比的段会进 skippedSegments —— 三者合起来才允许判绿。
    verdict,
    skippedSegments: skipped,
    contractOperations: operations.size,
    contractPaths: contractByPath.size,
    client: {
      files: client.summary.files, calls: client.summary.calls, bound: client.used.size,
      unresolvedExpressions: client.summary.unresolved, unresolvedSites: client.summary.sites,
      descriptors: client.summary.descriptors, descriptorCount: client.summary.descriptors.length,
      descriptorBlind: client.summary.descriptors.filter((item) => !item.paired && item.bound).map((item) => ({ ...item })),
    },
    backend: { status: backend.status, reason: backend.reason, mappings: backend.declared.size, coverage },
    shape: { status: shape.status, root: rel(SHAPE_ROOT), javaFiles: shape.files, reason: shape.reason },
    wire: { status: wire.status, records: wire.records, hits: wire.hits.length },
    bodies: { status: bodies.status, checked: bodies.checked, total: bodies.total, handlers: bodies.handlers, records: bodies.records, notCompared: bodies.skipped },
    responses: {
      status: responses.status, compared: responses.compared, candidates: responses.candidates,
      unresolved: responses.unresolved, drift: responses.problems.length, ratchetMaximum: RESPONSE_DRIFT_MAXIMUM,
      notJudged: responses.notJudged, findings: responses.problems,
    },
    // F 段以前只有人读面、没有机读面：`compared` 不进 --json，读日志的人就分不清
    // "16 项全对上"和"一段都没跑"（这一段是并进来的，别的段都有 compared/candidates 这一对）。
    adminDomains: {
      compared: domains.compared, coverageFloor: domains.coverageFloor,
      derivedParams: domains.derivedParams, derivedEnums: domains.derivedEnums,
    },
    registeredContractOnly: registered.length,
    // 旧键的类型与语义都不动（有些消费者按数字读它），名单另起一个键。
    registeredContractOnlySites: registered,
    unregisteredDifferences: unregistered.length,
    // G 段的读数进 JSON：将来要给它加棘轮（"bound 不得下跌"）时，读数由门禁自己产，
    // 不劳谁把 18/20 抄进断言里——抄进去的那一天就是它变成假红的那一天（台账 §72 记的正是这件事）。
    queryParams: queries.skipped
      ? { status: 'SKIP', reason: queries.reason }
      : { routes: queries.routes, params: queries.params, bound: queries.bound,
        registered: queries.registered, registryFilters: queries.registryFilters, handlers: queries.handlers,
        reverseHandlers: queries.reverseHandlers, reverseDeclarations: queries.reverseDeclarations,
        reverseUndocumented: queries.reverseUndocumented,
        pathHandlers: queries.pathHandlers, pathFindings: queries.pathFindings },
    b2: backend.status === 'SKIP'
      ? { status: 'SKIP' }
      : { operations: operations.size, unbacked: unbacked.length, ceiling: BACKEND_MISSING_MAXIMUM },
    // H 段读数同理由门禁自己产（登记/接线/省略三态各一格），将来要钉棘轮不必有人抄数字
    emissionCells: emissions.skipped
      ? { status: 'SKIP', reason: emissions.reason, contractCells: emissions.cells }
      : { contractCells: emissions.cells, registered: emissions.registered, callSites: emissions.callSites,
        gated: emissions.gated, declaredAbsent: emissions.declaredAbsent, fieldGaps: emissions.fieldGaps,
        contractRows: emissions.rows, viewShapes: emissions.shapes,
        emissionSites: emissions.siteTotal, sitesUngated: emissions.siteMissing,
        presentGated: emissions.presentGated, presentTyped: emissions.presentTyped,
        presentBare: emissions.presentBare, presentOpaque: emissions.presentOpaque,
        presentUnlocated: emissions.presentUnlocated,
        presentViaNullableHelper: emissions.presentViaNullableHelper,
        presentNotes: emissions.presentNotes.length,
        nullableHelpers: emissions.nullableHelpers.length,
        scaleJudged: emissions.scaleJudged, scalePageJudged: emissions.scalePageJudged,
        scalePageHits: emissions.scalePageHits,
        scaleInline: emissions.scaleInline, scaleUndeclared: emissions.scaleUndeclared,
        scaleNotes: emissions.scaleNotes.length },
    problems: problems.length,
  }

  if (asJson) console.log(JSON.stringify({ summary, problems }, null, 2))
  else {
    console.log(`[check-contract-sync] 契约 ${summary.contractOperations} 个操作 / ${summary.contractPaths} 条路径`)
    console.log(`[check-contract-sync] A 前端：${summary.client.files} 个文件、${summary.client.calls} 个调用点、绑定 ${summary.client.bound} 条契约路由、登记未调用 ${summary.registeredContractOnly} 条`)
    // 每条登记都要带着理由打印出来：登记的唯一合法性来源就是那句理由，只报条数等于让人去源码里翻。
    for (const line of summary.registeredContractOnlySites) console.log(`  · ${line}`)
    if (summary.client.unresolvedSites.length > 0) {
      // 只报个数等于把盲区留给下一个人：逐条点到 file:line，接手的人才知道该改哪一处。
      console.log(`[check-contract-sync] A 未解析：${summary.client.unresolvedSites.length} 处（上限 ${CLIENT_UNRESOLVED_MAXIMUM}）—— 这些调用点解析不出路由，既没绑上也没判红：`)
      for (const site of summary.client.unresolvedSites) console.log(`  · ${site}`)
    }
    // 描述符形态：路径被打包交给别人去 fetch，A 的调用抽取看不见 ⇒ 单独点名。
    // ★ = 既没配 `method:` 字面量、又能解析出契约路由的那些（真正的一条请求写在分母之外）。
    const descriptors = summary.client.descriptors ?? []
    const blindDescriptors = descriptors.filter((item) => !item.paired && item.bound)
    console.log(`[check-contract-sync] A 描述符：${descriptors.length} 处（上限 ${CLIENT_DESCRIPTOR_MAXIMUM}；` +
      `其中 ${descriptors.filter((item) => item.paired).length} 处已配 method: 属调用、${blindDescriptors.length} 处是"只给路径不给动词"的盲区）`)
    for (const item of blindDescriptors) console.log(`  ★ ${item.site} ⇒ ${item.route}（A 的绑定与 B 的覆盖判定都不含它）`)
    if (backend.status === 'OK') {
      console.log(`[check-contract-sync] B 后端：OK —— ${backend.reason}，${summary.backend.mappings} 个 @*Mapping 已比对` +
        `，前端在调的 ${coverage.consumed} 条已实现 ${coverage.implemented} 条（下限 ${coverage.minimum}）`)
      if (coverage.missing > 0) {
        // 缺口要逐条点名，不要"（--list-missing 展开）"：这一行的存在本身就说明"前端已经在调一条后端没有的路由"，
        // 每一分钟都值得直接看见（清单最长也就 consumed 条，不会淹没输出）。
        console.log(`[check-contract-sync] B 缺口：前端在调而后端未实现 ${coverage.missing} 条：${coverage.keys.join('、')}`)
      }
    } else {
      console.log(`[check-contract-sync] B 后端：${backend.status} —— ${backend.reason}`)
      console.log(`[check-contract-sync] B 后端：本轮未对账，**不得视为通过**（Controller 落地后重跑本门禁）`)
    }
    // B2（L8 那侧新增）：分母换成"契约声明的每个操作"，与前端调不调无关 —— 它抓的正是
    // A/B 两边都以前端调用点为分母时，"登记为不走 JSON 客户端"的路由从两端同时掉出对账那一族。
    // 后端 SKIP 时不重复打印：末行的"未对账段：B 后端=SKIP"已经覆盖它。
    if (backend.status === 'OK') {
      console.log(`[check-contract-sync] B2 后端存在性：分母=契约 ${summary.b2.operations} 个操作（不看前端调不调）、`
        + `无处理器 ${summary.b2.unbacked} 条、棘轮上限 ${summary.b2.ceiling}`)
      for (const key of unbacked) console.log(`  · ${key} —— ${BACKEND_MISSING_WITH_REASON.get(key) ?? '未登记'}`)
    }
    // 状态词跟命中数挂钩，不跟"扫描有没有跑起来"挂钩：带着一堆命中自称 OK，
    // 和 S10 那条"C/D/E 不许在零对账时自称 OK"是同一个病的两面（S15 就是这条的承重样本）。
    console.log(`[check-contract-sync] C 线格式：${shape.status !== 'OK' ? `SKIP —— ${shape.reason}` : `${wire.hits.length === 0 ? 'OK' : '不 OK'} —— ${shape.files} 个 Java 文件、${wire.records} 个记录声明`}，命中 ${wire.hits.length} 处`)
    // 打印行的状态一律按"这轮到底比了多少"给，不许在零对账时自称 OK。
    console.log(`[check-contract-sync] D 请求体字段：${bodies.checked > 0 ? 'OK' : 'SKIP'} —— ${bodies.checked}/${bodies.total} 条有请求体的路由完成分量对账（${bodies.records} 个记录、${bodies.handlers} 个 handler）`)
    if (bodies.skipped.length > 0) {
      // 分母自证：checked + skipped 必须正好等于 total（那条判据在 problems 段，不在这里）。
      console.log(`[check-contract-sync] D 未对账：${bodies.skipped.length} 条（${bodies.checked}+${bodies.skipped.length}=${bodies.total}）：`)
      for (const line of bodies.skipped) console.log(`  · ${line}`)
    }
    // 条件必填豁免单独一行：它不参与 D 段分母恒等式（路由比过了，只是分量按动作分支必填）。
    if (bodies.conditionalExemptNotes.length > 0) {
      console.log(`[check-contract-sync] D 条件必填豁免：${bodies.conditionalExemptNotes.length} 项：`)
      for (const line of bodies.conditionalExemptNotes) console.log(`  · ${line}`)
    }
    console.log(`[check-contract-sync] E 响应体字段：${responses.compared > 0 ? 'OK' : 'SKIP'} —— 该比 ${responses.candidates} 条，比了 ${responses.compared} 条，${responses.unresolved} 条返回类型不是本层记录（未判分），漂移 ${responses.problems.length}/${RESPONSE_DRIFT_MAXIMUM}`)
    for (const line of responses.notJudged) console.log(`  · ${line}`)
    console.log(`[check-contract-sync] F 管理端筛选值域：${domains.compared}/${domains.coverageFloor} 项对账（契约枚举 ⇄ 前端下拉 ⇄ 行 schema），`
      + `分母派生自契约：${domains.derivedParams} 条带 state 参数的管理端列表路由 / ${domains.derivedEnums} 枚 Admin*State 枚举，`
      + `链条是 领域常量 → AdminStateVocabulary → 契约 → format.ts 的 DOMAIN 数组`)
    if (queries.skipped) {
      console.log(`[check-contract-sync] G 查询参数绑定：SKIP —— ${queries.reason}；**不得视为通过**`)
    } else {
      console.log(`[check-contract-sync] G 查询参数绑定：${queries.bound}/${queries.params} 枚（${queries.routes} 条管理端 GET 路由）`
        + `处理器真读了、${queries.registered} 枚已登记为 filter 缺口（登记表在册 ${queries.registryFilters} 条 filter），`
        + `反向扫 ${queries.reverseHandlers} 个处理器共 ${queries.reverseDeclarations} 枚 @RequestParam 声明`
        + `（契约外参数 ${queries.reverseUndocumented} 条），`
        + `分母派生自契约并排除 cursor/limit 两根分页参数；反向还扫了 ${queries.pathHandlers} 个带路径变量的管理端处理器`
        + `（模板与绑定不合 ${queries.pathFindings} 处），处理器解析面 ${queries.handlers} 个（GET/POST/PUT/PATCH/DELETE）`)
      if (listQuery) {
        for (const row of queries.table) {
          console.log(`[check-contract-sync]   · ${row.route}#${row.param} —— ${row.verdict}`)
        }
      }
      if (queries.probe.routes > 0) {
        console.log(`[check-contract-sync] G′ 非管理端 GET（**只测量、不判分**——三边里缺"能力登记表"那一边的落点）：`
          + `${queries.probe.routes} 条路由 / ${queries.probe.params} 枚查询参数，其中未读 ${queries.probe.unread.length} 枚`
          + `、无处理器路由 ${queries.probe.noHandler.length} 条、契约外参数 ${queries.probe.undocumented.length} 枚`)
        for (const line of queries.probe.unread) console.log(`[check-contract-sync]   · ${line}`)
        for (const line of queries.probe.undocumented) {
          console.log(`[check-contract-sync]   · ${line} —— 契约里说不出这枚参数（只测量）`)
        }
        for (const line of queries.probe.noHandler) console.log(`[check-contract-sync]   · ${line} —— 整条路由无处理器`)
      }
    }
    if (emissions.skipped) {
      console.log(`[check-contract-sync] H 出参值域闸：SKIP —— ${emissions.reason}；**不得视为通过**`)
    } else {
      console.log(`[check-contract-sync] H 出参值域闸：契约派生 ${emissions.cells} 枚管理端响应枚举格`
        + `（全部 2xx 动词、含写回执与行内一层 $ref）、登记 ${emissions.registered} 枚、有调用点 ${emissions.callSites} 枚、`
        + `过闸 ${emissions.gated} 枚（必发⇒域外 500 / 可选⇒域外省略，出口由契约 required 决定）、`
        + `登记"根本不发" ${emissions.declaredAbsent} 枚（前端 field 缺口在册 ${emissions.fieldGaps} 条）`)
      for (const spot of emissions.arrayInnerBlind ?? []) {
        console.log(`[check-contract-sync]   · ${spot.cell} —— 数组子行盲区（在册，不算通过）：${spot.note}`)
      }
      // 第二刀的读数单独一行：它数的是"格 × 发射点"这一层，与上面按格算的分母不是一回事，不能混在一句话里
      console.log(`[check-contract-sync]   逐发射点：契约行 ${emissions.rows} 张 ⇄ Java 视图形状 ${emissions.shapes} 条`
        + `（分量集⊆行属性集）⇒ 格×构造点 ${emissions.siteTotal} 项判定，裸发 ${emissions.siteMissing} 项`)
      // 第三刀问的不是"值在不在域里"而是"值到没到场"，分母换回契约的 required 清单（含非枚举格）
      console.log(`[check-contract-sync]   必发格到场：接闸 ${emissions.presentGated} 处、原生类型 ${emissions.presentTyped} 处`
        + `（不可能发 null）、自承可空而必发 ${emissions.presentBare} 处、判不了 ${emissions.presentOpaque} 处（判不了不算通过）`
        + `、定位不到构造点 ${emissions.presentUnlocated} 枚（这一枚今天没人判）`)
      // 认null helper 的按声明体那一支单独打印：它今天认出几枚是可数的，认出 0 枚就该红（见 PRESENT_HELPER_SCAN_EMPTY）
      console.log(`[check-contract-sync]   按声明体认可空的 helper ${emissions.nullableHelpers.length} 枚：`
        + `${emissions.nullableHelpers.join(', ')}（必发格里由它们供值 ${emissions.presentViaNullableHelper} 处）`)
      // 第四刀数的是"倍率"这一层：服务端乘的、契约说的、页面除的三方各比对了多少，与到场与否无关
      console.log(`[check-contract-sync]   折算口径：服务端比对成功 ${emissions.scaleJudged} 处、`
        + `页面 formatBps 认出 ${emissions.scalePageHits} 处其中比上契约 ${emissions.scalePageJudged} 处、`
        + `视图里内联折算 ${emissions.scaleInline} 处（必须 0）、`
        + `名字带倍率后缀而契约未声明 ×N ${emissions.scaleUndeclared} 枚（判不了不算通过）`)
      if (listEmit) {
        for (const note of emissions.scaleNotes) {
          console.log(`[check-contract-sync]   · 提示 ${note}`)
        }
      }
      if (listEmit) {
        for (const note of emissions.presentNotes) {
          console.log(`[check-contract-sync]   · 提示 ${note}`)
        }
        for (const note of emissions.gapShapeNotes) {
          console.log(`[check-contract-sync]   · 提示 ${note}`)
        }
      } else if (emissions.presentNotes.length + emissions.gapShapeNotes.length + emissions.scaleNotes.length > 0) {
        console.log(`[check-contract-sync]   （另有 ${emissions.presentNotes.length} 条"判不了"提示、`
          + `${emissions.gapShapeNotes.length} 条"登记不发但形状在场"提示、${emissions.scaleNotes.length} 条折算提示，`
          + '--list-emit 展开；三条都不计入通过）')
      }
      if (listEmit) {
        for (const row of emissions.table) {
          console.log(`[check-contract-sync]   · ${row.cell} —— ${row.verdict} [${row.routes}] 发射点 ${row.sites}`)
        }
      }
    }
  }

  // 收尾那三行人读的话：`--json` 下必须走 stderr，否则 stdout 变成"JSON + 一行散文"，
  // 任何 `--json | 解析器` 的用法都会在 JSON 之后当场炸掉（本轮复核时实测出来的）。
  const say = (line) => (asJson ? console.error(line) : console.log(line))
  if (problems.length > 0) {
    for (const problem of problems) console.error(`  ✗ ${problem.rule}: ${problem.detail}`)
    console.error(`[check-contract-sync] 失败：${problems.length} 项未登记差异`)
    // Linux CI pipes are asynchronous: an immediate exit can discard queued
    // findings, including the rule the mutation selftest needs to observe.
    process.exitCode = 1
    return
  }
  if (requireBackend && backend.status !== 'OK') {
    console.error(`[check-contract-sync] 失败：--require-backend 指定下后端未对账（${backend.status}）不可跳过`)
    process.exitCode = 1
    return
  }
  // 机制取对方（say()：`--json` 下走 stderr，stdout 保持纯 JSON —— 与我这边的 `!asJson` 守卫是同一件事），
  // 内容取我方（结论词跟 verdict、带 shape 与未对账段点名），并把对方那句"为什么 SKIP"并进来。
  const b2 = backend.status === 'OK'
    ? `B2 无处理器 ${unbacked.length} 条（上限 ${BACKEND_MISSING_MAXIMUM}）`
    : `B2 后端存在性本轮未对账（${backend.reason || backend.status}），**不得计为通过**`
  say(`[check-contract-sync] ${verdict === 'PASS' ? '通过' : '通过但有段未对账'}：A 侧无断链，未登记差异 0；backend=${backend.status} shape=${shape.status}、${b2}` +
      (skipped.length > 0 ? ` ⚠️ 未对账段：${skipped.join('、')}` : '')
      + (queries.skipped ? `；G 查询参数未对账（${queries.reason || 'SKIP'}）` : ''))
}

/** 顶层逗号切分记录分量（容忍嵌套泛型、注解里的括号与数组）。 */
function splitComponents(body) {
  const parts = []
  let depth = 0
  let current = ''
  let quote = null
  for (const ch of body) {
    if (quote) {
      current += ch
      if (ch === quote) quote = null
      continue
    }
    if (ch === '"' || ch === '\'') { quote = ch; current += ch; continue }
    if (ch === '(' || ch === '<' || ch === '[') depth += 1
    else if (ch === ')' || ch === '>' || ch === ']') depth -= 1
    if (ch === ',' && depth === 0) { parts.push(current.trim()); current = '' } else current += ch
  }
  if (current.trim()) parts.push(current.trim())
  return parts
}

/** 一个分量声明里最后的标识符就是字段名（`@NotNull @Size(max = 64) String nickname` → nickname）。 */
function componentSource(src) {
  const records = new Map()
  for (const match of src.matchAll(/\brecord\s+(\w+)\s*(?:<[^>]*>)?\s*\(((?:[^()]|\([^()]*\))*)\)/gs)) {
    const components = splitComponents(match[2]).map((raw) => {
      const stripped = raw.replace(/@\w+(?:\([^)]*\))?\s*/g, '').trim()
      const tokens = stripped.split(/\s+/)
      return {
        name: tokens[tokens.length - 1],
        // 必填判定：显式校验注解，或基本类型（基本类型不传就编译不过，天然是必填）
        required: /@(NotNull|NotBlank|NotEmpty|Nonnull)\b/.test(raw)
          || /\b(boolean|long|int|short|byte|char|float|double)\s+\w+$/.test(stripped),
      }
    }).filter((component) => /^[a-z][A-Za-z0-9]*$/.test(component.name))
    if (!records.has(match[1])) records.set(match[1], components)
  }
  return records
}

/** 契约里"有 JSON 请求体"的路由索引：D 段的分母从这里来。 */
function contractBodyIndex(doc) {
  const index = new Map()
  for (const [path, item] of Object.entries(doc?.paths ?? {})) {
    for (const method of HTTP_OPERATIONS) {
      const op = item?.[method]
      const schemaRef = op?.requestBody?.content?.['application/json']?.schema?.$ref
      if (!schemaRef) continue
      const schema = doc?.components?.schemas?.[schemaRef.split('/').pop()]
      if (!schema) continue
      index.set(`${method.toUpperCase()} ${path}`.replace(/\{[^}]*\}/g, '{}'), {
        schema: schemaRef.split('/').pop(),
        required: schema.required ?? [],
        props: Object.keys(schema.properties ?? {}),
      })
    }
  }
  return index
}

function scanRequestBodyFields(doc, declared, shape) {
  const contractBodies = contractBodyIndex(doc)
  if (shape.status !== 'OK') {
    return { problems: [], checked: 0, total: contractBodies.size, skipped: [], files: 0, records: 0, handlers: 0, conditionalExemptNotes: [], status: 'SKIP' }
  }
  const files = shape.paths
  const records = new Map()
  const byFile = new Map()
  const declaredBy = new Map()
  const handlers = []
  // 按文件缓存源码：I 段要按 handler 所属文件的源码做守卫反查（handler.index 是
  // 该文件内的偏移），而循环变量 src 出了循环就不可见 —— 必须显式留存。
  const sources = new Map()
  for (const file of files) {
    const src = readFileSync(file, 'utf8')
    sources.set(file, src)
    const local = new Map()
    for (const [name, components] of componentSource(src)) {
      if (!local.has(name)) local.set(name, components)
      if (!records.has(name)) records.set(name, components)
      if (!declaredBy.has(name)) declaredBy.set(name, new Set())
      declaredBy.get(name).add(file)
    }
    byFile.set(file, local)
    const base = (src.match(/@RequestMapping\(\s*(?:value\s*=\s*)?"([^"]*)"/) || [])[1] ?? ''
    const methodRe = /@(Get|Post|Put|Patch|Delete)Mapping\b(?:\(\s*(?:value\s*=\s*)?"([^"]*)")?/g
    for (const match of src.matchAll(methodRe)) {
      const tail = src.slice(match.index, match.index + 1600)
      // 允许全限定类型名（AdminOrderActions.OrderActionRequest）：带点号时只认最后一段做记录名，
      // 否则正则会在点号处退化成单字符（实测被读成 "d"，整条路由判成"没绑成记录"）。
      const body = tail.match(/@RequestBody\s*(?:\([^)]*\)\s*)?((?:@[\w.]+(?:\([^)]*\))?\s*)*)([A-Za-z0-9_.]+)\s+(\w+)/)
      if (!body) continue
      handlers.push({
        key: `${match[1].toUpperCase()} ${(base + (match[2] ?? '')).replace(/\{[^}]*\}/g, '{}')}`,
        typeName: body[2].split('.').pop(),
        // 请求体变量的**名字**（通常是 body）：I 段要按 `body.columns() == null` 这类守卫
        // 反查"服务端实际强制了哪些分量"，不知道变量名就只能按类型瞎猜。
        paramName: body[3],
        index: match.index,
        sourceFile: file,
        file: relative(REPO, file).split(sep).join('/'),
        line: src.slice(0, match.index).split(/\r?\n/).length,
      })
    }
  }

  // 与 E 段同一口径：同名记录先按声明文件解析，跨文件兜底只允许在全局唯一时生效。
  const resolveRecord = (name, sourceFile) => {
    const local = byFile.get(sourceFile)?.get(name)
    if (local) return local
    const owners = declaredBy.get(name)
    if (!owners || owners.size > 1) return undefined
    return records.get(name)
  }

  const problems = []
  let checked = 0
  // I 段（有效必填对账）的分母：比了多少个请求体、扫出多少条"服务端实际强制非空"的分量。
  // 与全脚本同一纪律——**空输入不等于零结果**，扫不到守卫和"没有守卫"必须能分开。
  let requiredChecks = 0
  let requiredEnforced = 0
  // "57 条里比了 52 条"这句本身不告诉任何人少的是哪 5 条 —— 与 A 段同一毛病，同一修法：点名。
  const skipped = []
  // 条件必填豁免与"路由没被比"不是一回事：路由**比过了**（checked 已 +1），只是其中一枚分量
  // 因动作分支而只对部分动作必填。故它绝不能进 skipped —— 那个数组的分母恒等式是
  // `checked + skipped.length === total`，混进去立刻报 BODY_DENOMINATOR_BROKEN（这个坑踩过一次）。
  const conditionalExemptNotes = []
  for (const [key, contract] of contractBodies) {
    const handler = handlers.find((candidate) => candidate.key === key)
    if (!handler) {
      // 后端整条路由都还没映射时，"请求体形状"无从对账——那是 B 段/覆盖率棘轮管的事，
      // 在这里再判一次只会把同一个缺口报成两种错。但仍然要留名，否则分母是空的还是瞎的没人分得清。
      if (!declaredCovers(declared, key)) {
        skipped.push(`${key} —— 后端未映射该路由（归 B 段/覆盖棘轮管）`)
        continue
      }
      if (!REQUEST_BODY_EXEMPTIONS.has(key)) {
        problems.push({ rule: 'BODY_HANDLER_NOT_FOUND', detail: `${key} 已实现但没绑成记录请求体（契约 ${contract.schema}）` })
        skipped.push(`${key} —— 已实现但没绑成记录请求体（本条已判红）`)
        continue
      }
      skipped.push(`${key} —— 显式豁免：${REQUEST_BODY_EXEMPTIONS.get(key)}`)
      continue
    }
    const components = resolveRecord(handler.typeName, handler.sourceFile)
    if (!components) {
      if (!REQUEST_BODY_EXEMPTIONS.has(key)) {
        problems.push({ rule: 'BODY_HANDLER_NOT_FOUND', detail: `${key} 的 @RequestBody 类型 ${handler.typeName} 不是可解析的记录（${handler.file}:${handler.line}）` })
        skipped.push(`${key} —— @RequestBody ${handler.typeName} 不是可解析记录（${handler.file}:${handler.line}，本条已判红）`)
        continue
      }
      skipped.push(`${key} —— 显式豁免（@RequestBody ${handler.typeName} 不是记录，${handler.file}:${handler.line}）：${REQUEST_BODY_EXEMPTIONS.get(key)}`)
      continue
    }
    checked += 1
    const names = new Set(components.map((component) => component.name))
    for (const prop of contract.required) {
      if (!names.has(prop)) {
        problems.push({ rule: 'BODY_FIELD_MISSING_IN_BACKEND', detail: `${key} 契约必填 ${contract.schema}.${prop}，服务端 ${handler.typeName} 没有该分量（按契约生成的客户端必然 400）` })
      }
    }
    for (const component of components) {
      if (!contract.props.includes(component.name)) {
        // 服务端能收、契约没写：客户端类型里就没这个字段，等于该字段永远传不上来
        // （审核类操作的 expectedVersion/otpCode 就是这样把管理台卡在校验前的）。
        problems.push({ rule: 'BODY_FIELD_MISSING_IN_CONTRACT', detail: `${key} 服务端分量 ${handler.typeName}.${component.name} 在契约 ${contract.schema} 里没有声明（${handler.file}:${handler.line}）` })
      }
    }
    for (const prop of contract.props) {
      if (!names.has(prop)) {
        problems.push({ rule: 'BODY_FIELD_UNKNOWN_TO_BACKEND', detail: `${key} 契约字段 ${contract.schema}.${prop} 服务端记录不接收 ⇒ 全局 fail-on-unknown-properties 会把它拒成 400` })
      }
    }
    // ---- I 段：请求体的**有效必填**对账（D 段只比"有没有这个分量"，不比"缺了会怎样"）----
    // 这是 §二十二/§二十四 连续两轮命中的同一个盲区：`columns` 在契约里是可选、服务端却
    // 强制非空（客户端照契约发必被 400），`format` 在契约里必填、服务端却只记进 filterSummary。
    // D 段三刀全绿——分量两边都有、名字也对——因为**必填是行为，不是形状**。
    const effective = effectiveRequiredProps(sources.get(handler.sourceFile) ?? readFileSync(handler.sourceFile, 'utf8'), handler, contract.props)
    for (const prop of effective.enforced) {
      const exempt = CONDITIONALLY_REQUIRED.get(`${key}#${prop}`)
      if (contract.required.includes(prop)) {
        // 契约已经把它写成必填了，登记就成了过期条目
        if (exempt !== undefined) {
          problems.push({ rule: 'STALE_ALLOWLIST', detail: `${key}#${prop} 已进契约 required，请从 CONDITIONALLY_REQUIRED 删除` })
        }
        continue
      }
      if (exempt !== undefined) {
        conditionalExemptNotes.push(`${key}#${prop} —— 条件必填豁免：${exempt}`)
        continue
      }
      problems.push({
        rule: 'BODY_EFFECTIVE_REQUIRED_UNDECLARED',
        detail: `${key}：服务端对 ${contract.schema}.${prop} 强制非空（${effective.where.get(prop)}），`
          + `但契约没把它列进 required —— 客户端按契约合法地省略它，换回的是 400`,
      })
    }
    for (const prop of effective.defaulted) {
      if (contract.required.includes(prop)) {
        problems.push({
          rule: 'BODY_REQUIRED_CONTRADICTS_DEFAULT',
          detail: `${key}：服务端给 ${contract.schema}.${prop} 准备了缺省兜底（${effective.where.get(prop)}），`
            + `说明"缺失是合法的"，契约却把它列进 required —— 客户端被迫传一枚不影响行为的字段`,
        })
      }
    }
    requiredChecks += 1
    requiredEnforced += effective.enforced.size
  }
  // 豁免项一旦真的绑成了记录，就是过期登记
  for (const key of REQUEST_BODY_EXEMPTIONS.keys()) {
    if (contractBodies.has(key) && handlers.some((handler) => handler.key === key
      && resolveRecord(handler.typeName, handler.sourceFile))) {
      problems.push({ rule: 'STALE_ALLOWLIST', detail: `${key} 已用记录绑定请求体，请从 REQUEST_BODY_EXEMPTIONS 删除` })
    }
  }
  return {
    problems, checked, total: contractBodies.size, skipped,
    files: files.length, records: records.size, handlers: handlers.length,
    required: { checked: requiredChecks, enforced: requiredEnforced },
    conditionalExemptNotes,
    status: 'OK',
  }
}

/**
 * I 段：从处理器的**方法体**反查"服务端实际强制非空"的请求体分量。
 *
 * 为什么必须挖到方法体里：必填是**行为**不是形状。`ExportCreateRequest.columns` 在契约里
 * 是可选属性、在服务端却是"没有就 400"——D 段按分量名对账三刀全绿，因为两边都有这一格。
 * 只有把 `if (body.columns() == null || body.columns().isEmpty()) throw ...` 这条守卫读出来，
 * 才能看见"契约说可选、实现说必填"这个方向相反的分歧。
 *
 * 保守口径（宁可漏报也不误报，误报一次这个段就会被加进豁免表然后永久失效）：
 *   - 只认**无条件**的空值守卫：条件里出现 `&&` 的是"某个动作下才必填"，那是条件必填，
 *     契约的 required 是端点级的，把条件必填报成必填同样会误伤。
 *   - 只认带 `throw`/`return` 的分支：`if (x == null) log.warn(...)` 不是强制。
 *   - 只在**剥掉注释**的源码上找：注释里写的"columns 必填"会被当成实现，反过来
 *     "不再校验 x"也会把真守卫盖掉（G 段为同一理由剥注释）。
 *   - 另一向只认 `*OrDefault()` 这样显式写出来的缺省兜底：它证明"服务端允许这一格缺失"。
 */
function effectiveRequiredProps(fileSource, handler, contractProps) {
  const enforced = new Set()
  const defaulted = new Set()
  const where = new Map()
  const fileName = handler.file
  const parsed = parseHandlerSignature(fileSource, handler.index)
  if (!parsed) return { enforced, defaulted, where }
  // 同一纪律：注释不是实现。
  const body = stripComments(parsed.body)
  const param = handler.paramName
  const accessProp = (name) => `${param}\\s*\\.\\s*${name}\\s*\\(\\s*\\)`
  const nullish = (name) => new RegExp(`${accessProp(name)}(?:\\s*==\\s*null|\\s*\\.\\s*isEmpty\\s*\\(\\s*\\))`)
  const ifRe = /\bif\s*\(/g
  for (const match of body.matchAll(ifRe)) {
    const open = match.index + match[0].length - 1
    const close = endOfBalanced(body, open)
    if (close < 0) continue
    const condition = body.slice(open + 1, close - 1)
    if (condition.includes('&&')) continue // 条件必填，不在本段口径内
    let rest = -1
    let scan = close
    while (scan < body.length && /\s/.test(body[scan])) scan += 1
    if (body[scan] === '{') {
      rest = endOfBalanced(body, scan)
      if (rest < 0) continue
    } else {
      const semi = body.indexOf(';', close)
      if (semi < 0) continue
      rest = semi + 1
    }
    const branch = body.slice(close, rest)
    if (!/\b(throw|return)\b/.test(branch)) continue
    const line = handler.line + body.slice(0, match.index).split(/\r?\n/).length - 1
    for (const prop of contractProps) {
      if (!nullish(prop).test(condition)) continue
      enforced.add(prop)
      where.set(prop, `${fileName}:${line} 条件 ${condition.trim().slice(0, 80)}`)
    }
  }
  // 反向：服务端显式给缺省兜底 ⇒ 这一格"缺失是合法的"，不该被契约标成必填。
  const recordSource = stripComments(fileSource)
  for (const prop of contractProps) {
    const orDefault = new RegExp(`\\b${prop}\\s*OrDefault\\s*\\(\\s*\\)`)
    if (!orDefault.test(recordSource)) continue
    const hit = recordSource.match(orDefault)
    const line = recordSource.slice(0, hit.index).split(/\r?\n/).length
    defaulted.add(prop)
    where.set(prop, `${fileName}:${line} ${prop}OrDefault()`)
  }
  return { enforced, defaulted, where }
}

/** 解析契约响应 schema：吃掉 allOf / 数组 / $ref 包装，拿到对象本体。 */
function resolveShapeSchema(doc, schema, depth = 0) {
  if (!schema || depth > 6) return null
  if (schema.$ref) {
    return resolveShapeSchema(doc, doc?.components?.schemas?.[schema.$ref.split('/').pop()], depth + 1)
  }
  if (Array.isArray(schema.allOf)) {
    const merged = { required: [], properties: {} }
    for (const part of schema.allOf) {
      const resolved = resolveShapeSchema(doc, part, depth + 1)
      if (!resolved) continue
      merged.required.push(...(resolved.required ?? []))
      Object.assign(merged.properties, resolved.properties ?? {})
    }
    return merged
  }
  if (schema.type === 'array' || Array.isArray(schema.items)) {
    return resolveShapeSchema(doc, Array.isArray(schema.items) ? schema.items[0] : schema.items, depth + 1)
  }
  if (schema.items) return resolveShapeSchema(doc, schema.items, depth + 1)
  return schema.properties ? schema : null
}

/** 一个分量的类型名（`List<AuthSessionView> items` → List；`PublicId id` → PublicId）。 */
function componentType(raw) {
  const stripped = raw.replace(/@\w+(?:\([^)]*\))?\s*/g, '').trim()
  const tokens = stripped.split(/\s+/)
  const type = tokens.length > 1 ? tokens[tokens.length - 2] : ''
  const inner = type.match(/<([A-Za-z0-9_]+)>/)
  return (inner ? inner[1] : type).replace(/\[\]$/, '')
}

function mainJavaSourceFiles(extraRoots = []) {
  const roots = new Set(extraRoots.filter((root) => root && existsSync(root)))
  const serverRoot = join(REPO, 'server-v2')
  if (existsSync(serverRoot)) {
    for (const entry of readdirSync(serverRoot, { withFileTypes: true })) {
      if (!entry.isDirectory()) continue
      const main = join(serverRoot, entry.name, 'src', 'main', 'java')
      if (existsSync(main)) roots.add(main)
    }
  }
  return [...roots].flatMap((root) => walkJava(root))
}

function javaSourceIndex(files) {
  const index = new Map()
  for (const file of files) {
    const source = readFileSync(file, 'utf8')
    const pkg = (source.match(/^\s*package\s+([\w.]+)\s*;/m) || [])[1]
    const type = file.split(/[\\/]/).pop()?.replace(/\.java$/, '')
    if (pkg && type) index.set(`${pkg}.${type}`, file)
  }
  return index
}

function importedTypeSource(handler, source, sourceIndex) {
  const returnType = handler?.type ?? ''
  const typeNames = [...returnType.matchAll(/\b([A-Z][A-Za-z0-9_]*)\b/g)].map((match) => match[1])
  if (typeNames.length === 0) return undefined
  const imports = [...source.matchAll(/^\s*import\s+(?:static\s+)?([\w.]+)\s*;/gm)].map((match) => match[1])
  for (const imported of imports) {
    const parts = imported.split('.')
    for (let cut = parts.length; cut >= 1; cut -= 1) {
      const candidate = parts.slice(0, cut).join('.')
      const outer = parts[cut - 1]
      if (!typeNames.includes(outer) && !typeNames.includes(parts[parts.length - 1])) continue
      const file = sourceIndex.get(candidate)
      if (file) return file
    }
  }
  // 同包跨文件没有 import 语句可跟（Java 的常态）：拿 handler 自己那行的 package 拼 FQN 再查索引。
  // 现网形状：V2SecondhandInteractionController 返回 V2ListingController.ListingPageView，
  // 两者同在 com.feige.v2.web.rest.trade —— 没有这半截，E 段就把"比得了"的响应格记成"比不了"，
  // 而"比不了"在输出上和"没有差异"长得很像（只是不进 compared）。
  // 只按 pkg.Outer 精确命中，不做 simple-name 兜底：同名嵌套记录跨文件各一份是这函数里写过的坑。
  const pkg = (source.match(/^\s*package\s+([\w.]+)\s*;/m) || [])[1]
  if (pkg) {
    for (const typeName of typeNames) {
      const file = sourceIndex.get(`${pkg}.${typeName}`)
      if (file && file !== handler?.file) return file
    }
  }
  return undefined
}

function scanResponseFields(doc, declared, shape) {
  if (shape.status !== 'OK') {
    return { problems: [], compared: 0, unresolved: 0, notJudged: [], candidates: 0, files: 0, records: 0, handlers: 0, status: 'SKIP' }
  }
  const records = new Map()
  const byFile = new Map()
  const declaredBy = new Map()
  const handlers = new Map()
  const indexedSources = javaSourceIndex(mainJavaSourceFiles(shape.sourceRoots ?? []))
  const parsedFiles = new Set()
  const addRecords = (file) => {
    if (parsedFiles.has(file)) return
    parsedFiles.add(file)
    const source = readFileSync(file, 'utf8')
    const local = new Map()
    for (const match of source.matchAll(/\brecord\s+(\w+)\s*(?:<[^>]*>)?\s*\(((?:[^()]|\([^()]*\))*)\)/gs)) {
      const components = splitComponents(match[2]).map((raw) => ({
        name: raw.replace(/@\w+(?:\([^)]*\))?\s*/g, '').trim().split(/\s+/).pop(),
        type: componentType(raw),
      })).filter((component) => /^[a-z][A-Za-z0-9]*$/.test(component.name))
      if (!local.has(match[1])) local.set(match[1], components)
      if (!records.has(match[1])) records.set(match[1], components)
      if (!declaredBy.has(match[1])) declaredBy.set(match[1], new Set())
      declaredBy.get(match[1]).add(file)
    }
    byFile.set(file, local)
  }
  for (const file of shape.paths) {
    const src = readFileSync(file, 'utf8')
    addRecords(file)
    const base = (src.match(/@RequestMapping\(\s*(?:value\s*=\s*)?"([^"]*)"/) || [])[1] ?? ''
    for (const match of src.matchAll(/@(Get|Post|Put|Patch|Delete)Mapping\b(?:\(\s*(?:value\s*=\s*)?"([^"]*)")?/g)) {
      const after = src.slice(match.index, match.index + 1600)
      const signature = after.match(/(?:public|@[\w.]+(?:\([^)]*\))?\s+)*\s*(?:@\w+(?:\([^)]*\))?\s*)*([A-Za-z][\w.<>,\s]*?)\s+\w+\s*\(/)
      if (!signature) continue
      const key = `${match[1].toUpperCase()} ${(base + (match[2] ?? '')).replace(/\{[^}]*\}/g, '{}')}`
      if (!handlers.has(key)) handlers.set(key, { type: signature[1].trim().replace(/\s+/g, ''), file })
    }
  }
  for (const handler of handlers.values()) {
    const source = readFileSync(handler.file, 'utf8')
    const imported = importedTypeSource(handler, source, indexedSources)
    if (imported) addRecords(imported)
  }

  /**
   * 记录解析：**先按声明它的那个文件取**。同名记录在多个 Controller 里各有一份是这里的常态
   * （admin 的 RatingView / FeedbackView / AnnouncementView 与用户侧同名记录的分量根本不同），
   * 只按 simple name 全局先到先得，就会把 A 文件的分量表套到 B 文件的路由上。
   * 实测：把 orders 回执的 `auditLogId` 分量整条删掉，旧口径的门禁照绿——因为它比的是
   * moderation 那份同名记录。跨文件兜底只允许在"全局唯一"时使用，否则判比不了而不是猜。
   */
  const resolveRecord = (name, file) => {
    if (!name) return undefined
    const local = byFile.get(file)?.get(name)
    if (local) return local
    const owners = declaredBy.get(name)
    if (!owners || owners.size > 1) return undefined
    return records.get(name)
  }

  const problems = []
  let compared = 0
  let unresolved = 0
  // 与 D 段同因：`6 条返回类型不是本层记录`只说数量，接手的人不知道该不该管、归谁管。
  const notJudged = []
  let candidates = 0
  for (const [path, item] of Object.entries(doc?.paths ?? {})) {
    for (const method of HTTP_OPERATIONS) {
      const op = item?.[method]
      if (!op) continue
      const key = `${method.toUpperCase()} ${path}`.replace(/\{[^}]*\}/g, '{}')
      if (RESPONSE_EXEMPTIONS.has(key) || !declaredCovers(declared, key)) continue
      const okEntry = Object.entries(op.responses ?? {}).find(([code]) => code.startsWith('2') && code !== '204')
      const jsonSchema = okEntry?.[1]?.content?.['application/json']?.schema
      if (!jsonSchema) continue
      // 走到这里 = 契约有声明、后端已实现、没被豁免 —— E 段本轮**该**比这一条。
      // 没有这个计数，"一条都该比"与"比了且零漂移"在输出上是同一个形状。
      candidates += 1
      const handler = handlers.get(key)
      const returnType = handler?.type ?? ''
      const rootName = returnType.match(/([A-Za-z0-9_]+)(?:<([A-Za-z0-9_]+)>)?$/)?.[1]
      const rootCandidates = [rootName, returnType.match(/<([A-Za-z0-9_]+)>/)?.[1]].filter(Boolean)
      const rootRecord = rootCandidates.map((name) => resolveRecord(name, handler?.file)).find(Boolean)
      if (!rootRecord) {
        // 返回类型不是本层记录（List<String>、别的模块的视图、Map 等）：比不了，如实报数不判错。
        unresolved += 1
        notJudged.push(`${key} —— 服务端返回类型 ${returnType || '(没找到 handler)'} 不是本层可解析的记录${handler?.file ? `（${rel(handler.file)}）` : ''}`)
        continue
      }
      const schema = resolveShapeSchema(doc, jsonSchema)
      if (!schema?.properties) {
        unresolved += 1
        notJudged.push(`${key} —— 契约 2xx 响应里解析不出属性对象（返回类型 ${returnType}）`)
        continue
      }
      compared += 1
      const names = new Set(rootRecord.map((component) => component.name))
      for (const prop of schema.required ?? []) {
        if (!names.has(prop)) {
          problems.push({ rule: 'RESPONSE_FIELD_MISSING_IN_BACKEND', detail: `${key} 契约必填响应字段 ${prop} 不在服务端记录 ${rootRecord === undefined ? '' : rootCandidates.join('/')} 的分量里（客户端按契约读它会拿到 undefined）` })
        }
      }
      for (const component of rootRecord) {
        if (!Object.keys(schema.properties).includes(component.name)) {
          problems.push({ rule: 'RESPONSE_FIELD_NOT_IN_CONTRACT', detail: `${key} 服务端下发 ${returnType}.${component.name}，契约响应没声明（additionalProperties:false 下等于自造字段）` })
        }
      }
      // 下一层：分量类型本身是记录、且契约该属性是对象/数组 of 对象时才比。
      for (const component of rootRecord) {
        const propSchema = schema.properties?.[component.name]
        const nestedRecord = resolveRecord(component.type, handler?.file)
        if (!propSchema || !nestedRecord) continue
        const nested = resolveShapeSchema(doc, propSchema)
        if (!nested?.properties) continue
        const nestedNames = new Set(nestedRecord.map((child) => child.name))
        for (const prop of nested.required ?? []) {
          if (!nestedNames.has(prop)) {
            problems.push({ rule: 'RESPONSE_FIELD_MISSING_IN_BACKEND', detail: `${key} 契约必填响应字段 ${component.name}.` + prop + ` 不在服务端记录 ${component.type} 的分量里` })
          }
        }
        for (const child of nestedRecord) {
          if (!Object.keys(nested.properties).includes(child.name)) {
            problems.push({ rule: 'RESPONSE_FIELD_NOT_IN_CONTRACT', detail: `${key} 服务端下发 ${component.name}.` + child.name + `，契约响应没声明` })
          }
        }
      }
    }
  }
  return { problems, compared, unresolved, notJudged, candidates, files: shape.files, records: records.size, handlers: handlers.size, status: 'OK' }
}

function declaredCovers(declared, key) {
  if (declared.has(key)) return true
  const [method, path] = key.split(' ')
  for (const candidate of declared.keys()) {
    if (!candidate.startsWith(`${method} `) && !candidate.startsWith('ANY ')) continue
    const candidatePath = candidate.slice(candidate.indexOf(' ') + 1)
    if (sameTemplate(candidatePath, path)) return true
  }
  return false
}

function sameTemplate(left, right) {
  const a = left.split('/')
  const b = right.split('/')
  if (a.length !== b.length) return false
  return a.every((segment, index) => segment === b[index]
    || (segment.startsWith('{') && segment.endsWith('}'))
    || (b[index].startsWith('{') && b[index].endsWith('}')))
}

// ==================== 自证：坏样本（--selftest） ====================
/*
 * 本仓纪律：门禁脚本自己的判据腐烂是历史 P0 来源，所以每条新判据都要有"能失败"的样本。
 * 夹具是**真实子树的拷贝**再施加变异，不是手搓入参 —— 手搓的样本只能证明"我以为的输入"，
 * 证明不了"现网形状下这条判据会响"。
 * 关键设计：每个夹具都拷入**本文件当前磁盘内容**并作为子进程运行，
 * 所以改坏本文件的任何一条判据，selftest 加载的就是被改坏的那一份（变异检验因此自证）。
 */

const SELF_PATH = fileURLToPath(import.meta.url)
const SELF_REL = relative(REPO, SELF_PATH)
const FIXTURE_SUBTREES = [
  CONTRACT,
  join(REPO, 'packages', 'api-contract', 'package.json'),
  // 2026-10-10：低代码注册表是 DATASOURCE_PATH_UNCONTRACTED 那条判据的取数处（本文件
  // readFileSync(.../src/lowcode/data-source-registry.ts)）。夹具没带这一层时， pristine 样本
  // 在夹具里必然 ENOENT ⇒ 退出码 1 ⇒ 93 条探针全部"没响"，自证整条失去鉴别力。
  join(REPO, 'packages', 'api-contract', 'src'),
  // 响应视图使用 kernel 的 CursorPage<T> 包装；夹具不带此共享记录时会把泛型分页壳误读成 payload，
  // pristine 样本凭空制造响应漂移（当前 20 条），S1/S9 就不再是在测门禁自身。
  join(REPO, 'server-v2', 'feige-kernel', 'src', 'main', 'java'),
  ...CLIENT_ROOTS,
  BACKEND_ROOT,
]

/** 真实路径 → 夹具内路径（同一相对位置）。 */
function inFixture(dir, absPath) {
  return join(dir, relative(REPO, absPath))
}

function scriptCopyOf(dir) {
  return inFixture(dir, SELF_PATH)
}

function buildFixture(dir) {
  mkdirSync(dir, { recursive: true })
  for (const abs of FIXTURE_SUBTREES) cpSync(abs, inFixture(dir, abs), { recursive: true })
  const script = scriptCopyOf(dir)
  mkdirSync(dirname(script), { recursive: true })
  cpSync(SELF_PATH, script)
  // 契约解析要 yaml：链接真实 node_modules，失败则去引用拷贝（Linux runner 走这条）。
  const link = inFixture(dir, join(REPO, 'packages', 'api-contract', 'node_modules'))
  const target = realpathSync(join(REPO, 'packages', 'api-contract', 'node_modules'))
  mkdirSync(dirname(link), { recursive: true })
  try {
    symlinkSync(target, link, 'junction')
  } catch {
    cpSync(target, link, { dereference: true, recursive: true })
  }
}

/** 改夹具里那份脚本的常量：模拟"操作者照门禁的建议去动棘轮"这个真实动作。 */
function retuneConstant(dir, name, value) {
  const script = scriptCopyOf(dir)
  const src = readFileSync(script, 'utf8')
  const anchor = new RegExp(`^(const ${name} = )\\d+`, 'm')
  // 声明必须在；但"改完还是原值"同样要停——那是一条与上一条样本完全重复的装饰样本，
  // 静默放行会让分母虚高（本轮实测：棘轮被别的泳道合法归零后，"把它改成 0"就退化成了这种样本）。
  if (!anchor.test(src)) throw new Error(`自证探针失效：夹具脚本里找不到常量 ${name} 的声明`)
  const next = src.replace(anchor, `$1${value}`)
  if (next === src) {
    throw new Error(`自证探针失效：常量 ${name} 现值已是 ${value} ⇒ 这条样本是空操作，请改成相对现网值推导（否则分母在说谎）`)
  }
  writeFileSync(script, next)
}

/**
 * 字符串常量的版本：把"管理端前缀"这类**写在门禁自己源码里**的尺子改坏。
 * 与 `retuneConstant` 同一条规矩——声明必须在、改完必须真的不一样、锚点必须唯一，
 * 否则这条样本就是一条与"永真"同形的装饰。
 */
function retuneString(dir, name, value) {
  const script = scriptCopyOf(dir)
  const src = readFileSync(script, 'utf8')
  const anchor = new RegExp(`^const ${name} = ('[^']*')`, 'm')
  const found = anchor.exec(src)
  if (!found) throw new Error(`自证探针失效：夹具脚本里找不到字符串常量 ${name} 的声明行`)
  // 数命中**不能用 split**：带捕获组的正则被 split 用时，捕获内容也会进数组，
  // 于是"命中 1 次"读成 2 次 ⇒ 这条守卫把自己的样本判成"锚点不唯一"而停住（第一跑就是这么撞的）。
  const hits = [...src.matchAll(new RegExp(anchor.source, 'gm'))].length
  if (hits !== 1) {
    throw new Error(`自证探针失效：常量 ${name} 的声明锚点在夹具脚本里命中 ${hits} 处（要求恰好 1）`)
  }
  if (found[1] === `'${value}'`) {
    throw new Error(`自证探针失效：常量 ${name} 现值已是 '${value}' ⇒ 这条样本是空操作`)
  }
  writeFileSync(script, src.replace(anchor, () => `const ${name} = '${value}'`))
  return { [name]: `'${found[1].slice(1, -1)}' → '${value}'` }
}

const MUTATIONS = {
  pristine: () => ({}),
  stripMappings(dir) {
    let touched = 0
    for (const file of walkJava(inFixture(dir, BACKEND_ROOT))) {
      const src = readFileSync(file, 'utf8')
      const next = src.replace(/@(Get|Post|Put|Patch|Delete|Request)Mapping\b(\([^)]*\))?/g, '')
      if (next !== src) {
        writeFileSync(file, next)
        touched += 1
      }
    }
    return { 摘除带注解的文件: touched }
  },
  moveShapeRoot(dir) {
    const from = inFixture(dir, SHAPE_ROOT)
    cpSync(from, join(dirname(from), 'rest'), { recursive: true })
    rmSync(from, { recursive: true, force: true })
    return { 交付层包改名: 'com.feige.v2.web → com.feige.v2.rest' }
  },
  deleteShapeRoot(dir) {
    rmSync(inFixture(dir, SHAPE_ROOT), { recursive: true, force: true })
    return { 删除: rel(SHAPE_ROOT) }
  },
  deleteClients(dir) {
    for (const root of CLIENT_ROOTS) rmSync(inFixture(dir, root), { recursive: true, force: true })
    return { 删除: 'apps/*/src/v2' }
  },
  /** 只改夹具里那份脚本的常量，并回报改了什么（日志要能自证样本施加了什么变异）。 */
  retune(name, value) {
    return (dir) => {
      retuneConstant(dir, name, value)
      return { [name]: value }
    }
  },
  /**
   * 把 D 段"后端未映射 ⇒ 点名"那一行改成空操作：这条路由既没被比、也没被点名，
   * 分母判据必须当场响。没有这条反向对照，`BODY_DENOMINATOR_BROKEN` 就是从没被触发过的装饰判据。
   *
   * 锚点用"行首的 skipped.push(" 的正形状，不能直接用字符串字面量：
   * 这段代码自己就在门禁脚本里，字面量会在"我的定义行"和"被变异的那一行"各命中一次 ——
   * 自证探针读到 2 处当场停住（第一次实跑就是这么暴露的）。
   */
  muteBodyNaming(dir) {
    const script = scriptCopyOf(dir)
    const src = readFileSync(script, 'utf8')
    const pattern = /^[ \t]*skipped\.push\(\x60\$\{key\} [^\r\n]*REQUEST_BODY_EXEMPTIONS\.get\(key\)[^\r\n]*\}\x60\)\r?$/gm
    const matches = [...src.matchAll(pattern)]
    const hits = matches.length
    if (hits !== 2) throw new Error(`自证探针失效：D 段豁免点名锚点命中 ${hits} 处（要求恰好 2）`)
    const target = matches[1][0]
    writeFileSync(script, src.replace(target, `${target.match(/^[ \t]*/)[0]}void 0`))
    return { 删掉D段点名: '「后端未映射该路由」不再被点名' }
  },
  /**
   * 往交付层扫描根里种一条 `long tenantId` 的记录组件：C 段（`TENANT_ID_WIRE_TYPE`）此前
   * **一条承重样本都没有** —— 现网命中 0 处，所以这条判据是否真的会响，全凭"它写在代码里"。
   * 用新文件而不是改现有记录：新记录不挂 handler，D/E 的分母一点不动，样本只压 C 这一支。
   */
  plantWireDrift(dir) {
    const root = inFixture(dir, SHAPE_ROOT)
    if (!existsSync(root)) throw new Error(`自证探针失效：夹具里没有交付层扫描根 ${rel(SHAPE_ROOT)}，种不下去`)
    const target = join(root, 'WireDriftProbeRecord.java')
    if (existsSync(target)) throw new Error(`自证探针失效：夹具里已存在 ${rel(target)}，样本不是幂等的`)
    writeFileSync(target, 'package com.feige.v2.web;\n\n/** 门禁自证用探针记录：把 tenantId 用数值承载，C 段必须抓到。 */\npublic record WireDriftProbeRecord(long tenantId, String nickname) {\n}\n')
    return { 种入线格式漂移: 'WireDriftProbeRecord(long tenantId, …)' }
  },
  /**
   * 把 B2 登记里的 `GET /api/v2/ws/chat` 整条删掉：契约还声明着这条路由、后端依然没有任何处理器，
   * 而"缺哪一层"的理由没了 ⇒ `CONTRACT_UNBACKED` 必须当场点名它。
   *
   * B2 是 L8 在 `27704232` 一侧加进我这个文件的，进来时**一条承重样本都没有**（现网四条全部已登记，
   * 所以三条新规则一次都没被触发过）—— 与 §十 的 `TENANT_ID_WIRE_TYPE` 同形。补样本归我：自证段在 L7 写域里。
   * 锚点必须吃"键行 + 紧随的理由行"两行（条目在源码里就是两行），且不能撞上 `CONTRACT_ONLY_WITH_REASON`
   * 里同一条路由的单行写法。
   */
  dropB2Registration(dir) {
    const target = inFixture(dir, join(REPO, 'server-v2', 'feige-web', 'src', 'main', 'java', 'com', 'feige', 'v2', 'web', 'ws', 'V2WebSocketConfiguration.java'))
    const src = readFileSync(target, 'utf8')
    const pattern = /^[ \t]*registry\.addHandler\(chatHandler, "\/api\/v2\/ws\/chat"\)\r?\n?/gm
    const hits = [...src.matchAll(pattern)].length
    if (hits !== 1) throw new Error(`自证探针失效：B2 的 ws/chat 登记锚点在夹具脚本里命中 ${hits} 处（要求恰好 1）`)
    writeFileSync(target, src.replace(pattern, ''))
    return { 删掉B2登记: "BACKEND_MISSING_WITH_REASON['GET /api/v2/ws/chat']" }
  },
  /**
   * 往 B2 登记里塞一条**契约中不存在**的路由：`STALE_ALLOWLIST` 必须点名它。
   * 没有这条样本，"登记了但早就不作数"这一侧就没人拦 —— 棘轮只许降，可降的前提是过期条目会被抓出来。
   */
  plantB2Phantom(dir) {
    const script = scriptCopyOf(dir)
    const src = readFileSync(script, 'utf8')
    const pattern = /^const BACKEND_MISSING_WITH_REASON = new Map\(\[/gm
    const hits = [...src.matchAll(pattern)].length
    if (hits !== 1) throw new Error(`自证探针失效：BACKEND_MISSING_WITH_REASON 声明锚点命中 ${hits} 处（要求恰好 1）`)
    writeFileSync(script, src.replace(pattern, (line) => `${line}  ['GET /api/v2/__probe-not-in-contract__', '自证探针：契约里没有这条路由，B2 的 STALE_ALLOWLIST 必须点名它'],\n`))
    return { 种入过期B2登记: "['GET /api/v2/__probe-not-in-contract__']" }
  },
  /**
   * 往 A 侧种一条"前端在调、后端没有处理器、而且**已登记为已知缺失**"的调用：
   * `GET /api/v2/ws/chat` 契约里声明着、B2 登记着"没有 WebSocketHandler"、棘轮也因此放行 ⇒
   * 旧版这里只打一行 `B 缺口：… N 条（--list-missing 展开）`，既不判红也不点名 ——
   * 页面真跑起来就是一次 404。这条样本量的是"报告式绿灯"这个形状，不是数字。
   */
  plantUnbackedCall(dir) {
    const ws = inFixture(dir, join(REPO, 'server-v2', 'feige-web', 'src', 'main', 'java', 'com', 'feige', 'v2', 'web', 'ws', 'V2WebSocketConfiguration.java'))
    const wsSrc = readFileSync(ws, 'utf8')
    const wsPattern = /^[ \t]*registry\.addHandler\(chatHandler, "\/api\/v2\/ws\/chat"\)\r?\n?/gm
    if ([...wsSrc.matchAll(wsPattern)].length !== 1) throw new Error('自证探针失效：WebSocket 注册锚点未恰好命中 1 处')
    writeFileSync(ws, wsSrc.replace(wsPattern, ''))
    const target = inFixture(dir, join(REPO, 'apps', 'admin', 'src', 'v2', 'api', 'admin.ts'))
    if (!existsSync(target)) throw new Error(`自证探针失效：夹具里没有 ${rel(target)}，种不下去`)
    const src = readFileSync(target, 'utf8')
    const probe = "\n/** 门禁自证探针：调用一条契约声明、后端登记为无处理器的路由。 */\nexport const vc160ProbeUnbacked = () => apiClient.get('/api/v2/ws/chat')\n"
    if (src.includes('vc160ProbeUnbacked')) throw new Error('自证探针失效：夹具里已经有这条调用，样本不是幂等的')
    writeFileSync(target, src + probe)
    return { 种入前端在调而后端缺失: "apiClient.get('/api/v2/ws/chat')" }
  },
  /** 前端调一条契约里根本没有的路径：A 侧断链。 */
  plantClientUnbound(dir) {
    return appendClientProbe(dir, 'vc160ProbeUnbound',
      "() => apiClient.get('/api/v2/vc160-probe-unbound')", '种入契约外调用')
  },
  /** 路径存在、动词不存在（把只有 GET/POST 的路由写成 PATCH）。 */
  plantClientVerbMismatch(dir) {
    return appendClientProbe(dir, 'vc160ProbeWrongVerb',
      "() => apiClient.patch('/api/v2/admin/contents')", '种入动词不匹配的调用')
  },
  /**
   * 契约外路径字面量**不放在调用位**（常量表里的 URL、测试夹具都长这样）。
   * 为什么单列一条：`extractClientCalls` 只认"发出去的形状"，抽在常量表里的路径压根不进调用集 ——
   * 那一格由兜底判据管；两条判据各管一侧，摘掉任何一条都只塌一条样本。
   */
  plantOffContractLiteral(dir) {
    return appendClientProbe(dir, 'VC160_PROBE_LITERAL_PATHS',
      "= ['/api/v2/vc160-probe-literal']", '种入契约外路径字面量（非调用位）')
  },
  /** 类级前缀写成 `/api/`（v1 形状）：解析出来的路径不是 /api/v2 前缀。 */
  plantBackendBadPrefix(dir) {
    return writeProbeController(dir, 'BadPrefix', '/api/vc160-probe', ['@GetMapping'], '类级前缀不是 /api/v2')
  },
  /** 前缀对、路径成形状、契约里没声明过这条操作。 */
  plantBackendUndocumented(dir) {
    return writeProbeController(dir, 'Undocumented', '/api/v2/vc160-probe', ['@GetMapping("/missing")'], '后端有路由而契约没声明')
  },
  /** 路径在契约里而动词不在（契约只声明 GET/POST，代码给了 DELETE）。 */
  plantBackendVerbMismatch(dir) {
    return writeProbeController(dir, 'VerbMismatch', '/api/v2/admin/contents', ['@DeleteMapping'], '路径在契约里而动词不在')
  },
  /**
   * 注解少一个右括号（合并残留 / 截断文件的形状）：`mappingValueAt` 的 null 与 '' 两条出口必须可区分 ——
   * 退回空串等于"这条路由没有路径参数"，那条路由就此静默从分母里消失，正是 VC-160 的"看不见就算绿"。
   */
  plantBackendUnparseable(dir) {
    return writeProbeController(dir, 'Unparseable', '/api/v2/admin/contents',
      ['// 故意少一个右括号', '@GetMapping("/vc160-probe-unparseable"'], '注解解析不了')
  },
  /** 契约凭空多一条谁都没接的操作：既无前端调用，也没登记理由。 */
  plantOrphanContractOperation(dir) {
    const f = inFixture(dir, CONTRACT)
    const nl = eolOf(f)
    const block = ['  /api/v2/vc160-probe-orphan:', '    get:', '      operationId: vc160ProbeOrphan',
      '      responses:', "        '200':", '          description: 门禁自证探针用的孤立操作', ''].join(nl)
    editFixture(f, `paths:${nl}`, `paths:${nl}${block}`, '在 paths 段首插一条孤立操作')
    return { 契约多出一条无人接的操作: 'GET /api/v2/vc160-probe-orphan' }
  },
}

/**
 * F 段（管理端筛选值域 ⇄ 契约枚举 ⇄ 前端下拉）是 L8 在 `425d216d` 一侧**整段**加进我这个文件的：
 * 12 个规则 ID，进来自一条承重样本都没有 —— 与 §十三 那次的 B2 同形（现网全绿时没人知道它们会不会响）。
 * 下面几条各打断链路的一格，且每条都要求点到"具体哪个数组/哪条路由/哪枚枚举"，只报规则 ID 不算过。
 *
 * 共同约束（沿用本段既有写法）：改的是**夹具副本**；锚点必须恰好命中 1 处 ——
 * 命中 0 处是空变异（会被当成"判据有效"蒙混），>1 处则根本不知道改了哪一行。
 */
const FORMAT_TS = ['apps', 'admin', 'src', 'v2', 'views', 'shared', 'format.ts']

/** 契约里那枚共用认证枚举的 $ref 原文（多处锚点复用，抄错一处就变成"命中 0 处 = 空变异"）。 */
const VERIFICATION_STATUS_REF = "{ $ref: '#/components/schemas/VerificationStatus' }"

/** 一枚管理端查询参数在 openapi.yaml 里的四行原文（含行尾换行），缩进与现网一致。 */
function enumParamYaml(nl, name, schema) {
  return ['        - name: ' + name, '          in: query', '          required: false',
    '          schema: ' + schema, ''].join(nl)
}

/** 能力登记表（G 段的第三边）在前端的位置。 */
const CAPABILITY_TS = ['apps', 'admin', 'src', 'v2', 'views', 'shared', 'capability.ts']

/** users 那条 GET 的处理器所在文件：G 段"收了没读"那一刀要动它。 */
const ADMIN_READ_CONTROLLER = join(BACKEND_ROOT, 'com', 'feige', 'v2', 'web', 'rest', 'admin', 'V2AdminReadController.java')

/** 在夹具里做一次"锚点唯一"的字符串替换，返回改了几样东西。 */
function editFixture(file, from, to, label) {
  const src = readFileSync(file, 'utf8')
  const hits = src.split(from).length - 1
  if (hits !== 1) throw new Error(`自证探针失效：F 段锚点在夹具里命中 ${hits} 处（要求恰好 1）—— ${label}`)
  writeFileSync(file, src.replace(from, to))
  return label
}

/**
 * 改夹具里那份**门禁脚本自己**：用于"量具塌了"这一类判据 —— 它们的真触发条件是解析器读不出东西，
 * 而那件事没法从输入文件里种出来（`muteBodyNaming` 是同一族的先例）。
 * 锚点按正则给（不是字面量）：字面量会同时命中"被变异的那一行"与"我这个变异函数里的锚点字符串"，
 * 于是命中数天生是 2，守卫会把自己的样本判成"锚点歧义"而停住。
 */
function editFixtureScript(dir, pattern, replacement, label) {
  const script = scriptCopyOf(dir)
  const src = readFileSync(script, 'utf8')
  const hits = [...src.matchAll(new RegExp(pattern.source, pattern.flags.includes('g') ? pattern.flags : `${pattern.flags}g`))].length
  if (hits !== 1) throw new Error(`自证探针失效：夹具脚本里的「${pattern.source}」命中 ${hits} 处（要求恰好 1）—— ${label}`)
  const next = src.replace(pattern, () => replacement)
  if (next === src) throw new Error(`自证探针失效：改夹具脚本这一步是空操作 —— ${label}`)
  writeFileSync(script, next)
  return { [label]: pattern.source }
}

/**
 * 夹具是 `cpSync` 出来的**字节拷贝** ⇒ 在 `core.autocrlf=true` 且没有 `.gitattributes` 的这台机器上，
 * 副本里是 CRLF。跨行锚点必须按**被改文件自己的行尾**落地（写成 `'\n'` 会在检出树上命中 0 处 = 空变异）。
 */
function eolOf(file) {
  return readFileSync(file, 'utf8').includes('\r\n') ? '\r\n' : '\n'
}

/** 往 A 侧文件尾部追加一条探针（幂等：夹具每轮重建，但同一轮里不许种两次）。 */
function appendClientProbe(dir, name, tailSource, label) {
  const target = inFixture(dir, join(REPO, 'apps', 'admin', 'src', 'v2', 'api', 'admin.ts'))
  if (!existsSync(target)) throw new Error(`自证探针失效：夹具里没有 ${rel(target)}，种不下去`)
  const source = readFileSync(target, 'utf8')
  if (source.includes(name)) throw new Error(`自证探针失效：夹具里已经有 ${name}，样本不是幂等的`)
  const nl = eolOf(target)
  writeFileSync(target, [source, `/** 门禁自证探针：${label}。 */`, `export const ${name} = ${tailSource}`, ''].join(nl))
  return { [label]: name }
}

/**
 * 往交付层写一枚只在夹具里存在的 Controller：类级 `@RequestMapping` + 若干方法注解，
 * 形状与真文件一致（"类型声明之前的注解不是一条操作"那条规矩照旧成立）。
 * 用通配 import 是因为这几枚注解由正则扫描认出来，文件本身从不参与编译。
 */
function writeProbeController(dir, name, base, methodLines, label) {
  const target = inFixture(dir, join(SHAPE_ROOT, 'vc160probe', `Vc160Probe${name}Controller.java`))
  mkdirSync(dirname(target), { recursive: true })
  const source = ['package com.feige.v2.web.rest.vc160probe;', '',
    'import org.springframework.web.bind.annotation.*;', '',
    '/** 门禁自证探针文件：只存在于 --selftest 的夹具里。 */', '@RestController',
    `@RequestMapping("${base}")`, `class Vc160Probe${name}Controller {`,
    ...methodLines.map((line) => `  ${line}`), '}', ''].join('\n')
  writeFileSync(target, source)
  return { [label]: `${name}（基路径 ${base}）` }
}

/** 往能力登记表数组头部插一条探针条目（只存在于夹具里；真文件一条没动）。 */
function insertGapEntry(dir, entryLines, label) {
  const file = inFixture(dir, join(REPO, ...CAPABILITY_TS))
  if (!existsSync(file)) throw new Error(`自证探针失效：夹具里没有 ${rel(join(REPO, ...CAPABILITY_TS))}，种不下去`)
  const block = ['', ...entryLines, ''].join(eolOf(file))
  editFixture(file, 'const GAPS: CapabilityGap[] = [', `const GAPS: CapabilityGap[] = [${block}`, label)
  return { [label]: entryLines.find((line) => line.includes('key:'))?.trim() ?? '（没找到键行）' }
}

/**
 * H 段的夹具锚点：`EMITTED` 里**以 `));` 收口的那一条**（`Map.ofEntries(...)` 的闭合由它携带）。
 *
 * <p>不能抄死某个格名：登记表会随着管理端视图增长在末尾续行（V119 渠道保险柜、V120 错误上报、
 * V126 运营推送都是这么加的），一旦原末条不再是末条，三枚自证样本会一起报"锚点挪位"——
 * 那是量具失效，不是判据有牙。这里从磁盘现取整行（含缩进），按形状认末条，注册表再长也不用改。
 */
function emittedTailLine(vocabSource) {
  const lines = vocabSource.split(/\r?\n/)
  for (let index = lines.length - 1; index >= 0; index -= 1) {
    if (/^[ \t]*Map\.entry\("[^"]+", [A-Z0-9_]+\)\);$/.test(lines[index])) return lines[index]
  }
  throw new Error('自证探针失效：出参登记表里找不到以 `));` 收口的 Map.entry 末条（锚点形状变了）')
}

/** 往 EMITTED 的 Map.ofEntries 里插一条登记（插在末条之前，`))` 仍由末条带着闭合）。 */
function insertEmittedEntry(dir, cell, constant, label) {
  const file = inFixture(dir, VOCABULARY_FILE)
  const source = readFileSync(file, 'utf8')
  const nl = eolOf(file)
  const tail = emittedTailLine(source)
  editFixture(file, tail, `            Map.entry("${cell}", ${constant}),${nl}${tail}`, label)
  return { [label]: `Map.entry("${cell}", ${constant})` }
}

/** 摘掉 EMITTED 里的一条登记（连同它那一整行）。 */
function dropEmittedEntry(dir, cell, label) {
  const file = inFixture(dir, VOCABULARY_FILE)
  const source = readFileSync(file, 'utf8')
  const needle = new RegExp(`^[ \\t]*Map\\.entry\\("${cell.replace(/\./g, '\\.')}", \\w+\\),\\r?\\n`, 'm')
  const hits = [...source.matchAll(new RegExp(needle.source, 'gm'))].length
  if (hits !== 1) throw new Error(`自证探针失效：登记 "${cell}" 在夹具里命中 ${hits} 处（要求恰好 1）`)
  writeFileSync(file, source.replace(needle, ''))
  return { [label]: cell }
}

/**
 * 往 rest/admin 里种一枚"只有 H 段的调用点扫描看得见"的探针。
 *
 * 形状在 `ba57e2c7..9389610e` 这一刀之后必须跟着变：L8 把调用点从"文件里出现过 `requireEmitted("键"`"
 * 收紧成**发射点**（`new XxxRow(...)` 的实参区间之内）才算数 —— 这正是第二刀要抓的"一处接闸 + 一处裸发"。
 * 于是我第一版的探针（把闸门写在一个普通 `static` 方法的 `return` 上）今天**结构上就读不到了**：
 * 样本会以"判据没响"的形式红，而那枚判据其实是好的。改成一枚自建记录 + 构造点里过闸。
 *
 * 记录的分量名故意取一个契约里绝不存在的（`vc160GhostCell`）：第二刀按"分量集 ⊆ 行属性集"把
 * Java 形状反查成契约行，若我叫它 `state`，这枚假形状就会被算进真行的发射面，
 * 顺带替 `EMIT_SITE_NO_GATE` 造出一条与本样本无关的红。
 */
function writeAdminProbeCallsite(dir, cell, mode) {
  const target = inFixture(dir, join(ADMIN_REST_DIR, 'Vc160ProbeEmissionCallsite.java'))
  if (existsSync(target)) throw new Error(`自证探针失效：夹具里已经有 ${rel(target)}，样本不是幂等的`)
  const call = mode === 'omit' ? 'emitOrOmit' : 'requireEmitted'
  const source = ['package com.feige.v2.web.rest.admin;', '',
    '/** 门禁自证探针文件：只存在于 --selftest 的夹具里，没有任何 @*Mapping。 */',
    'record Vc160ProbeGhostRow(String vc160GhostCell) {',
    '    static Vc160ProbeGhostRow of(String raw) {',
    `        return new Vc160ProbeGhostRow(AdminStateVocabulary.${call}("${cell}", raw));`,
    '    }', '}', ''].join('\n')
  writeFileSync(target, source)
  return { 种入调用点: `${cell}（${call}，构造点内）` }
}

/**
 * 往 rest/admin 种一枚**只活在夹具里**的"发射面"文件：内容是调用方给定的行，
 * 用途是让第二/三/四刀看见（或看不见）一枚 record / 一处 `new X(...)`，而不必去改真控制器。
 *
 * 为什么宁种不剪：第二刀以后，改真文件里的一处闸调用会同时挪动第一刀（有没有调用点）、
 * 第三刀（槽位对得上吗）、第四刀（倍率从哪来）三张分母，一条样本要背上"另外两刀为什么不许响"
 * 的举证责任。种在探针文件里，形状是我自己定的，别的行的读数一格不动。
 *
 * 这些文件从不参与编译（与 `writeProbeController` 同一前提），但**必须语法形状像样**：
 * 判据读的就是括号配平与分量表，写成编译不过的碎块会让样本量到的是"解析器认得的形状"而不是缺陷。
 */
function writeAdminFaceProbe(dir, name, bodyLines, label) {
  const target = inFixture(dir, join(ADMIN_REST_DIR, `Vc160Probe${name}.java`))
  if (existsSync(target)) throw new Error(`自证探针失效：夹具里已经有 ${rel(target)}，样本不是幂等的`)
  const source = ['package com.feige.v2.web.rest.admin;', '',
    '/** 门禁自证探针文件：只存在于 --selftest 的夹具里，没有任何 @*Mapping。 */',
    ...bodyLines, ''].join('\n')
  writeFileSync(target, source)
  return { [label]: `Vc160Probe${name}.java` }
}

const F_MUTATIONS = {
  /** 下拉顺序与契约枚举对调一格：F 段把顺序也算作契约的一部分（它就是显示顺序）。 */
  swapContentDomainOrder(dir) {
    const f = inFixture(dir, join(REPO, ...FORMAT_TS))
    if (!existsSync(f)) throw new Error('自证探针失效：夹具里没有 format.ts')
    editFixture(f,
      "'DRAFT', 'UNDER_REVIEW', 'PUBLISHED', 'HIDDEN', 'DELETED', 'ARCHIVED',",
      "'UNDER_REVIEW', 'DRAFT', 'PUBLISHED', 'HIDDEN', 'DELETED', 'ARCHIVED',",
      'CONTENT_STATE_DOMAIN 前两格对调')
    return { 打乱前端下拉顺序: 'CONTENT_STATE_DOMAIN' }
  },
  /** 把两枚下拉数组都改成"不再是 export 的字面量数组"：单条 missing 不会动覆盖度地板（差一格），两条才塌。 */
  dropTwoDomainArrays(dir) {
    const f = inFixture(dir, join(REPO, ...FORMAT_TS))
    if (!existsSync(f)) throw new Error('自证探针失效：夹具里没有 format.ts')
    editFixture(f, 'export const CONTENT_STATE_DOMAIN', 'const CONTENT_STATE_DOMAIN_MOVED_AWAY', 'CONTENT 数组改名')
    editFixture(f, 'export const ANNOUNCEMENT_STATE_DOMAIN', 'const ANNOUNCEMENT_STATE_DOMAIN_MOVED_AWAY', 'ANNOUNCEMENT 数组改名')
    return { 摘掉两枚下拉数组: 'CONTENT_STATE_DOMAIN + ANNOUNCEMENT_STATE_DOMAIN' }
  },
  /** 整份前端值域文件没了：这必须是"读不到"，不许塌成"零项对账也算过"。 */
  deleteFormatFile(dir) {
    const f = inFixture(dir, join(REPO, ...FORMAT_TS))
    if (!existsSync(f)) throw new Error('自证探针失效：夹具里没有 format.ts')
    rmSync(f)
    return { 删除前端值域文件: rel(join(REPO, ...FORMAT_TS)) }
  },
  /** 给一条没登记的管理端列表路由加上 state 查询参数：F 段必须发现"清单被人为缩小"。 */
  registerNewStateParam(dir) {
    const f = inFixture(dir, CONTRACT)
    const src = readFileSync(f, 'utf8')
    const anchor = 'operationId: adminListCourses'
    if (src.split(anchor).length - 1 !== 1) throw new Error('自证探针失效：adminListCourses 锚点不唯一')
    const at = src.indexOf(anchor)
    const nl = eolOf(f)
    const paramsAt = src.indexOf(`      parameters:${nl}`, at)
    if (paramsAt < 0) throw new Error('自证探针失效：adminListCourses 之后找不到 parameters 块')
    const inject = ['      parameters:', '        - name: state', '          in: query', '          required: false',
      "          schema: { $ref: '#/components/schemas/AdminContentState' }", ''].join(nl)
    writeFileSync(f, `${src.slice(0, paramsAt)}${inject}${src.slice(paramsAt + `      parameters:${nl}`.length)}`)
    return { '新注册一条带 state 的管理端路由': 'GET /api/v2/admin/courses' }
  },
  /** 契约里新加一枚 Admin*State 枚举，但前端没有对应下拉、也没登记"为什么可以没有"。 */
  addUnpairedStateEnum(dir) {
    const f = inFixture(dir, CONTRACT)
    editFixture(f, '    AdminContentState:',
      ['    AdminProbeState:', '      type: string', '      enum: [PROBE_A, PROBE_B]', '    AdminContentState:'].join(eolOf(f)), '插入 AdminProbeState 枚举')
    return { 新增未配对枚举: 'AdminProbeState' }
  },
  /** 已登记路由把 state 查询参数摘掉：清单里那条就此空转。 */
  dropContentStateParam(dir) {
    const f = inFixture(dir, CONTRACT)
    const block = ['        - name: state', '          in: query', '          required: false',
      "          schema: { $ref: '#/components/schemas/AdminContentState' }", ''].join(eolOf(f))
    editFixture(f, block, '', '摘掉 GET /api/v2/admin/contents 的 state 参数')
    return { '摘掉已登记路由的 state 参数': 'GET /api/v2/admin/contents' }
  },
  /** 筛选侧改指到另一枚枚举：筛选与响应各说一套，页面会显出一个永远筛不中的值。 */
  repointContentStateRef(dir) {
    const f = inFixture(dir, CONTRACT)
    editFixture(f, "          schema: { $ref: '#/components/schemas/AdminContentState' }",
      "          schema: { $ref: '#/components/schemas/AdminAuditFilterState' }", 'contents#state 改指 AdminAuditFilterState')
    return { 筛选侧与响应侧分家: 'GET /api/v2/admin/contents#state → AdminAuditFilterState' }
  },
  /** 把 state 查询参数从 $ref 退回裸 string：这是这一格最省事的退化方式，必须当场响。 */
  degradeContentStateParam(dir) {
    const f = inFixture(dir, CONTRACT)
    editFixture(f, "          schema: { $ref: '#/components/schemas/AdminContentState' }",
      '          schema: { type: string }', 'contents#state 退回裸 string')
    return { 筛选侧失去取值域: 'GET /api/v2/admin/contents#state' }
  },
  /**
   * 契约里一枚枚举**整体改名**（声明 + 所有 $ref 一起改，所以不会留下悬空引用）。
   * 为什么改全部而不是只改声明：只改声明会顺带触发 UNRESOLVABLE，那条判据会替这段"多抓一次"，
   * 就等于把四张清单各自的功劳记在一个上。这里要量的是：引用侧完全自洽时，**四张清单是否各自都能独立发现**。
   */
  renamePageStateEnum(dir) {
    const f = inFixture(dir, CONTRACT)
    const text = readFileSync(f, 'utf8')
    const hits = text.split('AdminPageState').length - 1
    if (hits < 2) throw new Error(`自证探针失效：契约里 AdminPageState 只出现 ${hits} 处（声明+$ref 至少两处，否则这一刀没碰到引用侧）`)
    writeFileSync(f, text.split('AdminPageState').join('AdminPageRenamedState'))
    return { 契约枚名整体改掉: `AdminPageState → AdminPageRenamedState（${hits} 处）` }
  },
  /** 子集路由的响应侧多出一格、又没登记"为什么筛不了"：ADMIN_PARAM_SUBSET_PAIRS 那条 extras 就是为它设的。 */
  addUndeclaredAuditState(dir) {
    const f = inFixture(dir, CONTRACT)
    editFixture(f, '          enum: [APPLIED, DENIED, FAILED, UNKNOWN]',
      '          enum: [APPLIED, DENIED, FAILED, UNKNOWN, PROBE_EXTRA]', 'AuditLog.state 多出一格未登记的值')
    return { 响应侧多出一格: 'AuditLog.state += PROBE_EXTRA' }
  },
  /**
   * **只**给枚名加后缀（声明与所有 `$ref` 一起改）之外的另一种切法：改声明、留着引用。
   * 为什么两条都要：整体改名那一刀（S30）里 `$ref` 全部跟得上 ⇒ `STATE_DOMAIN_UNRESOLVABLE` 根本不响，
   * 于是"引用悬空"这一格永远没有样本喂 —— 规则覆盖率探针（`probe-rule-coverage.cjs`）第一次跑就点到它。
   */
  danglingPageStateRef(dir) {
    const f = inFixture(dir, CONTRACT)
    const text = readFileSync(f, 'utf8')
    const refs = text.split("/components/schemas/AdminPageState'").length - 1
    if (refs < 1) throw new Error(`自证探针失效：契约里没有指向 AdminPageState 的 $ref（${refs} 处）⇒ 这一刀无从触发悬空`)
    editFixture(f, '    AdminPageState:', '    AdminPageStateMovedAway:', '只改枚名声明、留着 $ref')
    return { 枚举声明改名而引用不动: `AdminPageState（$ref 残留 ${refs} 处）` }
  },
  /**
   * F 段那条**不叫 state** 的登记（`GET /api/v2/admin/users#verification`）：契约把参数撤走、
   * 清单留着。这一刀同时打塌三格（PAIR_STALE 点名、派生侧 STALE、compared 掉到地板下），
   * 三条都是真信号：一条登记失效本来就该在三个方向上各自说话。
   */
  dropUsersEnumParam(dir) {
    const f = inFixture(dir, CONTRACT)
    editFixture(f, enumParamYaml(eolOf(f), 'verification', VERIFICATION_STATUS_REF), '',
      '摘掉 GET /api/v2/admin/users#verification 的参数声明')
    return { 撤走已登记的枚举入参: 'GET /api/v2/admin/users#verification' }
  },
  /**
   * 响应侧把那枚共用枚举**内联抄一份**，取值一格不差。
   * 为什么单独一刀：判据钉的是"同一枚"而不是"同一套值"——两份内容相同的内联枚举会各自漂移，
   * 那正是 §62 的成因；把值改坏只能量到 DRIFT，量不到"引用身份丢了"。
   */
  inlineUserVerificationRow(dir) {
    const f = inFixture(dir, CONTRACT)
    const nl = eolOf(f)
    const tail = '        status: { type: string, enum: [ACTIVE, DISABLED, DELETED] }'
    editFixture(f, ['        verification: { $ref: \'#/components/schemas/VerificationStatus\' }', tail].join(nl),
      ['        verification: { type: string, enum: [UNVERIFIED, PENDING, VERIFIED, REJECTED, EXPIRED, REVOKED] }', tail].join(nl),
      'AdminUserRecord.verification 改抄一份同值内联枚举')
    return { 响应侧不再是同一枚枚举: 'AdminUserRecord.verification → 同值内联枚举' }
  },
  /** 能按它筛的那一格不再恒下发：页面就得为"服务端到底发没发"再猜一次。 */
  dropUserVerificationRequired(dir) {
    const f = inFixture(dir, CONTRACT)
    editFixture(f, 'required: [userId, tenantId, role, verification, status, registeredAt]',
      'required: [userId, tenantId, role, status, registeredAt]', '把 verification 从 AdminUserRecord.required 摘掉')
    return { 筛选入参所在格不再恒下发: 'AdminUserRecord.required -= verification' }
  },
  /** 一枚枚举被登记成筛选值域、却没有配套的前端下拉数组：值域链路断在最前面那一跳。 */
  dropVerificationDomainPair(dir) {
    const script = scriptCopyOf(dir)
    const src = readFileSync(script, 'utf8')
    const pattern = /^ {2}\['VerificationStatus', 'VERIFICATION_STATUS_DOMAIN'\],\r?\n/gm
    const hits = [...src.matchAll(pattern)].length
    if (hits !== 1) throw new Error(`自证探针失效：ADMIN_DOMAIN_PAIRS 的 VerificationStatus 行命中 ${hits} 处（要求恰好 1）`)
    writeFileSync(script, src.replace(pattern, () => ''))
    return { 摘掉一枚枚举与下拉的配对: "ADMIN_DOMAIN_PAIRS -= ['VerificationStatus', 'VERIFICATION_STATUS_DOMAIN']" }
  },
  /** 契约里新出现一枚带枚举值域的管理端查询参数，而清单没有它：这枚下拉从此没人对账。 */
  addUndeclaredEnumParamToContents(dir) {
    const f = inFixture(dir, CONTRACT)
    const nl = eolOf(f)
    const anchor = "          schema: { $ref: '#/components/schemas/AdminContentState' }"
    editFixture(f, anchor, anchor + nl + enumParamYaml(nl, 'verification', VERIFICATION_STATUS_REF),
      '给 GET /api/v2/admin/contents 加一枚未登记的枚举入参')
    return { 新接一枚枚举筛选却没登记: 'GET /api/v2/admin/contents#verification' }
  },
  /**
   * 已登记的枚举入参退回裸 string。
   * 与上面那一刀的分工：撤参数（dropUsersEnumParam）量的是"参数没了"，这一刀量的是
   * "参数还在、值域形状没了"——后者更省事也更常发生（改一行 schema 就够），所以两条都要。
   */
  degradeUsersEnumParam(dir) {
    const f = inFixture(dir, CONTRACT)
    const nl = eolOf(f)
    editFixture(f, enumParamYaml(nl, 'verification', VERIFICATION_STATUS_REF),
      enumParamYaml(nl, 'verification', '{ type: string }'),
      'users#verification 的 $ref 退回裸 string')
    return { 已登记的枚举入参失去值域: 'GET /api/v2/admin/users#verification → type: string' }
  },
}

/**
 * G 段（契约查询参数 ⇄ 处理器读没读 ⇄ 能力登记表）是 L8 在 `d4df1f07` 一侧整段并进来的：
 * 18 枚规则 ID 进来时一条承重样本都没有，与 §十八 的 F 段同形。补样本归 L7（自证段在本文件里）。
 *
 * 三边各自都能被打破，所以变异也分三处落点：契约（参数形状）、Java 处理器（读没读）、
 * 能力登记表（登记与实现是否互相咬合）。全部只改夹具副本，且锚点必须恰好命中 1 处。
 */
const G_MUTATIONS = {
  /** 参数表里一枚 $ref 落不到节点：这必须是"读不出"，不许当成"契约没声明这枚参数"。 */
  gParamUnresolvable(dir) {
    const f = inFixture(dir, CONTRACT)
    const nl = eolOf(f)
    const from = enumParamYaml(nl, 'verification', VERIFICATION_STATUS_REF)
      + enumParamYaml(nl, 'keyword', '{ type: string, maxLength: 64 }')
    editFixture(f, from, ['        - $ref: \'#/components/parameters/Vc160ProbeMissingParam\'', ''].join(nl),
      '把 users 的 keyword 换成一枚悬空 $ref')
    return { 参数$ref落不到节点: 'GET /api/v2/admin/users → #/components/parameters/Vc160ProbeMissingParam' }
  },
  /**
   * 同一枚判据的**另一条出口**：参数解析得出来、却没有 `name`。
   * 为什么两条都要：`QUERY_PARAM_UNRESOLVABLE` 在源码里是两次 `fail`，一刀只摘得掉一处 ——
   * 只喂悬空 $ref 那一格的话，"没有 name"那一处至死没人证明过它会响。
   */
  gParamWithoutName(dir) {
    const f = inFixture(dir, CONTRACT)
    const nl = eolOf(f)
    // 锚点带上前一枚参数：`keyword` 那四行在 users 与 contents 两条路由上一模一样（命中 2 处），
    // 而 verification 那一格全契约只有一份。
    const from = enumParamYaml(nl, 'verification', VERIFICATION_STATUS_REF)
      + enumParamYaml(nl, 'keyword', '{ type: string, maxLength: 64 }')
    const to = enumParamYaml(nl, 'verification', VERIFICATION_STATUS_REF)
      + ['        - in: query', '          required: false', '          schema: { type: string }', ''].join(nl)
    editFixture(f, from, to, '把 users 的 keyword 改成没有 name 的查询参数')
    return { 参数没有name: 'GET /api/v2/admin/users 的 keyword 只剩 in/schema' }
  },
  /** 契约声明了参数，处理器的参数表里根本没有它：Spring 收下就丢。 */
  gParamNotDeclared(dir) {
    const f = inFixture(dir, CONTRACT)
    const nl = eolOf(f)
    const anchor = enumParamYaml(nl, 'verification', VERIFICATION_STATUS_REF)
    editFixture(f, anchor, anchor + enumParamYaml(nl, 'vc160Undeclared', '{ type: string }'),
      '给 GET /api/v2/admin/users 加一枚处理器不声明的参数')
    return { 参数表里没有这枚契约参数: 'GET /api/v2/admin/users#vc160Undeclared' }
  },
  /**
   * 收了却没用：把方法体里唯一那处引用换成字面量，标识符就此从体里消失。
   * 为什么动真处理器而不是种一枚探针 Controller：这一格要证的正是"现网那条 users 路由上
   * 真读了 verification 的代码，一旦被摘掉，门禁会响"——种在探针文件里只能证明正则认识一种形状。
   */
  gParamUnbound(dir) {
    const file = inFixture(dir, ADMIN_READ_CONTROLLER)
    if (!existsSync(file)) throw new Error(`自证探针失效：夹具里没有 ${rel(ADMIN_READ_CONTROLLER)}，种不下去`)
    editFixture(file, 'AdminStateVocabulary.requireVerification(verification)',
      'AdminStateVocabulary.requireVerification(null)', 'users() 的方法体不再引用 verification 这个标识符')
    return { 收了参数却不读: 'V2AdminReadController#users(verification)' }
  },
  /** 登记说"服务端不参与筛选"，处理器却真读了它：条目不删，页面就永远退回本地筛。 */
  gGapDead(dir) {
    return insertGapEntry(dir, ['  {', "    key: 'GET /api/v2/admin/users#verification',", "    kind: 'filter',",
      "    notice: '自证探针：这一格服务端其实读了它。'", "    evidence: 'V2AdminReadController#users',", '  },'],
      '把一枚"处理器真读了"的参数登记成 filter 缺口')
  },
  /** 登记的键少了 `GET ` 前缀：页面的退回开关按 `GET 路由#参数` 拼键，这条登记永远匹配不上。 */
  gGapKeyShape(dir) {
    return insertGapEntry(dir, ['  {', "    key: '/api/v2/admin/users#keyword',", "    kind: 'filter',",
      "    notice: '自证探针：键少了方法名。'", "    evidence: '（无）',", '  },'],
      '种一条形状不对的 filter 键')
  },
  /** 登记的键指向一枚契约里已经没有的查询参数（参数被撤走，登记留着）。 */
  gGapStaleParam(dir) {
    return insertGapEntry(dir, ['  {', "    key: 'GET /api/v2/admin/users#vc160GoneParam',", "    kind: 'filter',",
      "    notice: '自证探针：契约里已经没有这枚参数。'", "    evidence: '（无）',", '  },'],
      '种一条指向已消失参数的 filter 登记')
  },
  /** 同上，但断在**路由**那一侧：登记的整条路由在契约里已经不存在（改名/撤路由）。 */
  gGapStaleRoute(dir) {
    return insertGapEntry(dir, ['  {', "    key: 'GET /api/v2/admin/vc160-gone-route#x',", "    kind: 'filter',",
      "    notice: '自证探针：整条路由都不在契约里。'", "    evidence: '（无）',", '  },'],
      '种一条指向已消失路由的 filter 登记')
  },
  /** 能力登记表整个没了：G 段没有第三边，这必须是"读不到"，不许塌成"零条登记也算对账"。 */
  gRegistryMissing(dir) {
    const file = inFixture(dir, join(REPO, ...CAPABILITY_TS))
    if (!existsSync(file)) throw new Error(`自证探针失效：夹具里没有 ${rel(join(REPO, ...CAPABILITY_TS))}`)
    rmSync(file)
    return { 删除能力登记表: rel(join(REPO, ...CAPABILITY_TS)) }
  },
  /** 改了 kind 的引号写法（TS 合法、正则不认）：第三边只剩一半，绝不能按"零条登记"继续判。 */
  gRegistryUnparseable(dir) {
    return insertGapEntry(dir, ['  {', "    key: 'GET /api/v2/admin/users#vc160QuoteProbe',", '    kind: "filter",',
      '    notice: \'自证探针：kind 用了双引号，key+kind 配对解析不到它。\'', "    evidence: '（无）',", '  },'],
      '种一条 kind 形状读不出来的登记')
  },
  /** 方法签名的参数表少一个右括号（截断/合并残留）：读不出来必须点名，不许当作"参数都读了"。 */
  gHandlerUnparseable(dir) {
    return writeProbeController(dir, 'BrokenSig', '/api/v2/vc160-probe-sig',
      ['@GetMapping("/items")', '    public String broken(@RequestParam(required = false) String cursor {',
        '      return cursor;', '    }'], 'GET 处理器的签名读不出来')
  },
  /** 同一条 GET 路由两个处理器：查询参数归谁读，这一段无法裁决。 */
  gHandlerDuplicate(dir) {
    return writeProbeController(dir, 'DuplicateContents', '/api/v2/admin/contents',
      ['@GetMapping', '    public String duplicated() {', '      return "vc160 probe";', '    }'],
      '给 GET /api/v2/admin/contents 种第二个处理器')
  },
  /** 一枚 @RequestParam 连类型带标识符都没有：markers 与 declared 必须对不上账。 */
  gParamDeclUnparseable(dir) {
    return writeProbeController(dir, 'BareRequestParam', '/api/v2/vc160-probe-decl',
      ['@GetMapping("/items")', '    public String bare(@RequestParam) {', '      return "vc160 probe";', '    }'],
      '一枚 @RequestParam 解析不出声明')
  },
  /** 契约声明了一枚管理端查询参数而后端没有处理器：B2 管"实没实现"，这里管"参数去哪了"。 */
  gParamNoHandler(dir) {
    const f = inFixture(dir, CONTRACT)
    const nl = eolOf(f)
    const block = ['  /api/v2/admin/vc160-probe-unbacked:', '    get:', '      operationId: adminListVc160ProbeUnbacked',
      '      parameters:', ...enumParamYaml(nl, 'vc160Unbacked', '{ type: string }').split(nl).slice(0, -1),
      '      responses:', "        '200':", '          description: 门禁自证探针：管理端路由、有查询参数、后端没有处理器',
      ''].join(nl)
    editFixture(f, `paths:${nl}`, `paths:${nl}${block}`, '插一条带查询参数而无人实现的管理端 GET 路由')
    return { 契约有参数而处理器不存在: 'GET /api/v2/admin/vc160-probe-unbacked#vc160Unbacked' }
  },
  /**
   * 处理器收了一枚**契约说不出来的**查询参数：B 段只按路径对账，这样的参数是一个没人审计过的输入面
   * （客户端能传、Spring 会绑、生成的类型与前端下拉都不知道它存在）。动真处理器而不是种探针文件：
   * 反向那一半扫的是"在册管理端路由上的声明"，种一条契约外路由会被 `contractParams` 那层直接跳过。
   */
  gParamUndocumented(dir) {
    const file = inFixture(dir, ADMIN_READ_CONTROLLER)
    const nl = eolOf(file)
    const pad = '                                   '
    const from = `${pad}@RequestParam(required = false) String keyword,${nl}${pad}HttpServletRequest request) {`
    editFixture(file, from,
      `${pad}@RequestParam(required = false) String keyword,${nl}${pad}@RequestParam(required = false) String vc160Undoc,${nl}${pad}HttpServletRequest request) {`,
      '给 users() 加一枚契约里没有的查询参数')
    return { 契约外查询参数: 'GET /api/v2/admin/users#vc160Undoc' }
  },
  /** URI 模板里有 `{id}` 而方法没绑它：那一段路径被静默忽略，任何 id 都拿到同一个结果。 */
  gPathVarUnbound(dir) {
    return writeProbeController(dir, 'PathVarUnbound', '/api/v2/admin/vc160-probe-pathvar-unbound',
      ['@GetMapping("/{id}")', '    public String unbound() {', '      return "vc160 probe";', '    }'],
      '模板里的 {id} 没有任何参数绑定它')
  },
  /** 绑了 `{id}` 却没有任何分量读它：路径里的这个 id 收了就丢，与"查询参数不参与查询"是同一格缺陷。 */
  gPathVarUnused(dir) {
    return writeProbeController(dir, 'PathVarUnused', '/api/v2/admin/vc160-probe-pathvar-unused',
      ['@GetMapping("/{id}")', '    public String unused(@PathVariable String id) {', '      return "vc160 probe";', '    }'],
      '绑定了 {id} 而方法体里不再引用它')
  },
  /** 绑了 `@PathVariable x` 而模板里没有那一段：Spring 解析不到占位符，真打过来是 500。 */
  gPathVarNotInTemplate(dir) {
    return writeProbeController(dir, 'PathVarStray', '/api/v2/admin/vc160-probe-pathvar-stray',
      ['@GetMapping("/items")', '    public String stray(@PathVariable String id) {', '      return id;', '    }'],
      '绑定了一枚模板里根本不存在的 {id}')
  },
  /** `@PathVariable` 连类型带标识符都没有：markers 与解析出的声明对不上账时必须响。 */
  gPathVarDeclUnparseable(dir) {
    return writeProbeController(dir, 'BarePathVariable', '/api/v2/vc160-probe-pathvar-decl',
      ['@GetMapping("/items")', '    public String bare(@PathVariable) {', '      return "vc160 probe";', '    }'],
      '一枚 @PathVariable 解析不出声明')
  },
  /**
   * 反向那一半**空转**：管理端路由照旧判到（routes>0），而 handlers 里一条管理端处理器都没有 ⇒
   * "0 条契约外参数"这个结论其实是"一条都没看"。
   *
   * 只摘 `rest/admin` 下的映射注解、不用 `stripMappings`：后者把全后端的注解一起摘掉，
   * `handlers.size === 0` 会让整段在更早的地方就跳过，这条判据反而一次都跑不到。
   */
  gReverseEmpty(dir) {
    let touched = 0
    for (const file of walkJava(inFixture(dir, BACKEND_ROOT))) {
      const src = readFileSync(file, 'utf8')
      // 只摘整个后端里的 GET 方法映射；保留类级 @RequestMapping 前缀和其他动词，
      // 让 B 段仍有稳定输入，但 G 反向确实一个 GET 处理器也看不到。
      const next = src
        .replace(/@GetMapping\b(\([^)]*\))?/g, '')
        .replace(/^[ \t]{4,}@RequestMapping\b[^\r\n]*(?:\r?\n)?/gm, '')
      if (next !== src) {
        writeFileSync(file, next)
        touched += 1
      }
    }
    if (touched === 0) throw new Error('自证探针失效：rest/admin 下一条 @*Mapping 都没摘到 ⇒ 这条样本是空操作')
    return { 摘除管理端映射注解: `${touched} 个文件` }
  },
}

/**
 * H 段（管理端出参值域闸）的夹具变异：`ba57e2c7` 一侧整段并进来时**一条承重样本都没有**。
 *
 * 三边各自都能单独断掉，所以每枚判据各占一刀：契约边（openapi.yaml）、登记边
 * （AdminStateVocabulary.EMITTED）、调用点边（rest/admin 里的 requireEmitted/emitOrOmit）
 * 加第四边"前端登记这一格不发"（capability.ts 的 field 类）。
 * 判据本身一条没动 —— 这一段是 L8 写的，本块只补"它真的会响"的证据。
 */
const H_MUTATIONS = {
  /** 200 响应 schema 从 $ref 退回内联对象：值域照旧声明着，可"行 schema 名 + 属性名"这个坐标没了 ⇒ 这一格从分母里消失。 */
  inlineStatsResponseSchema(dir) {
    const f = inFixture(dir, CONTRACT)
    editFixture(f, "              schema: { $ref: '#/components/schemas/AdminStatsOverview' }",
      '              schema: { type: object, properties: { probeScope: { type: string, enum: [CURRENT_TENANT, PLATFORM] } } }',
      '把 stats/overview 的 200 响应 schema 改成内联对象')
    return { 响应行schema内联: 'GET /api/v2/admin/stats/overview → 无名内联对象' }
  },
  /** 管理端前缀写错（这一段注释里自己点名的失效方式）：契约侧一枚格都派生不出来 ⇒ 分母塌，不许读成"没有值域要判"。 */
  bogusAdminScope(dir) {
    return retuneString(dir, 'ADMIN_QUERY_SCOPE', '/api/v2/admin-probe-bogus/')
  },
  /** 出参登记表整个没了：H 段没有第二边。 */
  deleteVocabulary(dir) {
    const file = inFixture(dir, VOCABULARY_FILE)
    if (!existsSync(file)) throw new Error(`自证探针失效：夹具里没有 ${rel(VOCABULARY_FILE)}，删不了`)
    rmSync(file)
    return { 删除出参登记表: rel(VOCABULARY_FILE) }
  },
  /** 登记表末条的 `))` 少一个右括号：`Map.ofEntries(...)` 的配对括号读不出来。 */
  breakEmittedParens(dir) {
    const file = inFixture(dir, VOCABULARY_FILE)
    const tail = emittedTailLine(readFileSync(file, 'utf8'))
    editFixture(file, tail, tail.replace(/\)\);$/, ');'), 'EMITTED 的 Map.ofEntries 少一个右括号')
    return { 配对括号读不出: 'ExportJob.state 那行的 `))` → `)`' }
  },
  /** 常量被套上引号（TS/Java 都还有救，门禁的正则没救）：键与常量配不上对，登记形状不认识的那几条不许静默不参与对账。 */
  unpairedEmittedEntry(dir) {
    return insertEmittedEntry(dir, 'Board.state.probe', '"BOARD_STATE"', '种一条常量带引号的登记')
  },
  /** 登记指向一枚本文件没有定义的常量：值域无从比对，而"闸门里这一格是空的"没人看得见。 */
  emittedConstantGone(dir) {
    const file = inFixture(dir, VOCABULARY_FILE)
    editFixture(file, 'Map.entry("Board.state", BOARD_STATE),', 'Map.entry("Board.state", BOARD_STATE_UNDECLARED),',
      'Board.state 指向一枚本文件没定义的常量')
    return { 登记常量悬空: 'Board.state → BOARD_STATE_UNDECLARED' }
  },
  /** 登记的可选值顺序与契约对调：顺序就是页面下拉的顺序，也是 F 段算进契约的那一格。 */
  boardDomainReordered(dir) {
    const file = inFixture(dir, VOCABULARY_FILE)
    editFixture(file, 'List.of("ACTIVE", "INACTIVE")', 'List.of("INACTIVE", "ACTIVE")', 'BOARD_STATE 两格对调')
    return { 值域顺序漂移: 'Board.state → INACTIVE, ACTIVE' }
  },
  /** 登记了值域而服务端再没有一处调用点：闸门是空的，值仍原样出去。摘真控制器里唯一那一处，而不是删登记。 */
  dropPageTemplateCallsite(dir) {
    const file = inFixture(dir, ADMIN_READ_CONTROLLER)
    editFixture(file, 'AdminStateVocabulary.requireEmitted("PageTemplate.state", row.state(), row.recordId()));',
      'row.state());', 'PageTemplate.state 的下发闸整个没了（登记留在原位）')
    return { 登记未接线: 'PageTemplate.state 在 rest/admin 里再无调用点' }
  },
  /** 必发格走了"域外就省略"的出口：替管理员抹掉一列，而门禁如果只认"过了一个闸"就绿，这一格永远看不出。 */
  useOmitOnRequiredCell(dir) {
    const file = inFixture(dir, ADMIN_READ_CONTROLLER)
    editFixture(file, 'AdminStateVocabulary.requireEmitted("PageTemplate.state"',
      'AdminStateVocabulary.emitOrOmit("PageTemplate.state"', '必发格 PageTemplate.state 改用 emitOrOmit')
    return { 出口模式错: 'PageTemplate.state require → omit' }
  },
  /** 契约新加一枚枚举出参格而登记没跟上：这一格发什么都不判（页面收到契约外的值只会渲染成空白）。 */
  addUnregisteredEmissionCell(dir) {
    const f = inFixture(dir, CONTRACT)
    const nl = eolOf(f)
    editFixture(f, '        truncated: { type: boolean }',
      `        truncated: { type: boolean }${nl}        probeKind: { type: string, enum: [VC160_A, VC160_B] }`,
      '给 AdminStatsOverview 加一枚没登记的枚举格')
    return { 契约新格未登记: 'AdminStatsOverview.probeKind' }
  },
  /** 登记表里留着一格契约已经不是管理端枚举格了（改名/撤格）：闸门继续为一个不存在的坐标判值域。 */
  plantStaleEmittedEntry(dir) {
    return insertEmittedEntry(dir, 'Vc160ProbeGone.state', 'BOARD_STATE', '种一条契约里已经不存在的登记')
  },
  /** rest/admin 里有一处按某个键过闸而登记表没这一格：运行时必然 500，而门禁全绿。 */
  plantUnregisteredCallsite(dir) {
    return writeAdminProbeCallsite(dir, 'Vc160ProbeGhost.state', 'require')
  },
  /** 已过闸的可选格又登记成"根本不发"：两条登记同时作数，将来真出问题时先被读成"已登记的缺口"。 */
  fieldGapOnGatedCell(dir) {
    return insertGapEntry(dir, ['  {', "    key: 'GET /api/v2/admin/feedback#category',", "    kind: 'field',",
      "    notice: '自证探针：这一格其实一直在发。'", "    evidence: 'V2AdminReadController#feedbackView',", '  },'],
      '把一枚已过闸的可选格登记成"不发"')
  },
  /**
   * "登记不发"那一格其实有调用点，而登记表里又没有它：两侧各说一遍。
   * 与 EMIT_CALLSITE_UNREGISTERED 结构上同生（同一条格既没登记、又确实有调用点）⇒
   * 样本把两条一起点名，反向对照则各自摘各自那一处 fail。
   */
  gapConflictOnDroppedEntry(dir) {
    const dropped = dropEmittedEntry(dir, 'Feedback.category', '摘掉 Feedback.category 的登记')
    const gap = insertGapEntry(dir, ['  {', "    key: 'GET /api/v2/admin/feedback#category',", "    kind: 'field',",
      "    notice: '自证探针：登记说不发，服务端却还在发。'", "    evidence: '（无）',", '  },'],
      '给一枚仍有调用点的格登记"不发"')
    return { ...dropped, ...gap }
  },

  // ==================== 第二刀（逐发射点）：`9389610e` 带进来时零样本 ====================
  /** record 的分量表括号配不上（截断/合并残留）：这一格承载不了任何对账，必须判红而不是跳过。 */
  brokenRecordShape(dir) {
    return writeAdminFaceProbe(dir, 'BrokenRecordShape',
      ['record Vc160ProbeBrokenRecordShape(String a,'], '一枚 record 的分量表读不出来')
  },
  /** `new X(` 的实参区间到文件尾都收不回来：那一处发射的槽位读不出来，不能当作"已过闸"。 */
  brokenEmissionSpan(dir) {
    return writeAdminFaceProbe(dir, 'BrokenEmissionSpan',
      ['final class Vc160ProbeBrokenEmissionSpan {',
        '    static Object build(String raw) {',
        '        return new Vc160ProbeBrokenSpanRow(raw, (',
        '    }', '}'], '一处 new 的实参区间括号配不上')
  },
  /** 契约行声明了枚举格而 rest/admin 下没有任何形状是它的子集：逐构造点那一句从此空转。 */
  rowShapeRenamed(dir) {
    editFixture(inFixture(dir, ADMIN_READ_CONTROLLER),
      'public record AdminUserView(String userId, String tenantId, String nickname, String phone, String role,',
      'public record AdminUserView(String userId, String tenantId, String nickname, String phone, String vc160Role,',
      'AdminUserView 的 role 分量改名（视图换了形状）')
    return { 行的唯一载体形状失联: 'AdminUserRecord ⇄ AdminUserView' }
  },
  /** 一枚形状同时服务两张契约行：那句"这一处发射的是哪一格的值"没有答案。 */
  ambiguousShape(dir) {
    return writeAdminFaceProbe(dir, 'AmbiguousRow',
      ['record Vc160ProbeAmbiguousRow(String state) {', '}'], '一枚只写着 state 的形状（多张行都收它）')
  },
  /**
   * 同一枚格在一处接了闸、另一处裸发：第一刀只看"这一格有没有键"，那种分裂全绿（§74.7）。
   * 种一枚自带两处构造点的探针形状，而不是剪真控制器的某一处 —— 剪真处会把第一刀的"有没有调用点"
   * 一起剪掉，样本就得同时背上 EMIT_CELL_NO_CALLSITE 的举证责任。
   *
   * 形状里必须带 `bizType`：2026-10 新增的 DisputeQueueList / DisputeRuling 行同样含
   * `orderId + state`，只靠这两格会让探针同时成为三张行的载体，判据先报 EMIT_SHAPE_AMBIGUOUS
   * 而不是本样本要验的"一处接闸、一处裸发"。`bizType` 只有 AdminOrderRecord 有。
   */
  siteWithoutGate(dir) {
    return writeAdminFaceProbe(dir, 'PairRow',
      ['record Vc160ProbePairRow(String orderId, String bizType, String state) {',
        '    static Vc160ProbePairRow gated(String id, String bizType, String raw) {',
        '        return new Vc160ProbePairRow(id, bizType, AdminStateVocabulary.requireEmitted("AdminOrderRecord.state", raw));',
        '    }',
        '    static Vc160ProbePairRow bare(String id, String bizType, String raw) {',
        '        return new Vc160ProbePairRow(id, bizType, raw);',
        '    }', '}'], '同一枚格一处接闸、另一处裸发')
  },
  /** 闸调用还在、却不再长在这一行的构造点上（换了构造目标）：值仍原样出去。 */
  gateNotOnShape(dir) {
    // 锚点跟着发射点改名走：V2AdminReadController 里这一行的入参已从 to 变为 resolvedTo，
    // 锚点写死旧形会命中 0 处 ⇒ 探针把自己判成失效，而不是把漂移判成红。
    editFixture(inFixture(dir, ADMIN_READ_CONTROLLER),
      'return new StatsOverviewView(resolvedTo, V2Wire.tenant(actor.tenantId()),',
      'return new StatsOverviewViewRenamed(resolvedTo, V2Wire.tenant(actor.tenantId()),',
      'stats 的构造目标改了名（record 声明留在原位）')
    return { 闸门不在发射形状上: 'AdminStatsOverview.scope' }
  },

  // ==================== 第三刀（必发格到场）====================
  /** 给一枚契约说"可以没有"的格接上到场闸：等于替没发生过的事要求出值（§76 那两格正是这一形）。 */
  presentOnOptionalCell(dir) {
    return writeAdminFaceProbe(dir, 'PublishedAtRow',
      ['import java.time.Instant;', '',
        'record Vc160ProbePublishedAtRow(Instant publishedAt) {',
        '    static Vc160ProbePublishedAtRow of(Instant v) {',
        '        return new Vc160ProbePublishedAtRow(',
        '                AdminStateVocabulary.requirePresent("Announcement.publishedAt", v));',
        '    }', '}'], '可选格被 requirePresent 判成必发')
  },
  /**
   * "按声明体认可空"那枚量具塌了：它只对红负责，一旦认不出 helper，"判不了"的面就悄悄变绿。
   * 只能改夹具里那份脚本 —— 现网 rest/admin 下那批 helper 是真在的，删它们会顺带动到别的判据。
   * 锚点写成正则而不是字面量：那一行代码在本函数体里会出现第二次 —— 一次是被变异的那一行，
   * 一次是我自己把它抄在这里当锚点。写成字面量的话命中数天生是 2，守卫会把自己的样本判成"锚点歧义"。
   */
  nullableHelperScanBlind(dir) {
    return editFixtureScript(dir, /names[.]add\(match\[1\]\)/, 'void match[1]',
      '把"按声明体认可空"的量具改成什么都不记')
  },
  /** 必发格的槽位上写着自承可空的读法：值没到场时 non_null 把整键省掉，响应体自己就违约。 */
  presentSiteNullable(dir) {
    return writeAdminFaceProbe(dir, 'NullableTitleRow',
      ['record Vc160ProbeNullableTitleRow(String title) {',
        '    static Vc160ProbeNullableTitleRow of(AdminRow row) {',
        '        return new Vc160ProbeNullableTitleRow(field(row, "title"));',
        '    }', '}'], 'Announcement.title 的槽位写成 field(row, …)')
  },

  // ==================== 第四刀（折算口径三向对账）====================
  /** 折算的单一出处整个没了：三向只剩两向，"0 项红"不作数。 */
  deleteWireFile(dir) {
    const file = inFixture(dir, WIRE_FILE)
    if (!existsSync(file)) throw new Error(`自证探针失效：夹具里没有 ${rel(WIRE_FILE)}，删不了`)
    rmSync(file)
    return { 删除折算出处: rel(WIRE_FILE) }
  },
  /** 发射点按名字调一枚 V2Wire 里没有的方法：代码编得过而量具读不动，那就是量具坏了。 */
  wireMethodNameGone(dir) {
    editFixture(inFixture(dir, join(ADMIN_REST_DIR, 'V2AdminReadController.java')),
      'Integer creditBps = credit == null ? null : V2Wire.creditBps(',
      'Integer creditBps = credit == null ? null : V2Wire.creditBpsRenamed(',
      'creditBps 的供值方法在 V2Wire 里查无此名')
    return { 'V2Wire 方法读不出': 'Course.creditBps → V2Wire.creditBpsRenamed' }
  },
  /** 契约说 ×1000 而 V2Wire 实际乘一万：页面按 ×1000 除回去就把值读偏十倍（§76 那一刀）。 */
  wireMultiplierDrift(dir) {
    editFixture(inFixture(dir, WIRE_FILE),
      ': score.movePointRight(3).stripTrailingZeros().longValueExact();',
      ': score.movePointRight(4).stripTrailingZeros().longValueExact();',
      'scoreBps 的实际倍率从 ×1000 改成 ×10000')
    return { 服务端倍率漂移: 'Rating.scoreBps 契约 ×1000 ⇄ V2Wire ×10000' }
  },
  /** 折算没收进单一出处、视图自己又乘一遍：值域闸看得见"越界没有"，看不见"两处同不同"。 */
  inlineScaleConversion(dir) {
    editFixture(inFixture(dir, join(ADMIN_REST_DIR, 'V2AdminModerationController.java')),
      'V2Wire.scoreBps(rating.score()), rating.id()),',
      'rating.score().movePointRight(3), rating.id()),',
      '处置详情那处不再走 V2Wire，自己写折算算术')
    return { 视图内联折算: 'RatingView(Rating.scoreBps) 槽位里出现 movePointRight' }
  },
  /** 服务端与契约都对了而页面除错数：用户在页面上看到的数就是偏的，后端一切读数全对。 */
  pageDivisorDrift(dir) {
    editFixture(inFixture(dir, join(REPO, 'apps', 'admin', 'src', 'v2', 'views', 'courses', 'index.vue')),
      'formatBps(asRow(row).creditBps, 100)', 'formatBps(asRow(row).creditBps, 1000)',
      '学分那一格的页面除数从 100 改成 1000')
    return { 页面除数漂移: 'courses/index.vue formatBps(creditBps, 1000) vs 契约 ×100' }
  },
  /** 页面换了写法（`formatBps(` 一处不剩）：除数对账的量具塌了，"页面全部一致"那句就成了空话。 */
  pageDivideSyntaxGone(dir) {
    const targets = [join(REPO, 'apps', 'admin', 'src', 'v2', 'views', 'courses', 'index.vue'),
      join(REPO, 'apps', 'admin', 'src', 'v2', 'views', 'ratings', 'index.vue')]
    let touched = 0
    for (const abs of targets) {
      const file = inFixture(dir, abs)
      const src = readFileSync(file, 'utf8')
      const hits = src.split('formatBps(').length - 1
      if (hits === 0) throw new Error(`自证探针失效：${rel(abs)} 里一处 formatBps( 都没有 ⇒ 这条样本的前提变了`)
      writeFileSync(file, src.split('formatBps(').join('readScaled('))
      touched += hits
    }
    return { 页面折算写法改掉: `${touched} 处 formatBps( → readScaled(` }
  },
  /**
   * 服务端那一枚"量具的量具"：V2Wire 的方法还在、名字也对，但体里没有 movePoint*
   * ⇒ 一枚都没比对成功。这一刀必须响，否则"0 项红"与"扫描塌了"同形。
   */
  wireMultiplierUnreadable(dir) {
    const file = inFixture(dir, WIRE_FILE)
    const src = readFileSync(file, 'utf8')
    const next = src.replace('score.movePointRight(3)', 'score.setScale(3)')
      .replace('credit.movePointRight(2)', 'credit.setScale(2)')
    if (next === src) throw new Error('自证探针失效：V2Wire 里那两处 movePointRight 现读不到 ⇒ 这条样本是空操作')
    writeFileSync(file, next)
    return { 服务端一枚都没比对成功: 'scoreBps / creditBps 的方法体不再含 movePoint*' }
  },
}

/**
 * 样本按**当轮实测基线**生成，不把现网数字钉进期望。
 * 先例：上一版把"漂移 3 / 已实现 110"写死在 S7~S9 的常量里，
 * 而别人把 `RESPONSE_DRIFT_MAXIMUM` 合法降到 0（最后三条漂移真被修掉）的那一刻，
 * S8 就从"证明判据有效"变成"证明判据坏了"—— 一条会随交付腐烂的自证等于没有自证。
 */
/**
 * 本门禁"会响的规则 ID"词表：只取 `fail(<list>, 'ID'` 的调用点，与
 * `audit-evidence/VC-160/probe-rule-coverage.cjs` 同一口径（从常量表/注释里捞会把死字符串算进来）。
 * 样本判定要用它来区分"这条期望是一枚判据"还是"只是消息里的字符串"。
 */
const RULE_VOCABULARY = new Set(
  [...readFileSync(SELF_PATH, 'utf8').matchAll(/\bfail\([^,]+,\s*'([A-Z][A-Z0-9_]{3,})'/g)].map((m) => m[1]))

function baselineReadout() {
  const res = spawnSync(process.execPath, [SELF_PATH, '--json'], { cwd: REPO, encoding: 'utf8' })
  let summary
  try {
    summary = JSON.parse(res.stdout).summary
  } catch {
    console.error(`[selftest] 探针失效：取不到基线读数（exit=${res.status}）⇒ 不许在没量到现网形状的情况下判自证通过`)
    console.error(`${res.stdout ?? ''}${res.stderr ?? ''}`.slice(0, 1200))
    process.exit(1)
  }
  return summary
}

function buildSamples(baseline) {
  const drift = baseline.responses.drift
  const implemented = baseline.backend.coverage?.implemented ?? 0
  const unresolved = baseline.client.unresolvedExpressions ?? 0
  const sites = baseline.client.unresolvedSites ?? []
  const notCompared = baseline.bodies.notCompared?.length ?? 0
  const notJudged = baseline.responses.notJudged ?? []
  const descriptors = baseline.client.descriptorCount ?? 0
  const blindDescriptorSite = (baseline.client.descriptorBlind ?? [])[0]?.site ?? ''
  const registered = baseline.registeredContractOnlySites ?? []
  const unbacked = baseline.b2?.unbacked ?? 0
  const samples = [
    { id: 'S1-pristine', note: '真实子树原样拷贝（夹具保真度自检）—— 也是 E 段"比了 + 未判分 = 该比"这条闭合式唯一的断言处（它没法从夹具种出来，只能钉在恒绿样本上，由 M7 反向对照打塌）', mutate: MUTATIONS.pristine, expect: { exit: 0, verdict: 'PASS', mustNotInclude: ['✗', 'SKIP', 'LOST', 'RESPONSE_DENOMINATOR_BROKEN'] } },
    { id: 'S2-backend-unwired', note: `后端 @*Mapping 全摘：覆盖下限登记 ${implemented} 条却扫到 0 条`, mutate: MUTATIONS.stripMappings, expect: { exit: 1, mustInclude: ['BACKEND_COVERAGE_LOST'] } },
    { id: 'S3-unwired-with-e-slack', note: `同 S2 且把 E 棘轮放到 ${drift + 2}（现网漂移 ${drift}）：E 侧留有余量时，B 侧空输入照样必须是 LOST —— 旧版在这里判"通过"`, mutate: (d) => { const m = MUTATIONS.stripMappings(d); Object.assign(m, MUTATIONS.retune('RESPONSE_DRIFT_MAXIMUM', drift + 2)(d)); return m }, expect: { exit: 1, mustInclude: ['BACKEND_COVERAGE_LOST'], mustNotInclude: ['[check-contract-sync] 通过'] } },
    { id: 'S4-shape-root-moved', note: '交付层包重命名 web→rest，Controller 一条没动（旧版在此抛未捕获异常）', mutate: MUTATIONS.moveShapeRoot, expect: { exit: 1, mustInclude: ['SHAPE_SCAN_LOST', '包路径漂移'], mustNotInclude: ['异常'] } },
    { id: 'S5-shape-root-deleted', note: '交付层目录整体删除', mutate: MUTATIONS.deleteShapeRoot, expect: { exit: 1, mustInclude: ['BACKEND_COVERAGE_LOST'] } },
    { id: 'S6-client-missing', note: 'apps/*/src/v2 被清空：A 侧无输入', mutate: MUTATIONS.deleteClients, expect: { exit: 1, mustInclude: ['CLIENT_MISSING'] } },
    { id: 'S7-coverage-floor-bites', note: `覆盖下限抬到 ${implemented + 1}（现网已实现 ${implemented}）：棘轮仍必须响`, mutate: MUTATIONS.retune('BACKEND_COVERAGE_MINIMUM', implemented + 1), expect: { exit: 1, mustInclude: ['BACKEND_COVERAGE_REGRESSION'] } },
    { id: 'S8-response-ratchet-bites', note: `E 棘轮压到 ${drift - 1}（现网漂移 ${drift}）：涨棘轮必须响`, mutate: MUTATIONS.retune('RESPONSE_DRIFT_MAXIMUM', drift - 1), expect: { exit: 1, mustInclude: ['RESPONSE_DRIFT_REGRESSION'] }, onlyIf: drift > 0, skipReason: '现网漂移已归零 ⇒ 无法再往紧里调，这条不适用（不计入分母）' },
    { id: 'S9-stale-allowlist-bites', note: `E 棘轮抬到 ${drift + 1}（现网漂移 ${drift}、比了 ${baseline.responses.compared} 条）：比过之后才许建议改小`, mutate: MUTATIONS.retune('RESPONSE_DRIFT_MAXIMUM', drift + 1), expect: { exit: 1, mustInclude: ['STALE_ALLOWLIST'] } },
    { id: 'S10-greenfield-skip', note: `覆盖下限归零 + 后端全摘 + E 棘轮留 ${drift + 1} 余量 = 交付面尚未起步：只能判 PASS_WITH_SKIP，且**不许**建议改小 E 棘轮（留余量是让这条判据有鉴别力——棘轮为 0 时"零对账也建议改小"那种回归根本没机会说话）`, mutate: (d) => { const m = MUTATIONS.stripMappings(d); Object.assign(m, MUTATIONS.retune('BACKEND_COVERAGE_MINIMUM', 0)(d), MUTATIONS.retune('RESPONSE_DRIFT_MAXIMUM', drift + 1)(d)); return m }, expect: { exit: 0, verdict: 'PASS_WITH_SKIP', mustInclude: ['E 响应体字段：SKIP', 'B 后端：SKIP'], mustNotInclude: ['STALE_ALLOWLIST', '请把 RESPONSE_DRIFT_MAXIMUM 同步改小'] } },
    { id: 'S11-client-unresolved-growth', note: `A 侧未解析上限压到 ${unresolved - 1}（现网 ${unresolved} 处）：盲区变多必须响`, mutate: MUTATIONS.retune('CLIENT_UNRESOLVED_MAXIMUM', unresolved - 1), expect: { exit: 1, mustInclude: ['CLIENT_UNRESOLVED_GROWTH'] }, onlyIf: unresolved > 0, skipReason: '现网未解析调用点已归零 ⇒ 无法再往紧里调，这条不适用（不计入分母）' },
    { id: 'S12-client-unresolved-shrink', note: `A 侧未解析上限抬到 ${unresolved + 1}（现网 ${unresolved} 处）：棘轮留着宽余量时要被建议改小，不许当装饰`, mutate: MUTATIONS.retune('CLIENT_UNRESOLVED_MAXIMUM', unresolved + 1), expect: { exit: 1, mustInclude: ['STALE_ALLOWLIST', '请把 CLIENT_UNRESOLVED_MAXIMUM 同步改小'] } },
    { id: 'S13-blind-spots-named', note: '五处"只报计数"的面必须逐条点名，且行号要被当场证实过（点名为空=守卫退化）', mutate: MUTATIONS.pristine, expect: { exit: 0, mustInclude: [`登记未调用 ${registered.length} 条`, registered[0] ?? '', `A 未解析：${unresolved} 处`, sites[0] ?? '', `A 描述符：${descriptors} 处`, blindDescriptorSite, `D 未对账：${notCompared} 条（${baseline.bodies.checked}+${notCompared}=${baseline.bodies.total}）`, notJudged[0] ?? ''], mustNotInclude: ['行号未证实', 'DENOMINATOR_BROKEN'] }, onlyIf: unresolved > 0 && sites.length === unresolved && notJudged.length === baseline.responses.unresolved && descriptors > 0 && Boolean(blindDescriptorSite) && registered.length === baseline.registeredContractOnly && Boolean(registered[0]), skipReason: '点名集合与计数不是一一对应（或某面已归零）⇒ 这条样本无从推导期望' },
    { id: 'S14-body-naming-lost', note: '把 D 段"后端未映射⇒点名"那一行删掉：既没比上也没点名 ⇒ 分母判据必须响（否则 BODY_DENOMINATOR_BROKEN 是从没被触发过的装饰）', mutate: MUTATIONS.muteBodyNaming, expect: { exit: 1, mustInclude: ['BODY_DENOMINATOR_BROKEN'] } },
    { id: 'S15-wire-drift-bites', note: '交付层里种一条 `long tenantId` 记录：C 段判据此前零样本承重（现网命中 0），既要响、打印行也不许在带着命中时自称 OK', mutate: MUTATIONS.plantWireDrift, expect: { exit: 1, mustInclude: ['TENANT_ID_WIRE_TYPE', 'C 线格式：不 OK'] } },
    { id: 'S16-descriptor-growth-bites', note: `描述符上限压到 ${descriptors - 1}（现网 ${descriptors} 处）：A 的调用抽取看不见的那种写法变多必须响`, mutate: MUTATIONS.retune('CLIENT_DESCRIPTOR_MAXIMUM', descriptors - 1), expect: { exit: 1, mustInclude: ['CLIENT_DESCRIPTOR_GROWTH'] }, onlyIf: descriptors > 0, skipReason: '现网已没有描述符形态调用点 ⇒ 无法再往紧里调，这条不适用（不计入分母）' },
    { id: 'S17-descriptor-shrink-stale', note: `描述符上限抬到 ${descriptors + 1}（现网 ${descriptors} 处）：留着宽余量的棘轮要被建议改小，不许当装饰`, mutate: MUTATIONS.retune('CLIENT_DESCRIPTOR_MAXIMUM', descriptors + 1), expect: { exit: 1, mustInclude: ['STALE_ALLOWLIST', '请把 CLIENT_DESCRIPTOR_MAXIMUM 同步改小'] } },
    { id: 'S18-b2-ceiling-bites', note: `B2 棘轮压到对方注释里写明的目标值 0（现网"契约有、后端无处理器" ${unbacked} 条）：这类路由变多必须响，且响应里要点名`, mutate: MUTATIONS.retune('BACKEND_MISSING_MAXIMUM', 0), expect: { exit: 1, mustInclude: ['BACKEND_MISSING_ABOVE_RATCHET', 'GET /api/v2/ws/chat'] }, onlyIf: unbacked > 0 && (baseline.b2?.ceiling ?? 0) > 0, skipReason: '现网已无此类路由、或棘轮已被合法降到 0 ⇒ 这条样本会成为空操作（不计入分母）' },
    { id: 'S19-b2-unregistered-bites', note: '把 B2 登记里的 ws/chat 整条删掉：契约仍声明、后端仍无处理器、理由没了 ⇒ CONTRACT_UNBACKED 要点名这条路由', mutate: MUTATIONS.dropB2Registration, expect: { exit: 1, mustInclude: ['CONTRACT_UNBACKED', 'GET /api/v2/ws/chat'] } },
    { id: 'S20-b2-stale-registration-bites', note: '往 B2 登记里塞一条契约中不存在的路由：STALE_ALLOWLIST 必须点名它，否则"登记了但早就不作数"没人拦', mutate: MUTATIONS.plantB2Phantom, expect: { exit: 1, mustInclude: ['STALE_ALLOWLIST', '__probe-not-in-contract__'] } },
    { id: 'S21-inuse-unbacked-bites', note: '前端一旦调用一条"后端登记为无处理器"的路由：① A 侧那条免对账登记必须当场失效（两张表不许同时作数），② B 缺口那一行必须点名是哪条。判红本来就成立（量出来的，不是推测的），本轮补的是"只报计数"这半段', mutate: MUTATIONS.plantUnbackedCall, expect: { exit: 1, mustInclude: ['STALE_ALLOWLIST', 'GET /api/v2/ws/chat', 'B 缺口：前端在调而后端未实现 1 条：GET /api/v2/ws/chat'] } },
    // ===== F 段（管理端筛选值域）的承重样本：这一段是 `425d216d` 一侧整段并进来的，进来时零样本 =====
    { id: 'S22-f-domain-drift-bites', note: '前端下拉与契约枚举顺序不一致（顺序就是下拉的显示顺序）：必须点名哪枚数组，并把两侧取值都打出来', mutate: F_MUTATIONS.swapContentDomainOrder, expect: { exit: 1, mustInclude: ['STATE_DOMAIN_DRIFT', 'CONTENT_STATE_DOMAIN', '契约：DRAFT, UNDER_REVIEW', '前端：UNDER_REVIEW, DRAFT'] } },
    { id: 'S23-f-array-missing-bites', note: '两枚下拉数组都不再是导出的字面量数组：逐条点名 + 覆盖度地板必须跟着塌（单条不会撞地板——地板比上限差一格，那一条本卡另记在 handoff §8）', mutate: F_MUTATIONS.dropTwoDomainArrays, expect: { exit: 1, mustInclude: ['STATE_DOMAIN_ARRAY_MISSING', 'CONTENT_STATE_DOMAIN', 'ANNOUNCEMENT_STATE_DOMAIN', 'STATE_DOMAIN_COVERAGE_REGRESSION'] } },
    { id: 'S24-f-source-missing-bites', note: '整份前端值域文件被删：这必须是"读不到"，不许塌成"零项对账也算通过"', mutate: F_MUTATIONS.deleteFormatFile, expect: { exit: 1, mustInclude: ['STATE_DOMAIN_SOURCE_MISSING', 'format.ts'] } },
    { id: 'S25-f-param-unregistered-bites', note: '契约里新出现一条带 state 的管理端列表路由而清单没登记：F 段的分母要**从契约反向派生**，否则删一行清单就能让这一段永久空转', mutate: F_MUTATIONS.registerNewStateParam, expect: { exit: 1, mustInclude: ['STATE_PARAM_UNREGISTERED', '/api/v2/admin/courses'] } },
    { id: 'S26-f-enum-unpaired-bites', note: '契约新加一枚 Admin*State，前端没有下拉、也没登记"为什么可以没有"：必须点名这枚枚举', mutate: F_MUTATIONS.addUnpairedStateEnum, expect: { exit: 1, mustInclude: ['STATE_ENUM_UNPAIRED', 'AdminProbeState'] } },
    { id: 'S27-f-param-stale-bites', note: '已登记的路由把 state 查询参数摘掉了：清单里那条就此空转，必须点名', mutate: F_MUTATIONS.dropContentStateParam, expect: { exit: 1, mustInclude: ['STATE_PARAM_STALE', '/api/v2/admin/contents'] } },
    { id: 'S28-f-side-drift-bites', note: '筛选侧 $ref 改指另一枚枚举：筛选与响应各说一套，页面会显出一个永远筛不中的值', mutate: F_MUTATIONS.repointContentStateRef, expect: { exit: 1, mustInclude: ['STATE_DOMAIN_SIDE_DRIFT', 'GET /api/v2/admin/contents#state', 'AdminContentState'] } },
    { id: 'S29-f-side-missing-bites', note: 'state 查询参数从 $ref 退回裸 string：筛选侧失去取值域，必须点名是哪条路由的哪一侧（这一格正是注释里写明的"最省事的退化方式"）', mutate: F_MUTATIONS.degradeContentStateParam, expect: { exit: 1, mustInclude: ['STATE_DOMAIN_SIDE_MISSING', 'GET /api/v2/admin/contents#state'] } },
    { id: 'S30-f-enum-renamed-bites', note: '契约一枚枚举整体改名（声明与 $ref 同改 ⇒ 引用侧自洽）：F 段的四张清单必须**各自**发现——枚举清单、配对清单、参数配对、派生枚举', mutate: F_MUTATIONS.renamePageStateEnum, expect: { exit: 1, mustInclude: ['STATE_ENUM_MISSING', 'STATE_ENUM_PAIR_STALE', 'STATE_ENUM_UNPAIRED', 'STATE_DOMAIN_SIDE_DRIFT'] } },
    { id: 'S31-f-subset-extra-value-bites', note: '子集路由（audit-logs）响应侧多出一格又没写进 extras：这一格能读到却永远筛不中，必须点名多出来的是哪个值', mutate: F_MUTATIONS.addUndeclaredAuditState, expect: { exit: 1, mustInclude: ['STATE_DOMAIN_SIDE_DRIFT', 'PROBE_EXTRA', '与登记不符'] } },
    { id: 'S32-f-dangling-ref-bites', note: '枚名声明改掉、$ref 不跟着改（契约砍状态时最容易这么切）：解析不到必须点名"哪一侧的引用指向了不存在的位置"，不许退回"没得比"', mutate: F_MUTATIONS.danglingPageStateRef, expect: { exit: 1, mustInclude: ['STATE_DOMAIN_UNRESOLVABLE', '/api/v2/admin/pages#state'] } },
    { id: 'S33-client-unbound-bites', note: '前端调一条契约里没有的路径：A 侧断链必须点名是哪条（同一处字面量也会被兜底判据点到，两条各管一侧）', mutate: MUTATIONS.plantClientUnbound, expect: { exit: 1, mustInclude: ['CLIENT_UNBOUND', '/api/v2/vc160-probe-unbound'] } },
    { id: 'S34-client-verb-mismatch-bites', note: '路径存在而动词不存在（把只有 GET/POST 的路由写成 PATCH）：契约允许的动词集合要打出来', mutate: MUTATIONS.plantClientVerbMismatch, expect: { exit: 1, mustInclude: ['CLIENT_METHOD_MISMATCH', '/api/v2/admin/contents'] } },
    { id: 'S35-client-offcontract-literal-bites', note: '契约外路径字面量不在调用位（常量表里的 URL、测试夹具）：兜底判据单独响，否则"没被抽成调用"就等于不存在', mutate: MUTATIONS.plantOffContractLiteral, expect: { exit: 1, mustInclude: ['CLIENT_UNBOUND_LITERAL', '/api/v2/vc160-probe-literal'] } },
    { id: 'S36-backend-bad-prefix-bites', note: '类级前缀写成 /api/（v1 形状）：必须点名解析成了什么路径，否则"少了一条路由"与"扫错根"同形', mutate: MUTATIONS.plantBackendBadPrefix, expect: { exit: 1, mustInclude: ['BACKEND_BAD_PREFIX', '/api/vc160-probe'] } },
    { id: 'S37-backend-undocumented-bites', note: '后端有条路由而契约没声明（前缀对、路径没人写过）：这就是"实现跑在契约前面"', mutate: MUTATIONS.plantBackendUndocumented, expect: { exit: 1, mustInclude: ['BACKEND_UNDOCUMENTED', '/api/v2/vc160-probe/missing'] } },
    { id: 'S38-backend-verb-mismatch-bites', note: '路径在契约里而动词不在（契约 GET/POST、代码 DELETE）：只比路径的写法抓不到这一格', mutate: MUTATIONS.plantBackendVerbMismatch, expect: { exit: 1, mustInclude: ['BACKEND_METHOD_MISMATCH', 'DELETE /api/v2/admin/contents'] } },
    { id: 'S39-backend-unparseable-bites', note: '注解少一个右括号（合并残留/截断）：必须说"解析不了"——退回空串会让那条路由静默从分母里消失', mutate: MUTATIONS.plantBackendUnparseable, expect: { exit: 1, mustInclude: ['BACKEND_UNPARSEABLE', 'Vc160ProbeUnparseableController.java'] } },
    { id: 'S40-contract-unconsumed-bites', note: '契约凭空多一条谁都没接的操作：既无前端调用也无登记理由（同一条也会被 B2 判"后端无处理器"，两条各管一侧，这里只钉前者）', mutate: MUTATIONS.plantOrphanContractOperation, expect: { exit: 1, mustInclude: ['CONTRACT_UNCONSUMED', '/api/v2/vc160-probe-orphan'] } },
    // ---- F 段第二条腿：`ADMIN_ENUM_PARAM_PAIRS`（不叫 state 的枚举入参）。L8 在 d4df1f07 一侧并进来时零样本。 ----
    { id: 'S41-f-enum-param-stale-bites', note: '已登记的枚举入参被从契约里整条撤走而清单没删：登记空转必须点名是哪条路由哪一枚参数（这一刀顺带打塌派生侧 STALE 与覆盖度地板，三条各管一个方向）', mutate: F_MUTATIONS.dropUsersEnumParam, expect: { exit: 1, mustInclude: ['ENUM_PARAM_PAIR_STALE', 'GET /api/v2/admin/users#verification'] } },
    { id: 'S42-f-enum-side-drift-bites', note: '响应侧把共用枚举**内联抄一份**（取值一格不差）：判"同一枚"而不是"同一套值"，否则两份内联枚举各抄各的、筛得出的值读不回来', mutate: F_MUTATIONS.inlineUserVerificationRow, expect: { exit: 1, mustInclude: ['ENUM_PARAM_SIDE_DRIFT', 'AdminUserRecord.verification', '不是 $ref 到 VerificationStatus 本身'] } },
    { id: 'S43-f-enum-row-not-required-bites', note: '能按它筛的那一格从 required 里摘掉：页面就得为"服务端到底发没发这一格"再猜一次', mutate: F_MUTATIONS.dropUserVerificationRequired, expect: { exit: 1, mustInclude: ['ENUM_PARAM_ROW_NOT_REQUIRED', 'AdminUserRecord.verification'] } },
    { id: 'S44-f-enum-domain-unpaired-bites', note: '一枚枚举被登记成筛选值域、却没有配套的前端下拉数组（把 ADMIN_DOMAIN_PAIRS 那行删掉即复现）：链路断在最前面那一跳', mutate: F_MUTATIONS.dropVerificationDomainPair, expect: { exit: 1, mustInclude: ['ENUM_PARAM_DOMAIN_UNPAIRED', '没有配对应的前端下拉数组'] } },
    { id: 'S45-f-enum-param-unregistered-bites', note: '契约里新出现一枚带枚举值域的管理端查询参数而清单没有它：F 段的分母要**从契约反向派生**，否则"新接一枚枚举筛选"就是暗路（同一枚参数 G 段也会报"没人读"，两段各管一侧）', mutate: F_MUTATIONS.addUndeclaredEnumParamToContents, expect: { exit: 1, mustInclude: ['ENUM_PARAM_UNREGISTERED', '/api/v2/admin/contents#verification'] } },
    { id: 'S46-f-enum-param-shape-lost-bites', note: '已登记的枚举入参退回裸 string：参数还在、值域形状没了。派生侧（STALE）与身份侧（SIDE_DRIFT）必须**各自**发现——只钉一条等于把另一条的贡献记成一个', mutate: F_MUTATIONS.degradeUsersEnumParam, expect: { exit: 1, mustInclude: ['ENUM_PARAM_STALE', 'ENUM_PARAM_SIDE_DRIFT', '改名或撤参数都要同步清单'] } },
    // ---- G 段：契约查询参数 ⇄ 处理器读没读 ⇄ 能力登记表（L8 在 d4df1f07 整段并进来，18 枚判据零样本） ----
    { id: 'S47-g-param-unresolvable-bites', note: '参数表里一枚 $ref 落不到节点：这必须是"读不出"，不许当成"契约没声明这枚参数"而让整条路由从分母里消失', mutate: G_MUTATIONS.gParamUnresolvable, expect: { exit: 1, mustInclude: ['QUERY_PARAM_UNRESOLVABLE', 'GET /api/v2/admin/users', '落不到节点'] } },
    { id: 'S48-g-param-not-declared-bites', note: '契约声明了参数而处理器的参数表里根本没有它：Spring 收下就丢，管理员看到的是"筛了，没变化"。要把在册的那几枚一起打出来', mutate: G_MUTATIONS.gParamNotDeclared, expect: { exit: 1, mustInclude: ['QUERY_PARAM_NOT_DECLARED', 'vc160Undeclared', '参数表里没有这一枚'] } },
    { id: 'S49-g-param-unbound-bites', note: '处理器收了 verification 却把方法体里唯一那处引用换成常量：标识符从体里消失 ⇒ 必须点名是哪一个方法收了没读（动真处理器而不是种探针文件，证的正是"现网这条路由上真读了"）', mutate: G_MUTATIONS.gParamUnbound, expect: { exit: 1, mustInclude: ['QUERY_PARAM_UNBOUND', '/api/v2/admin/users#verification', '收了它却没用'] } },
    { id: 'S50-g-gap-dead-bites', note: '登记说"服务端不参与筛选"而处理器其实真读了它（§70 的成因）：条目不删，页面会永远挂着本地谓词和"本地筛选"说明', mutate: G_MUTATIONS.gGapDead, expect: { exit: 1, mustInclude: ['QUERY_GAP_DEAD', 'users#verification', '方法体里真的读了它'] } },
    { id: 'S51-g-gap-key-shape-bites', note: '登记键少了 `GET ` 前缀：页面按 `GET 路由#参数` 拼键，这条登记永远匹配不上——形状不合约定的键不许静默放行', mutate: G_MUTATIONS.gGapKeyShape, expect: { exit: 1, mustInclude: ['QUERY_GAP_KEY_SHAPE', '键 /api/v2/admin/users#keyword'] } },
    { id: 'S52-g-gap-stale-param-bites', note: '登记指向一枚契约里已经没有的查询参数：不删的话页面的本地谓词永远挂着（参数那一侧断）', mutate: G_MUTATIONS.gGapStaleParam, expect: { exit: 1, mustInclude: ['QUERY_GAP_STALE', 'vc160GoneParam', '已经没有这枚查询参数'] } },
    { id: 'S53-g-gap-stale-route-bites', note: '同上但断在**路由**那一侧：登记的整条路由不在契约里（改名/撤路由），这一支的文案与判法都不同，得单独有样本', mutate: G_MUTATIONS.gGapStaleRoute, expect: { exit: 1, mustInclude: ['QUERY_GAP_STALE', 'vc160-gone-route', '登记的是筛选缺口'] } },
    { id: 'S54-g-registry-missing-bites', note: '能力登记表整个没了：G 段没有第三边，这必须是"读不到"，不许塌成"零条登记也算对账通过"', mutate: G_MUTATIONS.gRegistryMissing, expect: { exit: 1, mustInclude: ['QUERY_REGISTRY_MISSING', 'capability.ts', '没有第三边可对账'] } },
    { id: 'S55-g-registry-unparseable-bites', note: 'kind 换成双引号（TS 照样合法）：key 与 kind 的配对少一条 ⇒ 必须响，且要把**对不上的那条键**点出来——只报"30 条 key、29 条配对"等于让人挨条翻登记表', mutate: G_MUTATIONS.gRegistryUnparseable, expect: { exit: 1, mustInclude: ['QUERY_REGISTRY_UNPARSEABLE', 'vc160QuoteProbe', '对不上的键'] } },
    { id: 'S56-g-handler-unparseable-bites', note: 'GET 处理器的参数表少一个右括号（截断/合并残留）：读不出来必须点名哪个文件哪条路由，绝不等"这一格没有参数要判"', mutate: G_MUTATIONS.gHandlerUnparseable, expect: { exit: 1, mustInclude: ['QUERY_HANDLER_UNPARSEABLE', 'Vc160ProbeBrokenSigController.java', '/api/v2/vc160-probe-sig/items'] } },
    { id: 'S57-g-handler-duplicate-bites', note: '同一条 GET 路由两个处理器：查询参数到底归谁读，这一段无法裁决 ⇒ 不许拿其中一个当"都判过了"', mutate: G_MUTATIONS.gHandlerDuplicate, expect: { exit: 1, mustInclude: ['QUERY_HANDLER_DUPLICATE', 'GET /api/v2/admin/contents 有两个 GET 处理器'] } },
    { id: 'S58-g-param-decl-unparseable-bites', note: '一枚 @RequestParam 连类型带标识符都没有：markers 与 declared 对不上账时必须响——形状外的那几枚会被读成"没人读"或"读了却没声明"，两种都是假结论', mutate: G_MUTATIONS.gParamDeclUnparseable, expect: { exit: 1, mustInclude: ['QUERY_PARAM_DECL_UNPARSEABLE', 'Vc160ProbeBareRequestParamController.java', '只解析出 0 条声明'] } },
    { id: 'S59-g-param-no-handler-bites', note: '契约声明了管理端查询参数而后端没有处理器：B2 管"这条路由实没实现"，这里管"参数去哪了"，缺一条就会留下一个无人认领的未判分', mutate: G_MUTATIONS.gParamNoHandler, expect: { exit: 1, mustInclude: ['QUERY_PARAM_NO_HANDLER', '/api/v2/admin/vc160-probe-unbacked'] } },
    { id: 'S60-g-param-nameless-bites', note: '同一枚判据的另一条出口：参数解析得出来却没有 name。两条出口是源码里的两次 fail，一刀只摘得掉一处 ⇒ 各留一条样本', mutate: G_MUTATIONS.gParamWithoutName, expect: { exit: 1, mustInclude: ['QUERY_PARAM_UNRESOLVABLE', 'GET /api/v2/admin/users', '没有 name'] } },
    // ---- G 段反向那一半 + 路径变量（L8 在 ba57e2c7 并进来时零样本；判据一条没动，只补"它真的会响"） ----
    { id: 'S61-g-param-undocumented-bites', note: '处理器收了一枚契约说不出来的查询参数：B 段只按路径对账，这样的参数是一个没人审计的输入面。要把 Java 形参名与契约在册的那几枚一起打出来', mutate: G_MUTATIONS.gParamUndocumented, expect: { exit: 1, mustInclude: ['QUERY_PARAM_UNDOCUMENTED', 'GET /api/v2/admin/users', 'vc160Undoc', '契约里这条路由的查询参数只有'] } },
    { id: 'S62-g-reverse-empty-bites', note: '正向判到管理端路由而反向一个处理器都没扫到：这时"0 条契约外参数"其实是"一条都没看"，与"确实干净"同形', mutate: G_MUTATIONS.gReverseEmpty, expect: { exit: 1, mustInclude: ['QUERY_REVERSE_EMPTY', '反向却一个处理器都没扫到'] } },
    { id: 'S63-g-path-var-unbound-bites', note: 'URI 模板里有 {id} 而方法没绑：那一段路径被静默忽略，任何 id 都拿到同一个结果。要打出"绑的是 无"，否则读不出是漏绑还是拼错名', mutate: G_MUTATIONS.gPathVarUnbound, expect: { exit: 1, mustInclude: ['PATH_VAR_UNBOUND', 'vc160-probe-pathvar-unbound', '没有绑定它', '绑的是 无'] } },
    { id: 'S64-g-path-var-unused-bites', note: '绑了 {id} 却没有任何分量用它：与"查询参数不参与查询"是同一格缺陷，只是藏在路径里', mutate: G_MUTATIONS.gPathVarUnused, expect: { exit: 1, mustInclude: ['PATH_VAR_UNUSED', 'vc160-probe-pathvar-unused', '却没有任何分量用它'] } },
    { id: 'S65-g-path-var-not-in-template-bites', note: '绑定了 @PathVariable 而模板里没有那一段：Spring 解析不到占位符，真打过来是 500。这一格与 S63 是反方向（那边"模板有而没绑"，这边"绑了而模板没有"），一刀只摘得掉一处', mutate: G_MUTATIONS.gPathVarNotInTemplate, expect: { exit: 1, mustInclude: ['PATH_VAR_NOT_IN_TEMPLATE', 'vc160-probe-pathvar-stray', 'URI 模板里'] } },
    { id: 'S66-g-pathvar-decl-unparseable-bites', note: '一枚光秃秃的 @PathVariable（连类型带标识符都没有）：markers 与解析出的声明数对不上账时必须响——形状外的那几枚会被读成"没有路径变量要判"。这条判据由 L7 从 QUERY_PARAM_DECL_UNPARSEABLE 改名分出来（两个计数各管各的）', mutate: G_MUTATIONS.gPathVarDeclUnparseable, expect: { exit: 1, mustInclude: ['QUERY_PATHVAR_DECL_UNPARSEABLE', 'Vc160ProbeBarePathVariableController.java', '枚 @PathVariable，只解析出 0 条声明'] } },
    // ---- H 段（管理端出参值域闸）：`ba57e2c7` 整段并进来时零样本承重，13 枚判据逐条补 ----
    { id: 'S67-h-schema-unnamed-bites', note: '200 响应 schema 退回内联对象：值域照旧声明着，可"行 schema 名 + 属性名"这个坐标没了 ⇒ 这一格从分母里静默消失，必须点名是哪条路由', mutate: H_MUTATIONS.inlineStatsResponseSchema, expect: { exit: 1, mustInclude: ['EMIT_SCHEMA_UNNAMED', '/api/v2/admin/stats/overview', '没有名字就无法与服务端登记表对上坐标'] } },
    { id: 'S68-h-cells-empty-bites', note: '管理端前缀写错（这一段注释里自己点名的失效方式）：契约侧一枚枚举格都派生不出来 ⇒ 分母塌了，不许读成"没有值域要判"', mutate: H_MUTATIONS.bogusAdminScope, expect: { exit: 1, mustInclude: ['EMIT_CELLS_EMPTY', '分母塌了'] } },
    { id: 'S69-h-registry-missing-bites', note: '出参登记表整个没了：H 段没有第二边可对账，这必须是"读不到"，不许塌成"零格对账也算通过"', mutate: H_MUTATIONS.deleteVocabulary, expect: { exit: 1, mustInclude: ['EMIT_REGISTRY_MISSING', 'AdminStateVocabulary.java', '没有第二边可对账'] } },
    { id: 'S70-h-registry-unparseable-parens-bites', note: '登记表末条的 `))` 少一个右括号（截断/合并残留）：Map.ofEntries 的配对括号读不出来 ⇒ 整段判"读不出来"。这是源码里两次 fail 的第一次，文案与 S71 不同，各留一条', mutate: H_MUTATIONS.breakEmittedParens, expect: { exit: 1, mustInclude: ['EMIT_REGISTRY_UNPARSEABLE', '配对括号'] } },
    { id: 'S71-h-registry-unparseable-pair-bites', note: '常量被套上引号（形状外的登记）：键与常量配不上对时必须响，且不许按"少一条就算没登记"继续判', mutate: H_MUTATIONS.unpairedEmittedEntry, expect: { exit: 1, mustInclude: ['EMIT_REGISTRY_UNPARSEABLE', '对"键+常量"'] } },
    { id: 'S72-h-cell-no-callsite-bites', note: '登记了值域而 rest/admin 里再没有一处调用点：闸门是空的，值仍原样出去。摘的是真控制器里唯一那一处，登记留在原位 ⇒ 量的正是"登记与接线是两件事"', mutate: H_MUTATIONS.dropPageTemplateCallsite, expect: { exit: 1, mustInclude: ['EMIT_CELL_NO_CALLSITE', 'PageTemplate.state', '闸门是空的'] } },
    { id: 'S73-h-cell-unregistered-bites', note: '契约新加一枚枚举出参格而登记没跟上：这一格发什么都不判，页面收到契约外的值只会渲染成空白', mutate: H_MUTATIONS.addUnregisteredEmissionCell, expect: { exit: 1, mustInclude: ['EMIT_CELL_UNREGISTERED', 'AdminStatsOverview.probeKind', '既没有登记值域'] } },
    { id: 'S74-h-cell-stale-bites', note: '登记表里留着一格契约已经不是管理端枚举格了：闸门继续为一个不存在的坐标判值域，而真那一格仍然没人管', mutate: H_MUTATIONS.plantStaleEmittedEntry, expect: { exit: 1, mustInclude: ['EMIT_CELL_STALE', 'Vc160ProbeGone.state', '已经不是管理端响应的枚举格'] } },
    { id: 'S75-h-const-unresolved-bites', note: '登记指向一枚本文件读不出定义的常量：值域无从比对，而"这一格其实是悬空引用"在打印面上与"过闸"完全同形', mutate: H_MUTATIONS.emittedConstantGone, expect: { exit: 1, mustInclude: ['EMIT_CONST_UNRESOLVED', 'BOARD_STATE_UNDECLARED', '登记悬空'] } },
    { id: 'S76-h-domain-drift-bites', note: '登记值集与契约枚举对调一格：顺序也是契约的一部分（它就是下拉顺序），两侧取值都要打出来', mutate: H_MUTATIONS.boardDomainReordered, expect: { exit: 1, mustInclude: ['EMIT_DOMAIN_DRIFT', 'Board.state', '契约：ACTIVE, INACTIVE', '登记：INACTIVE, ACTIVE'] } },
    { id: 'S77-h-mode-wrong-bites', note: '必发格走成"域外就省略"：出口模式不许手工挑，它等于"这一格域外时页面是报错还是少一列"，判据取契约自己的 required', mutate: H_MUTATIONS.useOmitOnRequiredCell, expect: { exit: 1, mustInclude: ['EMIT_MODE_WRONG', 'PageTemplate.state', '是必发格，只能过 requireEmitted'] } },
    { id: 'S78-h-gap-stale-bites', note: '一枚已过闸的可选格又被前端登记成"根本不发"：两条登记同时作数，将来真出问题会先被读成"已登记的缺口"', mutate: H_MUTATIONS.fieldGapOnGatedCell, expect: { exit: 1, mustInclude: ['EMIT_GAP_STALE', 'GET /api/v2/admin/feedback#category', '登记该删'] } },
    { id: 'S79-h-gap-callsite-conflict-bites', note: '"这一格不发"登记着、登记表里却没有它、而服务端确实在发：两侧各说一遍。这一格与 EMIT_CALLSITE_UNREGISTERED 结构上同生（同一条键既未登记又有调用点）⇒ 两条一起钉，反向对照各自摘各自那一处', mutate: H_MUTATIONS.gapConflictOnDroppedEntry, expect: { exit: 1, mustInclude: ['EMIT_GAP_CALLSITE_CONFLICT', 'EMIT_CALLSITE_UNREGISTERED', 'Feedback.category', '两侧各说一遍'] } },
    { id: 'S80-h-callsite-unregistered-bites', note: '调用点按一个登记表里没有的键过闸：运行时必然 500（闸门只认识登记过的格），而门禁如果看不见这一边，一次拼写错误就能带着"全绿"上线', mutate: H_MUTATIONS.plantUnregisteredCallsite, expect: { exit: 1, mustInclude: ['EMIT_CALLSITE_UNREGISTERED', 'Vc160ProbeGhost.state', '键拼错了'] } },
    // ---- H 第二刀（逐发射点）：`9389610e` 整段并进来时零样本承重 ----
    { id: 'S81-h-shape-unparseable-record-bites', note: 'record 的分量表括号配不上（截断/合并残留）：这一格承载不了任何对账，必须判红而不是"读不出来就跳过"。这是源码里两次 fail 的第一次，文案与 S82 不同 ⇒ 各留一条', mutate: H_MUTATIONS.brokenRecordShape, expect: { exit: 1, mustInclude: ['EMIT_SHAPE_UNPARSEABLE', 'Vc160ProbeBrokenRecordShape', '分量表读不出来'] } },
    { id: 'S82-h-shape-unparseable-span-bites', note: '一处 `new X(` 的实参区间到文件尾收不回来：那一处发射的槽位读不出来，不能当作"这一处已经过闸"', mutate: H_MUTATIONS.brokenEmissionSpan, expect: { exit: 1, mustInclude: ['EMIT_SHAPE_UNPARSEABLE', 'Vc160ProbeBrokenEmissionSpan', '实参区间读不出来'] } },
    { id: 'S83-h-row-no-shape-bites', note: '契约行声明了枚举格而 rest/admin 下没有任何形状是它的子集（视图换形状/改成 Map）：逐构造点那一句在它上面空转，必须点名是哪张行', mutate: H_MUTATIONS.rowShapeRenamed, expect: { exit: 1, mustInclude: ['EMIT_ROW_NO_SHAPE', 'AdminUserRecord', '没有任何 record 的分量集是它的子集'] } },
    { id: 'S84-h-shape-ambiguous-bites', note: '一枚形状同时是两张契约行的载体：那句"这一处发射的是哪一格的值"没有答案，逐点判据只能空转（按名字猜等于不对账）', mutate: H_MUTATIONS.ambiguousShape, expect: { exit: 1, mustInclude: ['EMIT_SHAPE_AMBIGUOUS', 'Vc160ProbeAmbiguousRow', '同时是'] } },
    { id: 'S85-h-site-no-gate-bites', note: '同一枚格一处接闸、另一处裸发：第一刀只看"这一格有没有键"，那种分裂全绿（§74.7 登记的那一格）。种探针形状而不是剪真控制器，免得把第一刀的调用点一起剪掉', mutate: H_MUTATIONS.siteWithoutGate, expect: { exit: 1, mustInclude: ['EMIT_SITE_NO_GATE', 'AdminOrderRecord.state', '处发射没有过闸'] } },
    { id: 'S86-h-gate-not-on-shape-bites', note: '闸调用还在、却不再长在这一行的构造点上（换了构造目标）：值仍原样出去，而"这格有闸"两侧读数全对。与 S85 是同一枚判据的相反半格（missing>0 / total===0），一刀只摘得掉一处', mutate: H_MUTATIONS.gateNotOnShape, expect: { exit: 1, mustInclude: ['EMIT_GATE_NOT_ON_SHAPE', 'AdminStatsOverview.scope', '没有一处落在这一行的发射形状上'] } },
    // ---- H 第三刀（必发格到场）----
    { id: 'S87-h-present-not-required-bites', note: '给一枚契约说"可以没有"的格接上到场闸：等于把"这一格可以没有"那句话收回（§76 的 Announcement.publishedAt 正是这一形）', mutate: H_MUTATIONS.presentOnOptionalCell, expect: { exit: 1, mustInclude: ['PRESENT_CELL_NOT_REQUIRED', 'Announcement.publishedAt', '不在 required 清单中'] } },
    { id: 'S88-h-helper-scan-empty-bites', note: '"按声明体认可空"那枚量具瞎了：它只对红负责，认不出 helper 时"判不了"的面会悄悄长成"看起来没问题"。只能改夹具里那份脚本——现网那批 helper 是真在的', mutate: H_MUTATIONS.nullableHelperScanBlind, expect: { exit: 1, mustInclude: ['PRESENT_HELPER_SCAN_EMPTY', '枚"声明体自承可空"的静态 helper 都没认出来'] } },
    { id: 'S89-h-present-site-nullable-bites', note: '必发格的槽位上写着自承可空的读法（field(row, …)）：值没到场时 non_null 把整键省掉，响应体自己就违约（§75 那枚 author 空壳）', mutate: H_MUTATIONS.presentSiteNullable, expect: { exit: 1, mustInclude: ['PRESENT_SITE_NULLABLE', 'Announcement.title', '自承可空的读法'] } },
    // ---- H 第四刀（折算口径三向对账）----
    { id: 'S90-h-wire-file-missing-bites', note: '折算的单一出处整个没了：三向对账只剩两向。这条夹具必然同时打掉方法对账与服务端 inert 哨兵 ⇒ 三条 ID 一起钉，不许只报"0 项红"', mutate: H_MUTATIONS.deleteWireFile, expect: { exit: 1, mustInclude: ['SCALE_WIRE_FILE_MISSING', 'SCALE_WIRE_METHOD_UNREADABLE', 'SCALE_CUT_INERT', '折算的单一出处读不到'] } },
    { id: 'S91-h-wire-method-unreadable-bites', note: '发射点按名字调一枚 V2Wire 里没有的方法：代码编得过而量具读不动，那就是量具坏了——必须点名是哪个方法名', mutate: H_MUTATIONS.wireMethodNameGone, expect: { exit: 1, mustInclude: ['SCALE_WIRE_METHOD_UNREADABLE', 'creditBpsRenamed', '读不出那一枚方法的体'] } },
    { id: 'S92-h-multiplier-mismatch-bites', note: '契约说 ×1000 而 V2Wire 实际乘一万：页面按 ×1000 除回去把 4.5 星发成 45.0。值域闸判得出"越界没有"，判不出"乘的是多少"（§76 那一刀）', mutate: H_MUTATIONS.wireMultiplierDrift, expect: { exit: 1, mustInclude: ['SCALE_MULTIPLIER_MISMATCH', 'Rating.scoreBps', 'movePointRight(4)', '契约 description 声明 ×1000'] } },
    { id: 'S93-h-inline-conversion-bites', note: '折算没收回单一出处、视图自己又乘一遍：同一枚契约格在两条路上各乘一次时，"两处同不同"没人看得见', mutate: H_MUTATIONS.inlineScaleConversion, expect: { exit: 1, mustInclude: ['SCALE_INLINE_CONVERSION', 'Rating.scoreBps', '自己写着折算算术'] } },
    { id: 'S94-h-page-divisor-mismatch-bites', note: '服务端与契约都对了而页面除错数：这一格在页面上仍然是错的——所以要拿契约的 ×N 去比页面除数，而不是比"看着合理"', mutate: H_MUTATIONS.pageDivisorDrift, expect: { exit: 1, mustInclude: ['SCALE_PAGE_MISMATCH', 'Course.creditBps', '除的是 1000'] } },
    { id: 'S95-h-page-scan-empty-bites', note: '页面换了写法，一枚 formatBps 都不认得：除数对账的量具塌了，"页面全部一致"那句就成了空话。这一刀必然连页面侧 inert 一起响 ⇒ 两条 ID 一起钉', mutate: H_MUTATIONS.pageDivideSyntaxGone, expect: { exit: 1, mustInclude: ['SCALE_PAGE_SCAN_EMPTY', 'SCALE_CUT_INERT', 'PAGE_DIVIDE 这个量具塌了', '页面一侧一枚除数都没比对成功'] } },
    { id: 'S96-h-scale-cut-inert-server-bites', note: 'V2Wire 的方法还在、名字也对，但体里没有 movePoint* ⇒ 服务端一枚都没比对成功。这是"量具的量具"：它与 S95 是同一枚判据的两侧（服务端 / 页面），源码里两次 fail ⇒ 各留一条', mutate: H_MUTATIONS.wireMultiplierUnreadable, expect: { exit: 1, mustInclude: ['SCALE_CUT_INERT', '服务端一侧一枚折算都没比对成功'] } },
  ]
  return {
    samples: samples.filter((sample) => sample.onlyIf !== false),
    skipped: samples.filter((sample) => sample.onlyIf === false).map((sample) => `－ ${sample.id}：${sample.skipReason}`),
  }
}

function runFixture(dir, args) {
  const res = spawnSync(process.execPath, [SELF_REL, ...args], { cwd: dir, encoding: 'utf8' })
  return { exit: res.status ?? -1, out: `${res.stdout ?? ''}\n${res.stderr ?? ''}`.replace(/\r\n/g, '\n') }
}

function selftest(viaFlag) {
  if (FIXTURE_SUBTREES.some((abs) => !existsSync(abs))) {
    console.error('[selftest] 探针失效：真实子树不全，夹具无从构建（不要拿缺输入当通过）')
    process.exit(1)
  }
  // 打印是**谁**把自证跑起来的：CI 里两种拼法都收，接线那行到底生效了没有，得能从日志里读出来。
  console.log(`[selftest] 由 ${viaFlag} 触发（两种拼法等价：--selftest / --self-test）`)
  const baseline = baselineReadout()
  const { samples, skipped } = buildSamples(baseline)
  const root = join(tmpdir(), `fg-contract-selftest-${process.pid}`)
  const failures = []
  let ran = 0
  try {
    rmSync(root, { recursive: true, force: true })
    for (const sample of samples) {
      const dir = join(root, sample.id)
      const misses = []
      let mutation = {}
      let gate = { exit: -1, out: '' }
      try {
        buildFixture(dir)
        mutation = sample.mutate(dir) ?? {}
        gate = runFixture(dir, [])
        ran += 1
        if (gate.exit !== sample.expect.exit) misses.push(`退出码期望 ${sample.expect.exit} 实得 ${gate.exit}`)
        // 期望里的**规则 ID** 按"这一枚真的响了"来判（精确集合），其余文本按子串判。
        // 为什么必须分开：`CLIENT_UNBOUND` 是 `CLIENT_UNBOUND_LITERAL` 的前缀 —— 按子串判时，
        // 兜底那条判据会把断链那条的期望"顺带满足"掉，于是摘掉 CLIENT_UNBOUND 的变异照样全绿
        // （实测：M23 第一跑 selftest exit=0）。这与 §十五 那族"needle 要带只有那一格才有的形状"同源。
        const firedRules = new Set([...gate.out.matchAll(/^\s+✗ ([A-Z][A-Z0-9_]{3,}):/gm)].map((m) => m[1]))
        for (const needle of sample.expect.mustInclude ?? []) {
          if (RULE_VOCABULARY.has(needle)) {
            if (!firedRules.has(needle)) {
              misses.push(`判据 ${needle} 没响（实响 ${[...firedRules].join(', ') || '无一条'}）`)
            }
          } else if (!gate.out.includes(needle)) misses.push(`输出缺 ${needle}`)
        }
        for (const needle of sample.expect.mustNotInclude ?? []) {
          if (gate.out.includes(needle)) misses.push(`输出不得出现 ${needle}`)
        }
        if (sample.expect.verdict) {
          const needle = sample.expect.verdict === 'PASS' ? '[check-contract-sync] 通过：' : '[check-contract-sync] 通过但有段未对账'
          if (!gate.out.includes(needle)) misses.push(`verdict 期望 ${sample.expect.verdict}，未打印对应结论行`)
        }
      } catch (error) {
        // 单条样本自己崩了 ≠ 门禁坏了：记成"探针失效"并继续跑完，分母才可信
        misses.push(`探针失效：${error.message}`)
      }
      const badge = misses.length === 0 ? '✔' : '✘'
      console.log(`${badge} ${sample.id}｜exit=${gate.exit}｜${JSON.stringify(mutation)}｜${misses.length === 0 ? (sample.expect.mustInclude ?? []).join('/') || 'PASS' : misses.join(' + ')}`)
      if (misses.length > 0) failures.push({ id: sample.id, note: sample.note, misses, output: gate.out })
      rmSync(dir, { recursive: true, force: true })
    }
  } finally {
    rmSync(root, { recursive: true, force: true })
  }
  for (const note of skipped) console.log(note)
  console.log(`[selftest] 分母：${samples.length} 条样本（基线：已实现 ${baseline.backend.coverage?.implemented} / 漂移 ${baseline.responses.drift} / E 比了 ${baseline.responses.compared} 条）｜实跑 ${ran} 条｜未达期望 ${failures.length} 条`)
  if (ran !== samples.length) {
    console.error('[selftest] 探针失效：实跑条数与样本数不一致，判绿无效')
    process.exit(1)
  }
  for (const failure of failures) console.error(`[selftest] ${failure.id} 未被判住：${failure.note}\n${failure.output}`)
  if (failures.length > 0) {
    console.error(`[selftest] 失败：${failures.length} 条坏样本没被检出 ⇒ 新判据失效`)
    process.exit(1)
  }
  console.log('[selftest] 通过：全部坏样本均被检出')
}

// 两种拼法等价（CI 里邻居门禁都用带连字符的那一种）。**必须是 argv 的一个完整元素**：
// 若按 `argv.some(a => a.includes('selftest'))` 来判，`--selftest-typo` 这类拼错的调用也会跑自证，
// 而调用方拿到的是"跑对了"的退出码 —— 那条负向断言在 mutate-VC-160.mjs 的 C1 里。
const SELFTEST_FLAGS = ['--selftest', '--self-test']
const selftestFlag = process.argv.slice(2).find((a) => SELFTEST_FLAGS.includes(a))
if (selftestFlag) {
  // 集成合并：两套自证都保留 —— selftest()（VC-160，坏样本变异式，失败即 exit、成功则返回）
  // 先跑；runSelftest()（L8 / X-15②，参数注入式）后跑并以其退出码收口。两种拼法对两套都生效。
  selftest(selftestFlag)
  runSelftest()
}
else main().catch((error) => {
  console.error(`[check-contract-sync] 异常：${error.stack ?? error.message}`)
  process.exitCode = 1
})
