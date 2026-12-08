/**
 * V2 小程序平行页面共享工具：五态、错误码文案、金额/时间展示、UUIDv7。
 *
 * 只依赖 v2 client（绝不 import V1 页面/组件/服务）；
 * 错误文案按服务端稳定错误码渲染，`message` 仅在契约信封完整时兜底展示。
 */
import { NetworkError, V2ApiError } from '../../services/api/client'
import { t } from '../../i18n'

/** 页面五态：加载中 / 空态 / 错误态 / 成功态 / 提交中。 */
export type PagePhase = 'loading' | 'empty' | 'error' | 'success' | 'submitting'

/**
 * 学生认证可见性家族：命中任一稳定码都渲染同一条引导文案，
 * 引导用户去完成认证而不是暴露"内容存在但你看不了"之外的实施细节。
 */
export const STUDENT_VERIFY_FAMILY: ReadonlySet<string> = new Set([
  'STUDENT_VERIFICATION_REQUIRED',
  'STUDENT_VERIFICATION_PENDING',
  'STUDENT_VERIFICATION_REJECTED',
  'STUDENT_VERIFICATION_EXPIRED',
  'STUDENT_VERIFICATION_REVOKED',
  'CONTENT_VISIBILITY_DENIED',
])

/**
 * 学生认证陈述句（正文里解释"为什么看不了"）。R-12 第二批起从 `mini.shared.*` 取文案，
 * 保持"全端唯一出处"：语言包是唯一字面量所在，各面只能调本函数。
 */
export function studentVerifyGuideText(): string {
  return t('mini.shared.studentVerifyGuide')
}

/**
 * 「动作键」文案族：按钮上那句"点一下去哪儿"。与陈述句是两件事，**不要合并**——
 * 同一个受限页面会两句话同时出现。
 *
 * 它们此前各被抄成两份：`去完成学生认证` 在详情页受限按钮与提交类失败出口各写一遍，
 * `去登录` 在错误相位组件与提交类失败出口各写一遍。改口径时漏改一处不会报错，
 * 用户会在某个面看到与其它面不同的词——由 `consistency-ratchet.spec.ts` 钉住。
 */
export function studentVerifyActionText(): string {
  return t('mini.shared.studentVerifyAction')
}

export function signInActionText(): string {
  return t('mini.shared.signInAction')
}

/** 认证家族：命中即说明"会话缺失/失效"，页面应给"去登录"引导而不是无意义的重试。 */
const AUTH_FAMILY: ReadonlySet<string> = new Set([
  'TENANT_CONTEXT_MISSING',
  'AUTH_TOKEN_MISSING',
  'AUTH_TOKEN_EXPIRED',
  'AUTH_TOKEN_REVOKED',
  'AUTH_REFRESH_REPLAY',
  'AUTH_INVALID_CREDENTIALS',
])

/**
 * 页面错误分类：
 *  - `auth`  认证家族（401 / AUTH_FAMILY），文案固定为登录引导；
 *  - `gone`  永久终态（404 / 410，见 isResourceGone），**不给重试键**；
 *  - `error` 其余，保持 errorTextOf 的文案口径 + 「重新加载」。
 *
 * `gone` 这一档是 7.补.85 补的：`isResourceGone` 早就建好了，判据和单测都在，
 * 但全仓只有 content-detail / topic-feed 两处在调用它之前自己分流，另外 39 个
 * 走 `describePageError` 的页面（课程详情、支付详情、板块……）遇到 404 一律落在
 * 通用错误页上，带一个"点了必然再失败"的重新加载键。判据建好而没人接，等于没建。
 */
