/**
 * 页面共享工具单测：金额/时间展示与 UUIDv7 的边界行为。
 * `formatDateTime` 必须做时区换算：同一时刻的两种 RFC3339 写法（Z 与 +08:00）必须渲染一致。
 */
import { describe, expect, it, vi } from 'vitest'
import { describePageError, diagnosticOf, errorTextOf, formatCount, formatDateTime, formatMoney, isResourceGone, parseYuanToMinor, relativeTimeCn, remedyLabelOf, remedyUrlOf, uuidV7 } from './page-utils'
import { t } from '../../i18n'
import { NetworkError, V2ApiError } from '../../services/api/client'

const { taro } = vi.hoisted(() => ({
  taro: {
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
  },
}))
vi.mock('@tarojs/taro', () => ({ default: taro }))

describe('formatMoney（整数分 → 展示串）', () => {
  it('基本换算与零值', () => {
    expect(formatMoney(0)).toBe('¥0.00')
    expect(formatMoney(25800)).toBe('¥258.00')
    expect(formatMoney(5)).toBe('¥0.05')
    expect(formatMoney(99)).toBe('¥0.99')
  })

  it('负数（账本冲正）保留符号且不丢精度', () => {
    expect(formatMoney(-125)).toBe('-¥1.25')
    expect(formatMoney(-1)).toBe('-¥0.01')
  })

  it('非 CNY 币种带币种前缀', () => {
    expect(formatMoney(100, 'USD')).toBe('USD 1.00')
  })

  it('小数输入被截断为整数分（禁止浮点参与金额）', () => {
    expect(formatMoney(10.9)).toBe('¥0.10')
  })
})

describe('formatDateTime（RFC3339 → 本地时区展示）', () => {
  it('同一时刻的 Z 写法与 +08:00 写法渲染完全一致（证明做了时区换算）', () => {
    const asUtc = formatDateTime('2026-06-15T00:30:00Z')
    const asOffset = formatDateTime('2026-06-15T08:30:00+08:00')
    expect(asUtc).toBe(asOffset)
    expect(asUtc).toMatch(/^\d{4}-\d{2}-\d{2} \d{2}:\d{2}$/)
  })

  it('按本地时区渲染：秒/毫秒不出现，输出与 Date 本地字段一致（UTC 截断实现在非零时区会渲染错日期）', () => {
    const instant = new Date('2026-06-15T00:30:45Z')
    const pad = (part: number): string => part.toString().padStart(2, '0')
    const expected = `${instant.getFullYear()}-${pad(instant.getMonth() + 1)}-${pad(instant.getDate())} ${pad(instant.getHours())}:${pad(instant.getMinutes())}`
    const rendered = formatDateTime(instant.toISOString())
    expect(rendered).toBe(expected)
    expect(rendered).not.toContain(':30:45')
  })

  it('空值与非法输入如实返回空串', () => {
    expect(formatDateTime(undefined)).toBe('')
    expect(formatDateTime('')).toBe('')
    expect(formatDateTime('not-a-date')).toBe('')
  })
})

describe('errorTextOf（稳定错误码 → 文案）', () => {
  it('契约信封 message 优先', () => {
    const error = new V2ApiError({
      code: 'INTERNAL_ERROR', number: 10_500, httpStatus: 500,
      message: '网关异常', traceId: 't', retryable: true, details: {}, envelope: true,
    })
    expect(errorTextOf(error, '兜底')).toBe('网关异常')
  })

  it('学生认证家族渲染统一引导文案，不暴露实施细节', () => {
    const error = new V2ApiError({
      code: 'STUDENT_VERIFICATION_EXPIRED', number: 10_403, httpStatus: 403,
      message: '认证已过期', traceId: 't', retryable: false, details: {}, envelope: true,
    })
    expect(errorTextOf(error, '兜底')).toBe('完成学生认证后可查看')
  })

  it('网络错误与未知错误走兜底', () => {
    expect(errorTextOf(new NetworkError('timeout'))).toBe('网络不稳定，请检查网络后重试')
    expect(errorTextOf(new Error('boom'), '兜底')).toBe('兜底')
  })
})

