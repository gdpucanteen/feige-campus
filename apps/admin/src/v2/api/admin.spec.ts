/**
 * admin.ts 全量出口规格测试。
 *
 * 本文件把 `v2/api/admin.ts` 的每一个 HTTP 出口钉在"路径 + 方法 + 幂等/跳过重试选项"上：
 * 这些薄封装的价值就在这三点，写错一处页面就会打到不存在的端点或悄悄重放写请求。
 * 客户端（apiClient）整体替身，只验证本模块的构造行为，不重复验证 client 自身（另有 client.spec.ts）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => {
  const get = vi.fn(() => Promise.resolve({}))
  const post = vi.fn(() => Promise.resolve({}))
  const put = vi.fn(() => Promise.resolve({}))
  const del = vi.fn(() => Promise.resolve(undefined))
  const page = vi.fn(() => Promise.resolve({ items: [], nextCursor: null }))
  return {
    get,
    post,
    put,
    del,
    page,
    apiClient: {
      get,
      post,
      put,
      del,
      page,
      currentIdempotencyKey: vi.fn(() => null),
      currentAccessToken: vi.fn(() => 'access-token'),
      options: { baseUrl: 'https://api.test', clientVersion: '9.9.9' },
    },
  }
})

vi.mock('./client', () => ({
  apiClient: mocks.apiClient,
  generateIdempotencyKey: vi.fn(() => 'idem-fixed'),
  // admin.ts 的佣金对账出口用原始信封取顶层合计；替身只保留游标三格，足够钉住"合计没被丢"。
  normalizePage: (value: { items?: unknown[]; nextCursor?: string | null; hasMore?: boolean }) => ({
    items: value.items ?? [],
    nextCursor: value.nextCursor ?? null,
    hasMore: value.hasMore ?? false,
  }),
  V2ApiError: class V2ApiError extends Error {},
}))

import * as admin from './admin'

beforeEach(() => {
  vi.clearAllMocks()
})

/** 写请求（幂等 + 不重试）的公共选项断言体。 */
const WRITE_OPTS = { skipRetry: true, idempotencyKey: 'idem-fixed' }

// ─────────────────── 游标分页读取（page） ───────────────────
const pageCases: Array<[string, () => unknown, string]> = [
  ['listAdminContents', () => admin.listAdminContents(), '/api/v2/admin/contents'],
  ['listAdminTopics', () => admin.listAdminTopics(), '/api/v2/admin/topics'],
  ['listAdminReports', () => admin.listAdminReports(), '/api/v2/admin/reports'],
  ['listAdminUsers', () => admin.listAdminUsers(), '/api/v2/admin/users'],
  ['listAdminOrders', () => admin.listAdminOrders(), '/api/v2/admin/orders'],
  ['listAdminRiders', () => admin.listAdminRiders(), '/api/v2/admin/errand/riders'],
  ['listAdminErrandOrders', () => admin.listAdminErrandOrders(), '/api/v2/admin/errand/orders'],
  ['listErrandRescueQueue', () => admin.listErrandRescueQueue(), '/api/v2/admin/errand/rescue-queue'],
  ['listBoards', () => admin.listBoards(), '/api/v2/admin/boards'],
  ['listAnnouncements', () => admin.listAnnouncements(), '/api/v2/admin/announcements'],
  ['listPages', () => admin.listPages(), '/api/v2/admin/pages'],
  ['listActivities', () => admin.listActivities(), '/api/v2/admin/activities'],
  ['listCourses', () => admin.listCourses(), '/api/v2/admin/courses'],
  ['listRatings', () => admin.listRatings(), '/api/v2/admin/ratings'],
  ['listFeedback', () => admin.listFeedback(), '/api/v2/admin/feedback'],
  ['listAuditLogs', () => admin.listAuditLogs(), '/api/v2/admin/audit-logs'],
  ['listAdminVerifications', () => admin.listAdminVerifications(), '/api/v2/admin/verifications'],
  ['listAiUsage', () => admin.listAiUsage(), '/api/v2/ai/usage'],
  ['listErrandSlaTasks', () => admin.listErrandSlaTasks(), '/api/v2/admin/errand/sla-tasks'],
  ['listErrandZones', () => admin.listErrandZones(), '/api/v2/admin/errand/zones'],
  ['listAdminWithdrawals', () => admin.listAdminWithdrawals(), '/api/v2/admin/withdrawals'],
]