/**
 * 六档：
 * - `auth`      没登录 / 会话过期 → 给登录引导
 * - `gone`      资源 404/410 永久不存在 → 只报"没有了"，不给动作键
 * - `missing`   页面缺必需参数（单号、id、话题），URL 本身是坏的 → 同样重试无意义，不给动作键
 * - `forbidden` 403 无权限 / 跨校（`ACCESS_DENIED`、`TENANT_MISMATCH`）→ 只说"无权访问"，不给动作键
 * - `verify`    `STUDENT_VERIFICATION_*`（403 但可自助解除）→ 「去完成学生认证」
 * - `error`     其余可重试失败 → 给"重新加载"
 *
 * `missing` 不由 describePageError 产生：它是页面自己知道"参数没传进来"，
 * 不可能从异常里推断，只能由调用方显式设置。
 *
 * `forbidden` / `verify` 是 7.补.87 补的。此前 403 一律落进 `error` 档，
 * 页面写着「请求失败，请稍后重试」——而契约里 403 家族（ACCESS_DENIED 30001、
 * TENANT_MISMATCH 30002…）**全部标了 `retryable: false`**，课程详情还明确写着
 * 「跨校 courseId 一律 403，不存在 404」。把"不是你的学校"说成"稍后重试"，
 * 等于让用户对着一个永远不会变的结果反复点。
 */
export type PageErrorKind = 'auth' | 'error' | 'forbidden' | 'gone' | 'missing' | 'verify' | 'schoolHelp' | 'verificationProgress' | 'schoolSanctions'

/**
 * 服务端“路由没命中”的通用 404 文案，不是领域事实。
 * 这类 message 不能直接展示给用户；领域自己的“用户不存在 / 会话不存在”不在此列。
 * 中文服务端原文从语言包取，避免页面 .ts 里再出现脚本级中文字面量（i18n 闸门）；
 * 不能在模块顶层调用 t——部分页面 spec 用最小 i18n mock 只提供自己用到的导出。
 */
const GENERIC_NOT_FOUND_MESSAGES = new Set(['not found', 'resource not found'])

/**
 * 「资源已不存在」家族：404 与 410 都是**永久**终态——再按一次重试必然再失败一次。
 *
 * 契约口径：不存在 = `RESOURCE_NOT_FOUND`(10002 / 404)；内容已删除 = `CONTENT_DELETED`(65003 / 410)。
 * 命中它的页面应渲染"没有了"的终态，而不是挂在带重试键的通用错误页上。
 * 全端唯一判据：内容详情、话题流等"目标可能已被删/被停用"的入口共用同一份，
 * 否则每处各判各的，迟早出现"这里算不存在、那里算网络错误"的漂移。
 */
export function isResourceGone(error: unknown): boolean {
  if (!(error instanceof V2ApiError)) return false
  return error.httpStatus === 404 || error.httpStatus === 410
    || error.code === 'RESOURCE_NOT_FOUND' || error.code === 'CONTENT_DELETED'
}

/**
 * 页面错误分类：认证家族 → `auth`（固定登录引导）；永久终态 → `gone`（不提供重试）；
 * 其余保持 errorTextOf 的文案口径。供 FeigeErrorPhase 渲染分支使用。
 *
 * `gone` 优先透出契约信封的 message（既有用例已钉住「404 展示服务端文案」这一口径，
 * 如用户主页的「用户不存在」），没有 message 才用本地通用文案。
 * 不给动作键的部分才是这一档的意义：404 / 410 是永久终态，重试必然再失败一次。
 */