describe('isResourceGone（永久终态：404/410，不该给重试键）', () => {
  function apiError(overrides: { code: string; httpStatus: number }): V2ApiError {
    return new V2ApiError({
      code: overrides.code, number: 10_002, httpStatus: overrides.httpStatus,
      message: 'x', traceId: 't', retryable: false, details: {}, envelope: true,
    })
  }

  it('契约两码与两个状态都在判据里（不看 message、不绑死单一码）', () => {
    expect(isResourceGone(apiError({ code: 'RESOURCE_NOT_FOUND', httpStatus: 404 }))).toBe(true)
    expect(isResourceGone(apiError({ code: 'CONTENT_DELETED', httpStatus: 410 }))).toBe(true)
    // 同族但换了码名：仍按状态判
    expect(isResourceGone(apiError({ code: 'WHATEVER', httpStatus: 404 }))).toBe(true)
    expect(isResourceGone(apiError({ code: 'WHATEVER', httpStatus: 410 }))).toBe(true)
    // 只换码、状态不是 gone：也算（服务端若把 404 包成 400，码仍是权威）
    expect(isResourceGone(apiError({ code: 'CONTENT_DELETED', httpStatus: 400 }))).toBe(true)
  })

  it('可恢复的错误一律不算：别把"网络抖动"判成"内容没了"', () => {
    expect(isResourceGone(apiError({ code: 'INTERNAL_ERROR', httpStatus: 500 }))).toBe(false)
    expect(isResourceGone(apiError({ code: 'STUDENT_VERIFICATION_REQUIRED', httpStatus: 403 }))).toBe(false)
    expect(isResourceGone(apiError({ code: 'RATE_LIMITED', httpStatus: 429 }))).toBe(false)
    expect(isResourceGone(new NetworkError('timeout'))).toBe(false)
    expect(isResourceGone(new Error('boom'))).toBe(false)
    expect(isResourceGone(null)).toBe(false)
    expect(isResourceGone(undefined)).toBe(false)
  })
})

describe('describePageError（404 文案：领域文案透出，路由兜底不吓用户）', () => {
  function gone(message: string): V2ApiError {
    return new V2ApiError({
      code: 'RESOURCE_NOT_FOUND', number: 10_002, httpStatus: 404,
      message, traceId: 't', retryable: false, details: {}, envelope: true,
    })
  }

  it('“接口不存在”是网关兜底，不展示给用户', () => {
    expect(describePageError(gone('接口不存在'))).toEqual({
      text: t('mini.shared.goneDetail'), kind: 'gone',
    })
    expect(describePageError(gone('Not Found'))).toEqual({
      text: t('mini.shared.goneDetail'), kind: 'gone',
    })
  })

  it('领域文案仍然透出：用户不存在 / 会话不存在不能被吞成通用句', () => {
    expect(describePageError(gone('用户不存在')).text).toBe('用户不存在')
    expect(describePageError(gone('会话不存在')).text).toBe('会话不存在')
  })
})