describe('admin.ts 游标分页出口', () => {
  it.each(pageCases)('%s → page(%s)', async (_name, call, path) => {
    await call()
    expect(mocks.page).toHaveBeenCalledWith(path, {})
  })

  it('listSecondhandReviewQueue 透传查询与选项', async () => {
    const query = { state: 'REVIEWING' } as never
    const options = { skipCache: true }
    await admin.listSecondhandReviewQueue(query, options)
    expect(mocks.page).toHaveBeenCalledWith('/api/v2/admin/secondhand/listings', query, options)
  })

  it('佣金对账保留契约顶层合计 platformRevenueTotalMinor（page() 归一化会把它丢掉）', async () => {
    mocks.get.mockResolvedValueOnce({
      items: [], nextCursor: null, hasMore: false, platformRevenueTotalMinor: 12_345,
    })
    const page = await admin.listSecondhandFeeSnapshots({ limit: 50 } as never)
    expect(page.platformRevenueTotalMinor).toBe(12_345)
    expect(mocks.get).toHaveBeenCalledWith('/api/v2/admin/secondhand/fee-snapshots', { limit: 50 }, undefined)
  })
})

// ─────────────────── GET 读取（含 skipCache 语义） ───────────────────
describe('admin.ts GET 出口', () => {
  it.each<[string, () => unknown, string]>([
    ['getAdminContent', () => admin.getAdminContent('c-1'), '/api/v2/admin/contents/c-1'],
    ['getAdminComment', () => admin.getAdminComment('cm-1'), '/api/v2/admin/comments/cm-1'],
    ['getSecondhandGlobalSettings', () => admin.getSecondhandGlobalSettings(), '/api/v2/admin/secondhand/settings'],
    ['getPageDraft', () => admin.getPageDraft('p-1'), '/api/v2/admin/pages/p-1/drafts'],
    ['listPageRevisions', () => admin.listPageRevisions('p-1'), '/api/v2/admin/pages/p-1/revisions'],
    ['getPageRevision', () => admin.getPageRevision('p-1', 3), '/api/v2/admin/pages/p-1/revisions/3'],
    ['getAdminMediaDownloadUrl', () => admin.getAdminMediaDownloadUrl('m-1'), '/api/v2/admin/media/m-1/download-url'],
    ['getAdminMediaAuditUrl', () => admin.getAdminMediaAuditUrl('m-1'), '/api/v2/admin/media/m-1/audit-url'],
    ['getExport', () => admin.getExport('job-1'), '/api/v2/admin/exports/job-1'],
    ['getAccessPolicy', () => admin.getAccessPolicy('t-1'), '/api/v2/admin/schools/t-1/access-policy'],
    ['getMediaDownloadUrl', () => admin.getMediaDownloadUrl('m-1'), '/api/v2/media/m-1/download-url'],
  ])('%s → get(%s)', async (_name, call, path) => {
    await call()
    expect(mocks.get).toHaveBeenCalledWith(path, undefined, undefined)
  })

  // 这三枚都走 skipCache（订单详情/配置板/证据 URL 必须拿最新），调用形状是 `get(path, undefined, { skipCache: true })`，
  // 因此不进上面"通用 get"表——否则通用表的 `undefined` 三参断言会把它们误判成红。
  it.each<[string, () => unknown, string]>([
    ['getAdminErrandOrder', () => admin.getAdminErrandOrder('o-1'), '/api/v2/admin/errand/orders/o-1'],
    ['getErrandConfig', () => admin.getErrandConfig(), '/api/v2/admin/errand/config'],
    ['getVerificationEvidenceUrl', () => admin.getVerificationEvidenceUrl('v-1'), '/api/v2/admin/verifications/v-1/evidence-url'],
    ['getAdminRiderEarnings', () => admin.getAdminRiderEarnings('r-1'), '/api/v2/admin/errand/riders/r-1/earnings'],
  ])('%s → get(%s) 且跳过缓存', async (_name, call, path) => {
    await call()
    expect(mocks.get).toHaveBeenCalledWith(path, undefined, { skipCache: true })
  })

  it('getForumSettings 走 skipCache', async () => {
    await admin.getForumSettings()
    expect(mocks.get).toHaveBeenCalledWith('/api/v2/admin/forum/settings', undefined, { skipCache: true })
  })

  it('getSecondhandUserProfile 把 reason 作为查询参数', async () => {
    await admin.getSecondhandUserProfile('u-1', '仲裁取证')
    expect(mocks.get).toHaveBeenCalledWith('/api/v2/admin/secondhand/users/u-1/profile', { reason: '仲裁取证' }, undefined)
  })

  // ── 私信治理与订单沟通记录（IM 打磨 2026-10-24）：查看即审计，reason 必须随查询参数下发 ──

  it('listOrderConversation 把 reason 作为查询参数（查看即审计）', async () => {
    await admin.listOrderConversation('o-1', '客诉取证')
    expect(mocks.get).toHaveBeenCalledWith('/api/v2/admin/orders/o-1/conversation', { reason: '客诉取证' }, undefined)
  })

  it('listUserDmConversations 带 reason + 游标查询且跳过缓存', async () => {
    await admin.listUserDmConversations('u-1', '骚扰处置', { limit: 20 })
    expect(mocks.page).toHaveBeenCalledWith('/api/v2/admin/users/u-1/dm-conversations',
      { reason: '骚扰处置', limit: 20 }, { skipCache: true })
  })

  it('listUserDmMessages 带 reason + conversationId 且跳过缓存', async () => {
    await admin.listUserDmMessages('u-1', '骚扰处置', 'c-1', 200)
    expect(mocks.get).toHaveBeenCalledWith('/api/v2/admin/users/u-1/dm-messages',
      { reason: '骚扰处置', conversationId: 'c-1', limit: 200 }, { skipCache: true })
  })

  it('lookupSecondhandUserByPhone 带 phone+reason 且跳过缓存', async () => {
    await admin.lookupSecondhandUserByPhone('13800000000', '用户申诉')
    expect(mocks.get).toHaveBeenCalledWith(
      '/api/v2/admin/secondhand/users/lookup',
      { phone: '13800000000', reason: '用户申诉' },
      { skipCache: true },
    )
  })

  it('getAdminUserErrandProfile 带查询参数且跳过缓存', async () => {
    const query = { reason: '风控核查' } as never
    await admin.getAdminUserErrandProfile('u-1', query)
    expect(mocks.get).toHaveBeenCalledWith('/api/v2/admin/users/u-1/errand-profile', query, { skipCache: true })
  })

  it('listAdminMedia 透传查询与选项', async () => {
    await admin.listAdminMedia({ limit: 20 })
    expect(mocks.get).toHaveBeenCalledWith('/api/v2/admin/media', { limit: 20 }, undefined)
  })

  it('statsOverview 走 skipCache', async () => {
    await admin.statsOverview({ range: '7d' } as never)
    expect(mocks.get).toHaveBeenCalledWith('/api/v2/admin/stats/overview', { range: '7d' }, { skipCache: true })
  })

  it('listCampuses 走 skipCache', async () => {
    await admin.listCampuses()
    expect(mocks.get).toHaveBeenCalledWith('/api/v2/admin/campuses', undefined, { skipCache: true })
  })

  it('getPaymentChannelSettings 走 skipCache', async () => {
    await admin.getPaymentChannelSettings()
    expect(mocks.get).toHaveBeenCalledWith('/api/v2/admin/settings/payment-channels', undefined, { skipCache: true })
  })

  it('getPermissionCatalog 走 skipCache', async () => {
    await admin.getPermissionCatalog()
    expect(mocks.get).toHaveBeenCalledWith('/api/v2/admin/permissions', undefined, { skipCache: true })
  })

  it('listAdminRoles 固定 limit=100', async () => {
    await admin.listAdminRoles()
    expect(mocks.get).toHaveBeenCalledWith('/api/v2/admin/roles', { limit: 100 }, undefined)
  })

  it('listRoleMembers 透传游标查询', async () => {
    await admin.listRoleMembers('r-1', { cursor: 'c', limit: 10 })
    expect(mocks.get).toHaveBeenCalledWith('/api/v2/admin/roles/r-1/members', { cursor: 'c', limit: 10 }, undefined)
  })

  it('getAccountRole 走 skipCache', async () => {
    await admin.getAccountRole('a-1')
    expect(mocks.get).toHaveBeenCalledWith('/api/v2/admin/users/a-1/role', undefined, { skipCache: true })
  })

  it('getAdminUserDetail 走 skipCache（敏感读取不缓存，每次进抽屉重取）', async () => {
    await admin.getAdminUserDetail('u-1')
    expect(mocks.get).toHaveBeenCalledWith('/api/v2/admin/users/u-1', undefined, { skipCache: true })
  })

  it('grantAdminUserVerification 打 grant 端点、幂等且跳过重试', async () => {
    const body = { studentNumber: '20260001', reason: '本人持学生证到办公室核验' }
    await admin.grantAdminUserVerification('u-1', body)
    expect(mocks.post).toHaveBeenCalledWith('/api/v2/admin/users/u-1/verification/grant', body, WRITE_OPTS)
  })

  it('adminDeleteListingComment 也是写出口：幂等 + 不重试（弱网重放不能二次删除）', async () => {
    await admin.adminDeleteListingComment('c-1', '泄露联系方式')
    expect(mocks.post).toHaveBeenCalledWith(
      '/api/v2/admin/secondhand/comments/c-1/delete', { reason: '泄露联系方式' }, WRITE_OPTS)
  })

  it('listErrandRiskAppeals 透传查询（非游标有界集合）', async () => {
    const query = { status: 'PENDING' } as never
    await admin.listErrandRiskAppeals(query)
    expect(mocks.get).toHaveBeenCalledWith('/api/v2/admin/errand/risk-appeals', query, undefined)
  })
})