export function describePageError(error: unknown, fallback = t('mini.shared.requestFailed')): { text: string; kind: PageErrorKind } {
  if (error instanceof V2ApiError) {
    if (error.code === 'SCHOOL_ACTION_DENIED' || error.code === 'CONTACT_UNAVAILABLE') {
      let kind: PageErrorKind = 'schoolHelp'
      if (error.code === 'SCHOOL_ACTION_DENIED' && error.details.recovery === 'VERIFY') kind = 'verify'
      if (error.code === 'SCHOOL_ACTION_DENIED' && error.details.recovery === 'VERIFICATION_PROGRESS') kind = 'verificationProgress'
      if (error.code === 'SCHOOL_ACTION_DENIED' && error.details.recovery === 'SCHOOL_SANCTIONS') kind = 'schoolSanctions'
      return { text: errorTextOf(error, fallback), kind }
    }
    const isAuth = error.httpStatus === 401 || AUTH_FAMILY.has(error.code)
    if (isAuth) {
      // TENANT_CONTEXT_MISSING 是"根本没带令牌"的内部口径，原文太术语化；
      // 其余（如"登录已过期"）透出服务端文案；都没有时用登录引导兜底
      if (error.code === 'TENANT_CONTEXT_MISSING') {
        return { text: t('mini.shared.loginToView'), kind: 'auth' }
      }
      const serverText = error.envelope && error.message ? error.message : ''
      return { text: serverText || t('mini.shared.loginToView'), kind: 'auth' }
    }
    if (isResourceGone(error)) {
      const serverText = error.envelope && error.message ? error.message : ''
      // 网关/未注册路径的兜底文案是给开发者看的（“接口不存在”），不是给用户看的。
      // 404 一旦落进普通页面，展示它会让用户以为客户端坏了；这里只把这类通用兜底
      // 换成本地终态文案，领域自己的“会话不存在 / 用户不存在”等服务端文案仍然透出。
      const normalized = serverText.trim().toLowerCase()
      const generic = GENERIC_NOT_FOUND_MESSAGES.has(normalized)
        || normalized === t('mini.shared.serverRouteNotFound').toLowerCase()
      return { text: generic ? t('mini.shared.goneDetail') : (serverText || t('mini.shared.resourceGone')), kind: 'gone' }
    }
    // 学生认证家族优先于通用 403：同为 403，但这一族用户自己能解除，要给"去认证"。
    // 文案固定取家族统一句（studentVerifyGuideText），不透出服务端 message——
    // 既有用例已钉住这条：不同码（REQUIRED / PENDING / REJECTED…）必须说同一句话，
    // 否则「内容存在但你看不了」之外的实施细节会漏到页面上。
    if (STUDENT_VERIFY_FAMILY.has(error.code)) {
      return { text: studentVerifyGuideText(), kind: 'verify' }
    }
    // 其余 403（ACCESS_DENIED / TENANT_MISMATCH / CONTENT_VISIBILITY_DENIED…）契约标了
    // retryable:false：重试不会改变"这不是你的学校/你没这权限"，不能给重试键
    if (error.httpStatus === 403) {
      const serverText = error.envelope && error.message ? error.message : ''
      return { text: serverText || t('mini.shared.forbiddenCopy'), kind: 'forbidden' }
    }
  }
  return { text: errorTextOf(error, fallback), kind: 'error' }
}

/** 按服务端错误码渲染文案：稳定码优先，契约信封 message 兜底，非信封错误保守描述。 */
export function errorTextOf(error: unknown, fallback = t('mini.shared.requestFailed')): string {
  if (error instanceof V2ApiError) {
    if (STUDENT_VERIFY_FAMILY.has(error.code)) return studentVerifyGuideText()
    if (error.envelope) return error.message || fallback
    return fallback
  }
  if (error instanceof NetworkError) return t('mini.shared.networkUnstable')
  return fallback
}

/**
 * 提交类失败的「下一步」引导标签：只报原因等于把用户留在死胡同里（F3 §5.1 第 3 条）。
 *
 * 只对**应用内确有目的地**的原因给向导，且目的地就是认证页（它同时承接登录与
 * 学生认证提交，调用点各自按自己的口径导航，本函数只负责"该不该给、给什么词"）：
 *   · 学生认证家族 → 去完成学生认证
 *   · 认证家族（401 / AUTH_FAMILY）→ 去登录
 *
 * 其余原因（拉黑关系生效中、账号已停用、内容访问策略拒绝、网络抖动）在应用里
 * **没有**那样一个"点一下就好"的页面：硬给按钮只会让用户点进去再撞一次同样的墙，
 * 因此如实返回 null —— 宁可只显示真实原因，也不给一个点不动的出口。
 */