describe('remedyLabelOf（提交失败时的「下一步」：只给能一键抵达的出口）', () => {
  it('学校同时限制两列时给学校帮助', () => {
    const error = new V2ApiError({ code: 'SCHOOL_ACTION_DENIED', number: 30007, httpStatus: 403,
      message: '当前学校准入规则限制了此操作', traceId: 't', retryable: false, envelope: true,
      details: { recovery: 'SCHOOL_HELP' } })
    expect(remedyLabelOf(error)).toBe('帮助与客服')
  })
  it('个人处分拒绝给本人回执与申诉入口，不显示内部案件事实', () => {
    const error = new V2ApiError({ code: 'SCHOOL_ACTION_DENIED', number: 30007, httpStatus: 403,
      message: '当前操作受校级个人处分限制', traceId: 't', retryable: false, envelope: true,
      details: { reasonCode: 'USER_SANCTION', recovery: 'SCHOOL_SANCTIONS', recoveryPath: '/v2/pages/sanctions/index' } })
    expect(remedyLabelOf(error)).toBe('查看处分回执')
    expect(remedyUrlOf(error)).toBe('/v2/pages/sanctions/index')
    expect(describePageError(error).kind).toBe('schoolSanctions')
  })
  function apiError(overrides: { code: string; httpStatus: number }): V2ApiError {
    return new V2ApiError({
      code: overrides.code, number: 35_001, httpStatus: overrides.httpStatus,
      message: 'x', traceId: 't', retryable: false, details: {}, envelope: true,
    })
  }

  it('学生认证家族 → 去完成学生认证', () => {
    expect(remedyLabelOf(apiError({ code: 'STUDENT_VERIFICATION_REQUIRED', httpStatus: 403 }))).toBe('去完成学生认证')
    expect(remedyLabelOf(apiError({ code: 'STUDENT_VERIFICATION_EXPIRED', httpStatus: 403 }))).toBe('去完成学生认证')
    // 35_009 是 403：引导按**码**判，不是"401→登录 / 403→认证"这种按状态硬切
    // ——同是 403 的 USER_BLOCKED / ACCOUNT_DISABLED / ACCESS_DENIED 没有出口（见下一条用例）。
    expect(remedyLabelOf(apiError({ code: 'CONTENT_VISIBILITY_DENIED', httpStatus: 403 }))).toBe('去完成学生认证')
  })

  it('认证家族 → 去登录（按码与按 401 两条路都认）', () => {
    expect(remedyLabelOf(apiError({ code: 'AUTH_TOKEN_EXPIRED', httpStatus: 401 }))).toBe('去登录')
    expect(remedyLabelOf(apiError({ code: 'AUTH_TOKEN_EXPIRED', httpStatus: 400 }))).toBe('去登录')
    expect(remedyLabelOf(apiError({ code: 'WHATEVER', httpStatus: 401 }))).toBe('去登录')
  })

  it('应用内无处可去的原因如实不给出口（给一个点不动的按钮比不给更糟）', () => {
    // 拉黑关系 / 账号停用 / 权限不足：服务端文案已是真实原因，但客户端没有对应页面
    expect(remedyLabelOf(apiError({ code: 'USER_BLOCKED', httpStatus: 403 }))).toBeNull()
    expect(remedyLabelOf(apiError({ code: 'ACCOUNT_DISABLED', httpStatus: 403 }))).toBeNull()
    expect(remedyLabelOf(apiError({ code: 'ACCESS_DENIED', httpStatus: 403 }))).toBeNull()
    expect(remedyLabelOf(apiError({ code: 'CONTENT_DELETED', httpStatus: 410 }))).toBeNull()
  })

  it('非契约错误与空输入一律 null', () => {
    expect(remedyLabelOf(new NetworkError('timeout'))).toBeNull()
    expect(remedyLabelOf(new Error('boom'))).toBeNull()
    expect(remedyLabelOf(null)).toBeNull()
    expect(remedyLabelOf(undefined)).toBeNull()
  })
})

describe('diagnosticOf（traceId 诊断码）', () => {
  it('契约错误返回 traceId 供报障定位', () => {
    const error = new V2ApiError({
      code: 'INTERNAL_ERROR', number: 10_500, httpStatus: 500,
      message: '网关异常', traceId: 'trace-abc-123', retryable: true, details: {}, envelope: true,
    })
    expect(diagnosticOf(error)).toBe('trace-abc-123')
  })

  it('非契约错误与空 traceId 如实返回空串，不编造', () => {
    expect(diagnosticOf(new Error('boom'))).toBe('')
    expect(diagnosticOf(new NetworkError('t'))).toBe('')
    const noTrace = new V2ApiError({
      code: 'INTERNAL_ERROR', number: 10_500, httpStatus: 500,
      message: 'x', traceId: '', retryable: false, details: {}, envelope: false,
    })
    expect(diagnosticOf(noTrace)).toBe('')
  })
})