// ─────────────────── POST 写操作 ───────────────────
describe('admin.ts POST 出口', () => {
  it('createAdminTopic 幂等且跳过重试', async () => {
    await admin.createAdminTopic('考研')
    expect(mocks.post).toHaveBeenCalledWith('/api/v2/admin/topics', { name: '考研' }, WRITE_OPTS)
  })

  it('公告创建/编辑/撤回都带 Idempotency-Key 且跳过自动重试', async () => {
    const body = {} as never
    await admin.createAnnouncement(body)
    await admin.updateAnnouncement('a-1', body)
    await admin.withdrawAnnouncement('a-1')
    expect(mocks.post).toHaveBeenCalledWith('/api/v2/admin/announcements', body, WRITE_OPTS)
    expect(mocks.put).toHaveBeenCalledWith('/api/v2/admin/announcements/a-1', body, WRITE_OPTS)
    expect(mocks.post).toHaveBeenCalledWith('/api/v2/admin/announcements/a-1/withdraw', undefined, WRITE_OPTS)
  })

  it('decideReport 幂等且跳过重试', async () => {
    const body = { decision: 'UPHELD', reason: '违规' } as never
    await admin.decideReport('r-1', body)
    expect(mocks.post).toHaveBeenCalledWith('/api/v2/admin/reports/r-1/decision', body, WRITE_OPTS)
  })

  it('reviewSecondhandListing 透传选项', async () => {
    const body = { decision: 'APPROVE' } as never
    await admin.reviewSecondhandListing('l-1', body)
    expect(mocks.post).toHaveBeenCalledWith('/api/v2/admin/secondhand/listings/l-1/review', body, undefined)
  })

  it.each<[string, () => unknown, string]>([
    ['resetErrandReceiptCode', () => admin.resetErrandReceiptCode('o-1', {} as never), '/api/v2/admin/errand/orders/o-1/receipt-code/reset'],
    ['viewAdminErrandContact', () => admin.viewAdminErrandContact('o-1', {} as never), '/api/v2/admin/errand/orders/o-1/contact'],
    ['resolveErrandDispute', () => admin.resolveErrandDispute('o-1', {} as never), '/api/v2/admin/errand/orders/o-1/dispute/resolve'],
    ['resolveErrandPostCompletionDispute', () => admin.resolveErrandPostCompletionDispute('o-1', {} as never), '/api/v2/admin/errand/orders/o-1/post-completion-dispute/resolve'],
    ['markErrandRisk', () => admin.markErrandRisk('o-1', {} as never), '/api/v2/admin/errand/orders/o-1/risk'],
    ['declareErrandRiderDefault', () => admin.declareErrandRiderDefault('o-1', {} as never), '/api/v2/admin/errand/orders/o-1/rider-default'],
    ['approveErrandRider', () => admin.approveErrandRider('rd-1', {} as never), '/api/v2/admin/errand/riders/rd-1/approve'],
    ['suspendErrandRider', () => admin.suspendErrandRider('rd-1', {} as never), '/api/v2/admin/errand/riders/rd-1/suspend'],
    ['denyErrandRider', () => admin.denyErrandRider('rd-1', {} as never), '/api/v2/admin/errand/riders/rd-1/deny'],
    ['createErrandConfigDraft', () => admin.createErrandConfigDraft({} as never), '/api/v2/admin/errand/config/drafts'],
    ['publishErrandConfig', () => admin.publishErrandConfig('d-1', {} as never), '/api/v2/admin/errand/config/drafts/d-1/publish'],
    ['rollbackErrandConfig', () => admin.rollbackErrandConfig({} as never), '/api/v2/admin/errand/config/rollback'],
  ])('%s → post(%s) 且跳过重试', async (_name, call, path) => {
    await call()
    expect(mocks.post).toHaveBeenCalledWith(path, expect.anything(), { skipRetry: true })
  })

  it.each<[string, () => unknown, string]>([
    ['moderateContent', () => admin.moderateContent({} as never), '/api/v2/admin/contents'],
    ['actOnUser', () => admin.actOnUser({} as never), '/api/v2/admin/users'],
    ['createBoard', () => admin.createBoard({} as never), '/api/v2/admin/boards'],
    ['releasePage', () => admin.releasePage({} as never), '/api/v2/admin/pages'],
    ['createActivity', () => admin.createActivity({} as never), '/api/v2/admin/activities'],
    ['importCourses', () => admin.importCourses({} as never), '/api/v2/admin/courses'],
    ['moderateRating', () => admin.moderateRating({} as never), '/api/v2/admin/ratings'],
    ['replyFeedback', () => admin.replyFeedback({} as never), '/api/v2/admin/feedback'],
    ['createExport', () => admin.createExport({} as never), '/api/v2/admin/exports'],
    ['createMedia', () => admin.createMedia({} as never), '/api/v2/media'],
    ['createAiConversation', () => admin.createAiConversation({} as never), '/api/v2/ai/conversations'],
  ])('%s → post(%s)', async (_name, call, path) => {
    await call()
    expect(mocks.post).toHaveBeenCalledWith(path, expect.anything(), undefined)
  })

  it('actOnOrder 强制跳过重试（资金动作不自动重放）', async () => {
    await admin.actOnOrder({} as never)
    expect(mocks.post).toHaveBeenCalledWith('/api/v2/admin/orders', expect.anything(), { skipRetry: true })
  })

  it('settleActivity 落在 /activities/{id}/settle 且跳过自动重试（封账不重放）', async () => {
    await admin.settleActivity('a-1')
    expect(mocks.post).toHaveBeenCalledWith('/api/v2/admin/activities/a-1/settle', undefined, { skipRetry: true })
  })

  it.each<[string, () => unknown]>([
    ['getAdminCompensationCase', () => admin.getAdminCompensationCase('c-1')],
    ['resolveAdminCompensationCase', () => admin.resolveAdminCompensationCase('c-1', {} as never)],
    ['reverseAdminCompensationCase', () => admin.reverseAdminCompensationCase('c-1', {} as never)],
    ['listAdminCompensationOriginalEvents', () => admin.listAdminCompensationOriginalEvents('c-1')],
    ['retryAdminRefund', () => admin.retryAdminRefund('r-1')],
    ['releaseAdminRefundReservation', () => admin.releaseAdminRefundReservation('r-1', {} as never)],
    ['completeAdminWithdrawal', () => admin.completeAdminWithdrawal('w-1', '核对到账')],
    ['rejectAdminWithdrawal', () => admin.rejectAdminWithdrawal('w-1', '资料不全')],
    ['confirmAdminWithdrawalPayoutSucceeded', () => admin.confirmAdminWithdrawalPayoutSucceeded('w-1', '渠道已出款')],
    ['confirmAdminWithdrawalPayoutFailed', () => admin.confirmAdminWithdrawalPayoutFailed('w-1', '渠道退票')],
    ['listSensitiveWords', () => admin.listSensitiveWords()],
    ['addSensitiveWords', () => admin.addSensitiveWords(['赌博'], '合规词库')],
    ['setSensitiveWordState', () => admin.setSensitiveWordState('s-1', true, 1, '复核')],
    ['removeSensitiveWord', () => admin.removeSensitiveWord('s-1', '误加')],
    ['getPaymentChannelRuntime', () => admin.getPaymentChannelRuntime()],
    ['savePaymentChannelConfig', () => admin.savePaymentChannelConfig('WECHAT', {} as never)],
    ['enablePaymentChannel', () => admin.enablePaymentChannel('WECHAT', '恢复收款')],
    ['disablePaymentChannel', () => admin.disablePaymentChannel('TIANQUE', '渠道维护')],
    ['getVerificationEvidenceUrl', () => admin.getVerificationEvidenceUrl('v-1')],
    ['closeErrandSlaTask', () => admin.closeErrandSlaTask('t-1', {} as never)],
    ['fileErrandRiskAppeal', () => admin.fileErrandRiskAppeal('o-1', {} as never)],
    ['resolveErrandRiskAppeal', () => admin.resolveErrandRiskAppeal('a-1', {} as never)],
    ['getErrandCampus', () => admin.getErrandCampus()],
    ['createErrandZone', () => admin.createErrandZone({} as never)],
    ['getSecurityPolicy', () => admin.getSecurityPolicy()],
    ['updateSecurityPolicy', () => admin.updateSecurityPolicy({} as never)],
    ['listSecurityIpWhitelist', () => admin.listSecurityIpWhitelist()],
    ['createSecurityIpWhitelistEntry', () => admin.createSecurityIpWhitelistEntry({} as never)],
    ['deleteSecurityIpWhitelistEntry', () => admin.deleteSecurityIpWhitelistEntry('ip-1')],
    ['createAdSlot', () => admin.createAdSlot({} as never)],
    ['activateAdSlot', () => admin.activateAdSlot('slot-1')],
    ['pauseAdSlot', () => admin.pauseAdSlot('slot-1')],
  ])('%s 真实发起请求', async (_name, call) => {
    await call()
    expect(mocks.get.mock.calls.length + mocks.post.mock.calls.length + mocks.put.mock.calls.length
      + mocks.del.mock.calls.length).toBeGreaterThan(0)
  })

  it('completeMediaUpload 以无 body 的 POST 收口', async () => {
    await admin.completeMediaUpload('m-1')
    expect(mocks.post).toHaveBeenCalledWith('/api/v2/media/m-1/complete', undefined, undefined)
  })

  it.each<[string, () => unknown, string]>([
    ['approveVerification', () => admin.approveVerification('v-1', {} as never), '/api/v2/admin/verifications/v-1/approve'],
    ['rejectVerification', () => admin.rejectVerification('v-1', {} as never), '/api/v2/admin/verifications/v-1/reject'],
    ['revokeVerification', () => admin.revokeVerification('v-1', {} as never), '/api/v2/admin/verifications/v-1/revoke'],
  ])('%s → post(%s)', async (_name, call, path) => {
    await call()
    expect(mocks.post).toHaveBeenCalledWith(path, expect.anything(), undefined)
  })

  it('createCampus 幂等且跳过重试', async () => {
    await admin.createCampus({} as never)
    expect(mocks.post).toHaveBeenCalledWith('/api/v2/admin/campuses', expect.anything(), WRITE_OPTS)
  })

  it('createAdminRole 跳过重试', async () => {
    await admin.createAdminRole({} as never)
    expect(mocks.post).toHaveBeenCalledWith('/api/v2/admin/roles', expect.anything(), { skipRetry: true })
  })

  it('createErrandSlaTask 幂等且跳过重试', async () => {
    await admin.createErrandSlaTask('o-1', {} as never)
    expect(mocks.post).toHaveBeenCalledWith('/api/v2/admin/errand/orders/o-1/sla-tasks', expect.anything(), WRITE_OPTS)
  })

  it('closeErrandSlaTask 幂等且跳过重试', async () => {
    await admin.closeErrandSlaTask('t-1', {} as never)
    expect(mocks.post).toHaveBeenCalledWith('/api/v2/admin/errand/sla-tasks/t-1/close', expect.anything(), WRITE_OPTS)
  })

  it('resolveErrandRiskAppeal 幂等且跳过重试', async () => {
    await admin.resolveErrandRiskAppeal('ap-1', {} as never)
    expect(mocks.post).toHaveBeenCalledWith('/api/v2/admin/errand/risk-appeals/ap-1/resolve', expect.anything(), WRITE_OPTS)
  })

  it('createErrandZone 幂等且跳过重试', async () => {
    await admin.createErrandZone({} as never)
    expect(mocks.post).toHaveBeenCalledWith('/api/v2/admin/errand/zones', expect.anything(), WRITE_OPTS)
  })

  it('completeAdminWithdrawal 只提交 reason 且幂等', async () => {
    await admin.completeAdminWithdrawal('w-1', '核实无误')
    expect(mocks.post).toHaveBeenCalledWith('/api/v2/admin/withdrawals/w-1/complete', { reason: '核实无误' }, WRITE_OPTS)
  })

  it('rejectAdminWithdrawal 只提交 reason 且幂等', async () => {
    await admin.rejectAdminWithdrawal('w-1', '账户异常')
    expect(mocks.post).toHaveBeenCalledWith('/api/v2/admin/withdrawals/w-1/reject', { reason: '账户异常' }, WRITE_OPTS)
  })
})