export function remedyLabelOf(error: unknown): string | null {
  if (!(error instanceof V2ApiError)) return null
  const remedy = schoolActionRemedy(error)
  if (remedy) return remedy.label
  // 两族都按**码**判、互不重叠（学生认证 403 / 会话失效 401），判序不承载语义（已实测：
  // 对调两行结果完全一致）。分开写只为让"哪类原因配哪句引导"可读；别改成按状态码硬切——
  // 同是 403 的 USER_BLOCKED / ACCOUNT_DISABLED / ACCESS_DENIED 是没有出口的。
  if (STUDENT_VERIFY_FAMILY.has(error.code)) return studentVerifyActionText()
  if (error.httpStatus === 401 || AUTH_FAMILY.has(error.code)) return signInActionText()
  return null
}

export function schoolActionRemedy(error: unknown): { label: string; url: string } | null {
  if (!(error instanceof V2ApiError)) return null
  return schoolActionRemedyFor(error.code, error.details.recovery)
}

export function schoolActionRemedyFor(code: string, recovery: unknown): { label: string; url: string } | null {
  if (code !== 'SCHOOL_ACTION_DENIED' && code !== 'CONTACT_UNAVAILABLE') return null
  if (code === 'SCHOOL_ACTION_DENIED' && recovery === 'VERIFY') {
    return { label: studentVerifyActionText(), url: '/v2/pages-trade/verification/index' }
  }
  if (code === 'SCHOOL_ACTION_DENIED' && recovery === 'VERIFICATION_PROGRESS') {
    return { label: t('mini.verification.historyTitle'), url: '/v2/pages-trade/verification/index' }
  }
  if (code === 'SCHOOL_ACTION_DENIED' && recovery === 'SCHOOL_SANCTIONS') {
    return { label: t('mini.sanctions.open'), url: '/v2/pages/sanctions/index' }
  }
  return { label: t('mini.profile.help'), url: '/v2/pages/help/index' }
}

export function remedyUrlOf(error: unknown): string | null {
  const remedy = schoolActionRemedy(error)
  if (remedy) return remedy.url
  if (!(error instanceof V2ApiError)) return null
  if (STUDENT_VERIFY_FAMILY.has(error.code)) return '/v2/pages-trade/verification/index'
  if (error.httpStatus === 401 || AUTH_FAMILY.has(error.code)) return '/v2/pages/auth/index'
  return null
}

/**
 * 诊断信息：用户报障时复制给客服的定位码（服务端按 traceId 检索请求日志）。
 * 文案本身保持用户可读（errorTextOf），traceId 单独取、单独展示，两者不混写。
 * 非契约错误或无 traceId 如实返回空串，不得编造。
 */
export function diagnosticOf(error: unknown): string {
  return error instanceof V2ApiError && error.traceId ? error.traceId : ''
}

/**
 * 金额展示：`*Minor` 整数（分）→ 字符串。只做整数运算，禁止浮点参与金额。
 * 负数（如账本冲正）保留符号。
 */
export function formatMoney(amountMinor: number, currency = 'CNY'): string {
  const sign = amountMinor < 0 ? '-' : ''
  const abs = Math.abs(Math.trunc(amountMinor))
  const symbol = currency === 'CNY' ? '¥' : `${currency} `
  return `${sign}${symbol}${Math.floor(abs / 100)}.${(abs % 100).toString().padStart(2, '0')}`
}

/**
 * 金额展示（裸元串，无货币符号）：`*Minor` 整数（分）→ "12.00"。只做整数运算，
 * 禁止浮点参与金额——模板已自带 ¥ 前缀、或 i18n 文案自带量词时用本函数。
 */
export function formatYuanMinor(amountMinor: number): string {
  const abs = Math.abs(Math.trunc(amountMinor))
  return `${Math.floor(abs / 100)}.${(abs % 100).toString().padStart(2, '0')}`
}

/**
 * 用户输入的"元"字符串 → `*Minor`（分）整数。按字符串分段取整数位与小数位，
 * 不做 `Number(yuan) * 100`——那是把浮点放进金额里，`1.005`、`2.675` 这类两位以上
 * 输入会被二进制浮点先舍成 `100.4999…`，与后端 `HALF_UP` 的口径差出一分。
 *
 * 返回 `null` 表示输入不合法（非数字、超过两位小数、非正、或整数值已超出可精确表示的范围）。
 * 上限只按"能不能精确表示"卡，业务限额（单笔/单日充值上限）由服务端裁决，客户端不代拟。
 */