describe('uuidV7（时间有序去重 ID）', () => {
  it('版本位为 7、variant 位落在 8-b，格式为标准 UUID', () => {
    const value = uuidV7()
    expect(value).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/)
  })

  it('固定随机源 + 固定时间 → 确定性输出；时间变则 ID 变', () => {
    const makeRandom = (): (() => number) => {
      let call = 0
      return () => {
        call += 1
        return ((call * 37) % 256) / 256
      }
    }
    expect(uuidV7(1_700_000_000_000, makeRandom())).toBe(uuidV7(1_700_000_000_000, makeRandom()))
    expect(uuidV7(1_700_000_000_001, makeRandom())).not.toBe(uuidV7(1_700_000_000_000, makeRandom()))
  })
})

describe('formatCount（threads.com 中文计数口径）', () => {
  it('万以内千分位：1,161 / 7,889；0 与 undefined 如实空串', () => {
    expect(formatCount(1161)).toBe('1,161')
    expect(formatCount(7889)).toBe('7,889')
    expect(formatCount(231)).toBe('231')
    expect(formatCount(0)).toBe('')
    expect(formatCount(undefined)).toBe('')
  })

  it('过万折算「N万」一位小数：12,345 → 1.2万；1,211,000 → 121.1万；≥1 亿取整万', () => {
    expect(formatCount(12_345)).toBe('1.2万')
    expect(formatCount(1_211_000)).toBe('121.1万')
    expect(formatCount(10_000)).toBe('1万')
    expect(formatCount(123_456_789)).toBe('12346万')
  })
})

describe('relativeTimeCn（threads.com 中文时间口径，2026-10-09 复测）', () => {
  it('1 小时内分钟、24 小时内小时，均不带「前」', () => {
    const now = Date.now()
    expect(relativeTimeCn(new Date(now - 30_000).toISOString())).toBe('刚刚')
    expect(relativeTimeCn(new Date(now - 16 * 60_000).toISOString())).toBe('16分钟')
    expect(relativeTimeCn(new Date(now - 5 * 3_600_000).toISOString())).toBe('5小时')
  })

  it('跨天一律全日期 YYYY-M-D（含年份，无「N天」档）', () => {
    expect(relativeTimeCn('2026-06-27T08:00:00Z')).toBe('2026-6-27')
    expect(relativeTimeCn('2025-12-31T23:59:59Z')).toBe('2025-12-31')
  })
})

describe('parseYuanToMinor — 用户输入的"元"到分，不许浮点参与', () => {
  it.each([
    ['12', 1200],
    ['12.5', 1250],
    ['12.50', 1250],
    ['0.01', 1],
    [' 12.50 ', 1250],
  ])('%s → %i 分', (input, expected) => {
    expect(parseYuanToMinor(input)).toBe(expected)
  })

  it.each(['', '   ', '0', '0.00', '-1', '1.005', '2.675', '.5', '1.2.3', 'abc', '1e3', '01', '90071992547409.92'])(
    '%s 判为不合法（null），而不是被静默舍入',
    (input) => {
      expect(parseYuanToMinor(input)).toBeNull()
    },
  )

  it('钉住旧写法的错处：Number(yuan)*100 会替三位小数编出一个金额，新口径直接拒收', () => {
    // 本次修复要消灭的行为：旧口径照样返回一个整数（下面两发是实测值），
    // 于是"最多两位小数"的承诺在 UI 与代码之间不一致；新口径把同样的输入判为 null。
    expect(Math.round(Number('1.005') * 100)).toBe(100)
    expect(Math.round(Number('2.675') * 100)).toBe(268)
    expect(parseYuanToMinor('1.005')).toBeNull()
    expect(parseYuanToMinor('2.675')).toBeNull()
  })
})
