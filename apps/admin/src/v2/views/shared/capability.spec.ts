/**
 * 能力登记表的自检：每条缺口必须有出处与文案，键名必须可预测。
 *
 * 这个文件不测"服务端有没有装配"（那要真进程），它测的是**登记表本身能不能被信**——
 * 页面按 `capabilityNotice(key)` 决定禁用还是放开，键拼错或条目缺出处就会把一个假按钮放出去。
 */
import { describe, expect, it } from 'vitest'
import {
  allCapabilityGaps,
  capabilityGap,
  capabilityNotice,
  isBlockedAction,
  orderActionKey,
  pageActionKey,
  userActionKey,
} from './capability'

describe('服务端能力登记表', () => {
  it('每条都有 key/文案/出处，且 key 不重复', () => {
    const gaps = allCapabilityGaps()
    expect(gaps.length).toBeGreaterThanOrEqual(15)
    const seen = new Set<string>()
    for (const gap of gaps) {
      expect(gap.key, 'key 不能为空').toMatch(/^(GET|POST|PUT|PATCH|DELETE) \/api\/v2\/[a-z/-]+/)
      expect(gap.notice.length, `${gap.key} 缺文案`).toBeGreaterThan(8)
      expect(gap.evidence, `${gap.key} 缺服务端出处`).toMatch(/#[A-Za-z]+/)
      expect(['action', 'field', 'filter']).toContain(gap.kind)
      expect(seen.has(gap.key), `重复的 key: ${gap.key}`).toBe(false)
      seen.add(gap.key)
    }
  })

  it('键拼法与页面一致：动作类带 #ACTION，跨业务类型带 @BIZ', () => {
    expect(userActionKey('RESET_CREDENTIAL')).toBe('POST /api/v2/admin/users#RESET_CREDENTIAL')
    expect(orderActionKey('FORCE_RELEASE_ESCROW', 'ERRAND')).toBe('POST /api/v2/admin/orders#FORCE_RELEASE_ESCROW@ERRAND')
    expect(orderActionKey('FORCE_RELEASE_ESCROW', 'SECONDHAND')).toBe('POST /api/v2/admin/orders#FORCE_RELEASE_ESCROW')
    expect(pageActionKey('OFFLINE')).toBe('POST /api/v2/admin/pages#OFFLINE')
  })

  it('账号动作只剩重置密码被拦：会话吊销与版主授予/回收已可用（台账 §41）', () => {
    for (const action of ['DISABLE', 'ENABLE', 'REVOKE_SESSIONS', 'GRANT_MODERATOR', 'REVOKE_MODERATOR']) {
      expect(isBlockedAction(userActionKey(action)), `${action} 服务端已装配，不该再按在按钮上`).toBe(false)
    }
    // RESET_CREDENTIAL 仍然按住，但按住的理由是**运行时**的 SMS 渠道接线，不是"服务端没做"
    expect(isBlockedAction(userActionKey('RESET_CREDENTIAL'))).toBe(true)
    expect(capabilityNotice(userActionKey('RESET_CREDENTIAL')) ?? '').toContain('503 CAPABILITY_NOT_CONFIGURED')
    // 回归守卫：旧文案"没有出站通道 / 设新密码等于造僵尸账号"已被实现推翻（resetCredentialReceipt
    // 全程 fail-closed：先判渠道、再验手机号、最后才旋转凭据），那两句是负向误导，不许回来。
    expect(capabilityNotice(userActionKey('RESET_CREDENTIAL')) ?? '').not.toContain('没有向用户投递临时凭据的出站通道')
    expect(capabilityNotice(userActionKey('RESET_CREDENTIAL')) ?? '').not.toContain('僵尸')
  })

  it('跑腿放款已装配（ErrandApplicationService#releaseEarning），与二手放款同样可用', () => {
    expect(isBlockedAction(orderActionKey('FORCE_RELEASE_ESCROW', 'ERRAND'))).toBe(false)
    expect(isBlockedAction(orderActionKey('FORCE_RELEASE_ESCROW', 'SECONDHAND'))).toBe(false)
  })

  it('板块/活动新建已装配（Agent D 整改）：action 登记摘除，无列字段（description/location/cover）改为 field 登记', () => {
    expect(isBlockedAction('POST /api/v2/admin/boards')).toBe(false)
    expect(isBlockedAction('POST /api/v2/admin/activities')).toBe(false)
    expect(capabilityGap('POST /api/v2/admin/boards#description')?.kind).toBe('field')
    expect(capabilityGap('POST /api/v2/admin/activities#location')?.kind).toBe('field')
    expect(capabilityGap('POST /api/v2/admin/activities#coverMediaId')?.kind).toBe('field')
  })

  it('导出四主体与页面下线/课程 CSV 已装配（Agent D 整改）：action 登记整条摘除，取件路由缺口保留在册', () => {
    // 板块/活动列表投影修复后这两条"必然 500"登记已摘
    expect(isBlockedAction('GET /api/v2/admin/boards')).toBe(false)
    expect(isBlockedAction('GET /api/v2/admin/activities')).toBe(false)
    // 九个契约取值全部有读规格：PAYMENTS/LEDGER/VERIFICATIONS/AUDIT_LOGS 的 action 登记整条删除
    for (const open of ['PAYMENTS', 'LEDGER', 'VERIFICATIONS', 'AUDIT_LOGS']) {
      expect(capabilityGap(`POST /api/v2/admin/exports#${open}`), open).toBeUndefined()
    }
    // 页面下线与课程 CSV 同批装配
    expect(capabilityGap('POST /api/v2/admin/pages#OFFLINE')).toBeUndefined()
    expect(capabilityGap('POST /api/v2/admin/courses#CSV')).toBeUndefined()
    // 取不到件是独立一条：worker 已装配（AdminExportJobWorker#download），但契约仍然只有
    // POST /admin/exports 一条路由，没有任何取件路由把已完成任务的签名地址交还客户端
    expect(capabilityGap('POST /api/v2/admin/exports#downloadUrl')).toBeUndefined()
    // 旧的"九个取值与 subjectType 零交集"整条早已失效：交付层补了词表翻译，
    // 五个取值今天真能建任务。登记留着就会按住一个做得成的动作。
    expect(capabilityGap('POST /api/v2/admin/exports#resource')).toBeUndefined()
    for (const open of ['CONTENTS', 'USERS', 'ORDERS', 'RATINGS', 'FEEDBACK']) {
      expect(capabilityGap(`POST /api/v2/admin/exports#${open}`), open).toBeUndefined()
    }
    expect(capabilityNotice('POST /api/v2/admin/users#DISABLE@SELF') ?? '').toContain('自己的账号')
    expect(capabilityNotice('POST /api/v2/admin/announcements#Idempotency-Key') ?? '').toContain('两条公告')
    // actorId 形状：W1 复查轮（ffe943b8）补了 parseActorId → 400 VALIDATION_FAILED，
    // "500 而不是 400"这条登记随之失效；页面的客户端守卫留着，但不再是一张缺口登记。
    expect(capabilityGap('GET /api/v2/admin/audit-logs#actorId')).toBeUndefined()
    // 审计的 action/时间窗在服务端参与查询（HEAD 事实），所以它们不再是登记缺口
    expect(capabilityGap('GET /api/v2/admin/audit-logs#action')).toBeUndefined()
    // 审计 state 恒定那条已失效：V28 给表补了 outcome，toView 按 APPLIED/DENIED/UNKNOWN 三态下发，
    // 「结果」列重新成为判断依据。登记留着就等于宣称"这一列还是假的"。
    expect(capabilityGap('GET /api/v2/admin/audit-logs#state')).toBeUndefined()
  })

  it('评价改写已装配（服务端 EDITED 分支成立，契约补 newComment）：action 登记摘除，改写按钮放开', () => {
    expect(isBlockedAction('POST /api/v2/admin/ratings#EDITED')).toBe(false)
    expect(capabilityGap('POST /api/v2/admin/ratings#EDITED')).toBeUndefined()
  })

  it('列表筛选缺口齐全：每个做本地筛选的页面都要有自己那条 filter 登记', () => {
    // 这些键是页面 LOCAL_FILTER 开关的坐标（见 shared/local-filter-gating.spec.ts）：
    // 少一条，页面就会在没有服务端事实支撑的情况下挂着本地谓词。
    // users 只剩 keyword 一条，而且它是**决定留下**的那种：账号表上手机号只有 HMAC 索引，
    // 按掩码列 LIKE 等于把"猜完整手机号"变成一次可查询的枚举（切片四给 verification 补了事实源）。
    for (const key of [
      'GET /api/v2/admin/users#keyword',
      // §72：门禁 G 段扫出来的第一条真缺口。它没有页面挂开关，但语义同样是"这枚参数不参与查询"，
      // 所以照样是 filter 类（认领关系见 local-filter-gating.spec 的 UNCLAIMED_FILTER_GAPS）。
      'GET /api/v2/admin/stats/overview#topN',
    ]) {
      expect(capabilityGap(key)?.kind, key).toBe('filter')
    }
    // 另一半：切片一接了五条 state，切片三又接了 contents(state+reviewOnly)、orders(bizType+state)、
    // courses(keyword)，切片四接了 users(verification)——条目留着就等于页面还在本地筛。
    for (const key of [
      'GET /api/v2/admin/announcements#state', 'GET /api/v2/admin/pages#state',
      'GET /api/v2/admin/activities#state', 'GET /api/v2/admin/ratings#state',
      'GET /api/v2/admin/feedback#state', 'GET /api/v2/admin/contents#state',
      'GET /api/v2/admin/orders#bizType', 'GET /api/v2/admin/courses#keyword',
      'GET /api/v2/admin/users#verification',
    ]) {
      expect(capabilityGap(key), `${key} 服务端已参与查询，条目必须整条删除`).toBeUndefined()
    }
  })

  it('筛选类缺口标成 filter，页面据此把控件说明成本地筛选', () => {
    expect(capabilityGap('GET /api/v2/admin/users#keyword')?.kind).toBe('filter')
    // V36 给 feedback_ticket 补了 reply 三格，回复**有落点**：这条登记整条摘除，
    // 留着就是宣称"回复不落库"，与页面自己渲染的 repliedAt 列自相矛盾。
    expect(capabilityGap('POST /api/v2/admin/feedback#reply'), '回复已入库，登记不得复活').toBeUndefined()
  })
})