export function parseYuanToMinor(input: string): number | null {
  const text = String(input ?? '').trim()
  const matched = /^(0|[1-9]\d*)(?:\.(\d{1,2}))?$/.exec(text)
  if (!matched) return null
  const integerYuan = matched[1]
  const cents = (matched[2] ?? '0').padEnd(2, '0')
  const minor = Number(integerYuan) * 100 + Number(cents)
  if (!Number.isSafeInteger(minor) || minor <= 0) return null
  return minor
}

/**
 * RFC3339（UTC / 带时区偏移）→ 本地时区 `YYYY-MM-DD HH:mm`。
 * 契约时间统一为带时区的 date-time，必须换算到用户本地时区而不是截断字符串
 * （直接截断会让东八区用户看到慢 8 小时的时间）。无法解析的输入如实返回空串。
 */
export function formatDateTime(value: string | undefined): string {
  if (!value) return ''
  const parsed = new Date(value)
  if (Number.isNaN(parsed.getTime())) return ''
  const pad = (part: number): string => part.toString().padStart(2, '0')
  return `${parsed.getFullYear()}-${pad(parsed.getMonth() + 1)}-${pad(parsed.getDate())} ${pad(parsed.getHours())}:${pad(parsed.getMinutes())}`
}

/**
 * Threads 式相对时间（2026-10-09 复测 threads.com：`4小时`/`5小时` 不带「前」，
 * 更早一律全日期 `2026-6-27`（含年份、数字连字符）——无「N天」档，跨天即日期）。
 * R-12 第二批：文案与日期格式走 `mini.shared.*`（en/ja 可各自成句，数值口径不变）。
 * 无法解析的输入如实返回空串。
 */
export function relativeTimeCn(value: string | undefined): string {
  if (!value) return ''
  const then = Date.parse(value)
  if (!Number.isFinite(then)) return ''
  const diff = Date.now() - then
  if (diff < 60_000) return t('mini.shared.justNow')
  if (diff < 3_600_000) return t('mini.shared.minutesAgo', { count: Math.floor(diff / 60_000) })
  if (diff < 86_400_000) return t('mini.shared.hoursAgo', { count: Math.floor(diff / 3_600_000) })
  const date = new Date(then)
  return t('mini.shared.dateShort', { year: date.getFullYear(), month: date.getMonth() + 1, day: date.getDate() })
}

/**
 * 计数格式化（2026-10-09 实测 threads.com 中文口径）：万以内千分位（`1,161`、`7,889`），
 * 过万折算「N万」一位小数（`121.1万`；≥1 亿取整万）。0/undefined 返回空串
 * （调用方模板本就按 >0 才渲染计数）。
 */
export function formatCount(value: number | undefined): string {
  if (!value || value <= 0) return ''
  if (value < 10_000) return value.toLocaleString('en-US')
  const wan = value / 10_000
  const text = wan >= 10_000 ? `${Math.round(wan)}` : `${Math.floor(wan * 10) / 10}`
  return t('mini.misc.countWan', { value: text })
}

/**
 * 客户端生成 UUIDv7（时间有序）：用于 DM `clientMessageId` 等契约里的去重 ID。
 * 服务端按它做幂等去重，弱网重发同一条消息不会产生第二条事实。
 */
export function uuidV7(now = Date.now(), random: () => number = Math.random): string {
  let tail = ''
  for (let index = 0; index < 16; index += 1) {
    tail += Math.floor(random() * 256).toString(16).padStart(2, '0')
  }
  const timeHex = now.toString(16).padStart(12, '0')
  const hex = timeHex + tail
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-7${hex.slice(13, 16)}-${((parseInt(hex.slice(16, 17), 16) & 0x3) | 0x8).toString(16)}${hex.slice(17, 20)}-${hex.slice(20, 32)}`
}