// ─────────────────── PUT 写操作 ───────────────────
describe('admin.ts PUT 出口', () => {
  it('updateForumSettings 幂等且跳过重试', async () => {
    await admin.updateForumSettings({} as never)
    expect(mocks.put).toHaveBeenCalledWith('/api/v2/admin/forum/settings', expect.anything(), WRITE_OPTS)
  })

  it('updateSecondhandGlobalSettings 透传选项', async () => {
    await admin.updateSecondhandGlobalSettings({} as never)
    expect(mocks.put).toHaveBeenCalledWith('/api/v2/admin/secondhand/settings', expect.anything(), undefined)
  })

  it('appendPageDraft → put 草稿路径', async () => {
    await admin.appendPageDraft('p-1', {} as never)
    expect(mocks.put).toHaveBeenCalledWith('/api/v2/admin/pages/p-1/drafts', expect.anything(), undefined)
  })

  it('updateAccessPolicy → put 策略路径', async () => {
    await admin.updateAccessPolicy('t-1', {} as never)
    expect(mocks.put).toHaveBeenCalledWith('/api/v2/admin/schools/t-1/access-policy', expect.anything(), undefined)
  })

  it('updateCampus 幂等且跳过重试', async () => {
    await admin.updateCampus('t-1' as never, {} as never)
    expect(mocks.put).toHaveBeenCalledWith('/api/v2/admin/campuses/t-1', expect.anything(), WRITE_OPTS)
  })

  it('updateAdminRole 跳过重试', async () => {
    await admin.updateAdminRole('r-1', {} as never)
    expect(mocks.put).toHaveBeenCalledWith('/api/v2/admin/roles/r-1', expect.anything(), { skipRetry: true })
  })

  it('assignAccountRole 跳过重试', async () => {
    await admin.assignAccountRole('a-1', {} as never)
    expect(mocks.put).toHaveBeenCalledWith('/api/v2/admin/users/a-1/role', expect.anything(), { skipRetry: true })
  })

  it('updateErrandZone 幂等且跳过重试', async () => {
    await admin.updateErrandZone('z-1', {} as never)
    expect(mocks.put).toHaveBeenCalledWith('/api/v2/admin/errand/zones/z-1', expect.anything(), WRITE_OPTS)
  })
})

// ─────────────────── DELETE ───────────────────
describe('admin.ts DELETE 出口', () => {
  it('deleteAdminRole 走 del 且跳过重试', async () => {
    await admin.deleteAdminRole('r-1')
    expect(mocks.del).toHaveBeenCalledWith('/api/v2/admin/roles/r-1', { skipRetry: true })
  })
})

// ─────────────────── AI 请求构造（非 SSE 流） ───────────────────
describe('admin.ts aiMessagesRequest', () => {
  it('用显式 idempotencyKey/accessToken/clientVersion 组装头', () => {
    const request = admin.aiMessagesRequest('conv-1', { content: 'hi' } as never, {
      idempotencyKey: 'k-1',
      accessToken: 'tok-1',
      clientVersion: '1.2.3',
      lastEventId: 'ev-1',
    })
    expect(request.method).toBe('POST')
    expect(request.path).toBe('/api/v2/ai/conversations/conv-1/messages')
    expect(request.headers).toMatchObject({
      Accept: 'text/event-stream',
      'Content-Type': 'application/json',
      'X-Client-Version': '1.2.3',
      'Idempotency-Key': 'k-1',
      Authorization: 'Bearer tok-1',
      'Last-Event-ID': 'ev-1',
    })
  })

  it('缺省时回落到客户端当前 token/版本，且无 token 时不发 Authorization', () => {
    mocks.apiClient.currentAccessToken.mockReturnValueOnce(null)
    const request = admin.aiMessagesRequest('conv-1', { content: 'hi' } as never)
    expect(request.headers.Authorization).toBeUndefined()
    expect(request.headers['X-Client-Version']).toBe('9.9.9')
    expect(request.headers['Last-Event-ID']).toBeUndefined()
  })

  it('无显式 key 时用 currentIdempotencyKey，再退到生成器', () => {
    mocks.apiClient.currentIdempotencyKey.mockReturnValueOnce('from-client')
    expect(admin.aiMessagesRequest('c', {} as never).headers['Idempotency-Key']).toBe('from-client')
    mocks.apiClient.currentIdempotencyKey.mockReturnValueOnce(null)
    expect(admin.aiMessagesRequest('c', {} as never).headers['Idempotency-Key']).toBe('idem-fixed')
  })
})

describe('admin.ts parseAiSse', () => {
  it('跳过注释行与无 data 的帧，保留 event/id 回填', () => {
    const events = admin.parseAiSse([
      ': keep-alive',
      'event: ping',
      '',
      'event: ai.chunk',
      'data: {"text":"a"}',
      '',
      'id: only-id',
      '',
    ].join('\n'))
    // ping 帧没有 data → 丢弃；only-id 帧同样没有 data → 丢弃。
    // 无 `id:` 的帧 eventId 落成空串（parseAiSse 恒写下该字段，`payload.eventId ?? eventId` 的初值是 ''）。
    // 消费方一律 `if (event.eventId)` 真值判断（accept / ai/index.vue），空串 ≡ 缺席，不会覆盖 lastEventId。
    expect(events).toEqual([{ text: 'a', type: 'ai.chunk', eventId: '' } as never])
  })

  it('非法 JSON 帧被忽略而不抛出', () => {
    expect(admin.parseAiSse('event: x\ndata: {oops\n\n')).toEqual([])
  })
})

// ─────────────────── 常量表抽查（防止路径被误改） ───────────────────
describe('admin.ts 路径常量', () => {
  it('ADMIN_PATHS / ADMIN_PATHS_CAMPUSES / ADMIN_RBAC_PATHS 关键项稳定', () => {
    expect(admin.ADMIN_PATHS.contents).toBe('/api/v2/admin/contents')
    expect(admin.ADMIN_PATHS.pageRevision('p', 2)).toBe('/api/v2/admin/pages/p/revisions/2')
    expect(admin.ADMIN_PATHS_CAMPUSES.campus('t' as never)).toBe('/api/v2/admin/campuses/t')
    expect(admin.ADMIN_RBAC_PATHS.assignRole('a')).toBe('/api/v2/admin/users/a/role')
    expect(admin.ADMIN_PATHS_PAYMENT_CHANNELS).toBe('/api/v2/admin/settings/payment-channels')
  })
})
