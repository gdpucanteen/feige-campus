/**
 * 学生认证审核页（V2）交互测试。
 *
 * 覆盖：列表加载与状态过滤、通过/驳回/撤销三类危险动作携带行内 expectedVersion、
 * 驳回/撤销原因必填校验、通过说明契约最小长度、乐观锁冲突（409 OPTIMISTIC_LOCK_CONFLICT）
 * 的明确反馈与列表刷新、行缺 version 时的 fail-closed 拦截、状态守卫与取消路径。
 *
 * 「缺 expectedVersion 必须编译失败」这一条由 `src/v2/api/contract-shape.spec.ts`
 * 以 @ts-expect-error 全局钉住，本文件不重复；这里钉的是"页面在运行时真的带上了它"。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'
import type { StudentVerification } from '../../api/admin'

const mockAdminApi = {
  listAdminVerifications: vi.fn(),
  approveVerification: vi.fn(),
  rejectVerification: vi.fn(),
  revokeVerification: vi.fn(),
  getVerificationEvidenceUrl: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage }))

// 页面文案已接 vue-i18n（admin.v2.*）；测试挂载器不装真 i18n，按全仓惯例 mock 成恒等 t()

function row(overrides: Partial<StudentVerification> = {}): StudentVerification {
  return {
    id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001',
    status: 'PENDING',
    studentNumberMasked: '2026***7',
    verificationType: 'STUDENT_CARD',
    tenantId: '101',
    submittedAt: '2026-09-18T02:30:00Z',
    reviewDeadlineAt: '2026-09-20T02:30:00Z',
    evidenceProgress: 'READY', evidenceVersion: 1, currentEvidenceVersion: 1, hasEvidence: true,
    version: 7,
    ...overrides,
  }
}

function pageBody(items: StudentVerification[], extra: { nextCursor?: string | null; hasMore?: boolean } = {}) {
  return { items, nextCursor: extra.nextCursor ?? null, hasMore: extra.hasMore ?? false }
}

function conflictError(): V2ApiError {
  return new V2ApiError({
    code: 'OPTIMISTIC_LOCK_CONFLICT',
    number: 40_900,
    httpStatus: 409,
    message: '版本不一致',
    traceId: 'trace-conflict-1',
    retryable: false,
    details: {},
    envelope: true,
  })
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

async function seeImage(wrapper: Awaited<ReturnType<typeof mountPage>>, target: StudentVerification) {
  await wrapper.vm.openEvidence(target)
  await flushPromises()
  const image = wrapper.find('img')
  // 测试用 ElImage stub 是裸 <img />，不会像真实组件那样把 src 绑到 DOM；
  // 先补上签名地址再触发 load，才能走到 evidenceLoaded 的"当前会话 + 同一 URL"守卫。
  image.element.setAttribute('src', wrapper.vm.evidenceUrl)
  await image.trigger('load')
  wrapper.vm.evidenceVisible = false
}

const previewExpires = new Date(Date.now() + 180_000).toISOString()
beforeEach(() => {
  mockAdminApi.getVerificationEvidenceUrl.mockResolvedValue({ url: 'https://signed.example/test', expiresAt: previewExpires,
    applicationVersion: 7, evidenceVersion: 1, reviewEvidenceToken: 'fixture-preview' })
  vi.clearAllMocks()
  mockAdminApi.listAdminVerifications.mockResolvedValue(pageBody([row()]))
  mockAdminApi.approveVerification.mockResolvedValue(row({ status: 'VERIFIED' }))
  mockAdminApi.rejectVerification.mockResolvedValue(row({ status: 'REJECTED', rejectReason: 'MATERIAL_UNCLEAR' }))
  mockAdminApi.revokeVerification.mockResolvedValue(row({ status: 'REVOKED', revokeReason: 'GRADUATED' }))
  mockElMessage.success.mockClear()
  mockElMessage.error.mockClear()
  mockElMessage.warning.mockClear()
})

describe('学生认证审核页（V2）', () => {
  it('正常渲染：默认拉取待审队列并展示行数据', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.listAdminVerifications).toHaveBeenCalledWith({ status: 'PENDING', limit: 20 })
    expect(wrapper.vm.phase).toBe('success')
    expect(wrapper.vm.rows).toHaveLength(1)
    expect(wrapper.vm.rows[0].version).toBe(7)
    expect(wrapper.find('.v2-verification-review').exists()).toBe(true)
    expect(wrapper.find('.el-table').exists()).toBe(true)
    wrapper.unmount()
  })

  it('状态过滤切换到「全部」时不带 status 查询参数', async () => {
    const wrapper = await mountPage()
    mockAdminApi.listAdminVerifications.mockClear()
    wrapper.vm.statusFilter = ''
    await wrapper.vm.reload()
    expect(mockAdminApi.listAdminVerifications).toHaveBeenCalledWith({ status: undefined, limit: 20 })
    wrapper.unmount()
  })

  it('加载更多：携带游标翻页并合并行', async () => {
    mockAdminApi.listAdminVerifications.mockReset()
    mockAdminApi.listAdminVerifications
      .mockResolvedValueOnce(pageBody([row()], { nextCursor: 'cursor-1', hasMore: true }))
      .mockResolvedValueOnce(pageBody([row({ id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002' })]))
    const wrapper = await mountPage()
    expect(wrapper.vm.rows).toHaveLength(1)
    expect(wrapper.vm.hasMore).toBe(true)
    await wrapper.vm.loadMore()
    expect(mockAdminApi.listAdminVerifications).toHaveBeenLastCalledWith({ status: 'PENDING', limit: 20, cursor: 'cursor-1' }, expect.objectContaining({ assertCurrent: expect.any(Function) }))
    expect(wrapper.vm.rows).toHaveLength(2)
    expect(wrapper.vm.hasMore).toBe(false)
    wrapper.unmount()
  })

  it('按所见材料驳回显式携带材料版和回执，冲突后保留驳回原因', async () => {
    const wrapper = await mountPage()
    const target = wrapper.vm.rows[0]
    await seeImage(wrapper, target)
    wrapper.vm.openAction(target, 'REJECT')
    wrapper.vm.form.byEvidence = true
    wrapper.vm.form.reason = 'MATERIAL_UNCLEAR'
    wrapper.vm.form.note = '请补清晰照片'
    mockAdminApi.rejectVerification.mockRejectedValueOnce(conflictError())
    await wrapper.vm.confirmAction()
    expect(mockAdminApi.rejectVerification.mock.calls[0][1]).toMatchObject({
      expectedVersion: 7, expectedEvidenceVersion: 1, reviewEvidenceToken: 'fixture-preview',
    })
    wrapper.vm.openAction(wrapper.vm.rows[0], 'REJECT')
    expect(wrapper.vm.form).toMatchObject({ reason: 'MATERIAL_UNCLEAR', byEvidence: true, note: '请补清晰照片' })
    await wrapper.vm.confirmAction()
    expect(mockAdminApi.rejectVerification).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('通过成功：携带行内 expectedVersion 提交并刷新列表', async () => {
    const wrapper = await mountPage()
    const target = wrapper.vm.rows[0]
    await seeImage(wrapper, target)
    wrapper.vm.openAction(target, 'APPROVE')
    expect(wrapper.vm.dialogVisible).toBe(true)
    wrapper.vm.form.note = '材料清晰，学号与院校一致'
    await wrapper.vm.confirmAction()
    await flushPromises()
    expect(mockAdminApi.approveVerification).toHaveBeenCalledTimes(1)
    const [calledId, calledBody] = mockAdminApi.approveVerification.mock.calls[0]
    expect(calledId).toBe(target.id)
    expect(calledBody).toEqual({ note: '材料清晰，学号与院校一致', expectedVersion: 7, expectedEvidenceVersion: 1, reviewEvidenceToken: 'fixture-preview' })
    expect(mockElMessage.success).toHaveBeenCalled()
    expect(wrapper.vm.dialogVisible).toBe(false)
    // 成功后重拉列表（首页 + 审核后刷新共 2 次）
    expect(mockAdminApi.listAdminVerifications).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('通过成功可携带可选的 expiresAt 与 MFA 口令（口令去除空白）', async () => {
    const wrapper = await mountPage()
    await seeImage(wrapper, wrapper.vm.rows[0])
    wrapper.vm.openAction(wrapper.vm.rows[0], 'APPROVE')
    wrapper.vm.form.note = '材料清晰'
    wrapper.vm.form.expiresAt = '2027-06-30'
    wrapper.vm.form.otpCode = ' 123456 '
    await wrapper.vm.confirmAction()
    await flushPromises()
    expect(mockAdminApi.approveVerification).toHaveBeenCalledWith(wrapper.vm.rows[0].id, {
      note: '材料清晰',
      expectedEvidenceVersion: 1, reviewEvidenceToken: 'fixture-preview',
      expectedVersion: 7,
      expiresAt: '2027-06-30',
      otpCode: '123456',
    }, expect.anything())
    wrapper.unmount()
  })

  it('expiresAt 已接入：通过时显示日期输入框，驳回/撤销不显示，提交值原样进载荷', async () => {
    const wrapper = await mountPage()
    await seeImage(wrapper, wrapper.vm.rows[0])
    wrapper.vm.openAction(wrapper.vm.rows[0], 'APPROVE')
    expect(wrapper.vm.showExpiresInput).toBe(true)
    wrapper.vm.openAction(wrapper.vm.rows[0], 'REJECT')
    expect(wrapper.vm.showExpiresInput).toBe(false)
    await seeImage(wrapper, wrapper.vm.rows[0])
    wrapper.vm.openAction(wrapper.vm.rows[0], 'APPROVE')
    expect(wrapper.vm.showExpiresInput).toBe(true)
    wrapper.vm.form.note = '材料清晰'
    wrapper.vm.form.expiresAt = '2027-06-30'
    await wrapper.vm.confirmAction()
    await flushPromises()
    expect(mockAdminApi.approveVerification).toHaveBeenCalledWith(expect.any(String),
      expect.objectContaining({ expiresAt: '2027-06-30' }), expect.anything())
    wrapper.unmount()
  })

  it('通过说明不足 2 字符（契约 minLength 2）被拦截且不进入提交态', async () => {
    const wrapper = await mountPage()
    await seeImage(wrapper, wrapper.vm.rows[0])
    wrapper.vm.openAction(wrapper.vm.rows[0], 'APPROVE')
    wrapper.vm.form.note = '短'
    await wrapper.vm.confirmAction()
    expect(mockAdminApi.approveVerification).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith('审核说明至少 2 个字符（进审计日志）')
    expect(wrapper.vm.phase).not.toBe('submitting')
    expect(wrapper.vm.dialogVisible).toBe(true)
    wrapper.unmount()
  })

  it('驳回原因必填校验：未选原因时不发请求', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.rows[0], 'REJECT')
    wrapper.vm.form.note = '材料模糊'
    await wrapper.vm.confirmAction()
    expect(mockAdminApi.rejectVerification).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith('请选择驳回原因')
    wrapper.unmount()
  })

  it('驳回成功：reason 取封闭枚举并携带行内 expectedVersion', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.rows[0], 'REJECT')
    wrapper.vm.form.reason = 'MATERIAL_UNCLEAR'
    await wrapper.vm.confirmAction()
    await flushPromises()
    expect(mockAdminApi.rejectVerification).toHaveBeenCalledWith(wrapper.vm.rows[0].id, {
      reason: 'MATERIAL_UNCLEAR',
      expectedVersion: 7,
    }, expect.anything())
    expect(mockElMessage.success).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('撤销成功：针对 VERIFIED 行携带 reason 枚举与行内 expectedVersion', async () => {
    const verified = row({ status: 'VERIFIED', version: 12, reviewedAt: '2026-09-19T01:00:00Z' })
    mockAdminApi.listAdminVerifications.mockResolvedValue(pageBody([verified]))
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.rows[0], 'REVOKE')
    wrapper.vm.form.reason = 'GRADUATED'
    wrapper.vm.form.note = '学生已毕业'
    await wrapper.vm.confirmAction()
    await flushPromises()
    expect(mockAdminApi.revokeVerification).toHaveBeenCalledWith(verified.id, {
      reason: 'GRADUATED',
      expectedVersion: 12,
      note: '学生已毕业',
    }, expect.anything())
    expect(mockElMessage.success).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('撤销原因必填校验：未选原因时不发请求', async () => {
    const verified = row({ status: 'VERIFIED' })
    mockAdminApi.listAdminVerifications.mockResolvedValue(pageBody([verified]))
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.rows[0], 'REVOKE')
    await wrapper.vm.confirmAction()
    expect(mockAdminApi.revokeVerification).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith('请选择撤销原因')
    wrapper.unmount()
  })

  it('乐观锁冲突：明确反馈、关闭弹窗并刷新列表，绝不带旧版本重试', async () => {
    mockAdminApi.approveVerification.mockRejectedValueOnce(conflictError())
    const wrapper = await mountPage()
    await seeImage(wrapper, wrapper.vm.rows[0])
    wrapper.vm.openAction(wrapper.vm.rows[0], 'APPROVE')
    wrapper.vm.form.note = '材料清晰'
    await wrapper.vm.confirmAction()
    await flushPromises()
    expect(wrapper.vm.conflictCount).toBe(1)
    expect(mockElMessage.error).toHaveBeenCalledWith('该认证记录已被其他管理员处理（版本冲突），已刷新列表，请基于最新状态重试')
    expect(wrapper.vm.dialogVisible).toBe(false)
    // 冲突后重拉列表（首页 + 冲突刷新共 2 次），且只调用了一次通过接口（无静默重试）
    expect(mockAdminApi.approveVerification).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.listAdminVerifications).toHaveBeenCalledTimes(2)
    expect(wrapper.vm.phase).not.toBe('submitting')
    wrapper.unmount()
  })

  it('行缺 version（契约违约）时 fail-closed：不打开弹窗、不发请求', async () => {
    const noVersion = row({ version: undefined })
    mockAdminApi.listAdminVerifications.mockResolvedValue(pageBody([noVersion]))
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.rows[0], 'APPROVE')
    expect(wrapper.vm.dialogVisible).toBe(false)
    expect(wrapper.vm.blockedMissingVersionCount).toBe(1)
    await wrapper.vm.confirmAction()
    expect(mockAdminApi.approveVerification).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith('该记录缺少乐观锁版本号（契约违约），已阻止操作，请刷新列表')
    wrapper.unmount()
  })

  it('状态守卫：非 PENDING 行不可通过/驳回，非 VERIFIED 行不可撤销', async () => {
    const rejected = row({ status: 'REJECTED', rejectReason: 'STALE_PROOF' })
    mockAdminApi.listAdminVerifications.mockResolvedValue(pageBody([rejected]))
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.rows[0], 'APPROVE')
    expect(wrapper.vm.dialogVisible).toBe(false)
    expect(mockElMessage.warning).toHaveBeenCalledWith('当前状态下不可执行该操作')
    wrapper.vm.openAction(wrapper.vm.rows[0], 'REVOKE')
    expect(wrapper.vm.dialogVisible).toBe(false)
    await wrapper.vm.confirmAction()
    expect(mockAdminApi.revokeVerification).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('取消弹窗后确认是无操作', async () => {
    const wrapper = await mountPage()
    await seeImage(wrapper, wrapper.vm.rows[0])
    wrapper.vm.openAction(wrapper.vm.rows[0], 'APPROVE')
    wrapper.vm.cancelAction()
    expect(wrapper.vm.dialogVisible).toBe(false)
    wrapper.vm.form.note = '材料清晰'
    await wrapper.vm.confirmAction()
    expect(mockAdminApi.approveVerification).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('普通失败：错误码与 trace 必须一起呈现（只给 message 就无法按码分支）', async () => {
    mockAdminApi.rejectVerification.mockRejectedValueOnce(new V2ApiError({
      code: 'STUDENT_VERIFICATION_REJECTED',
      number: 40_301,
      httpStatus: 409,
      message: '该认证已驳回，不能重复驳回',
      traceId: 'trace-1',
      retryable: false,
      details: {},
      envelope: true,
    }))
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.rows[0], 'REJECT')
    wrapper.vm.form.reason = 'DUPLICATED'
    await wrapper.vm.confirmAction()
    await flushPromises()
    // 2026-09-21 复查改的：这一页此前直接把 `cause.message` 扔给管理员，
    // 码与 trace 全丢了——而契约明写"只按 code 分支，message 可随文案变"。
    expect(mockElMessage.error).toHaveBeenCalledWith(
      '该认证已驳回，不能重复驳回（STUDENT_VERIFICATION_REJECTED · trace trace-1）',
    )
    expect(mockElMessage.error.mock.calls[0][0]).not.toContain('列表已刷新')
    expect(wrapper.vm.phase).toBe('success')
    expect(wrapper.vm.conflictCount).toBe(0)
    wrapper.unmount()
  })

  /*
   * 真进程冒烟（2026-09-20）实测：审核/驳回/撤销都是服务端的高风险动作，
   * 没绑定 MFA 的管理员进来第一条响应就是 403 AUTH_MFA_REQUIRED。
   * 这里刻意用中性呈现而不是 describeActionFailure 的 auth 分支：后者会加"会话或权限问题"
   * 前缀但把 traceId 丢掉，而服务端这句 message 本身已经说清要绑 MFA（怎么绑见页顶 alert），
   * 排查反而更需要码与 trace。
   */
  it('未绑定 MFA 的 403 AUTH_MFA_REQUIRED：给出服务端原因 + 码 + trace，且不谎称刷新过列表', async () => {
    mockAdminApi.approveVerification.mockRejectedValueOnce(new V2ApiError({
      code: 'AUTH_MFA_REQUIRED', number: 20_006, httpStatus: 403,
      message: '管理员必须先绑定 MFA 才能执行 STUDENT_VERIFICATION_REVIEW',
      traceId: 'trace-2', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    await seeImage(wrapper, wrapper.vm.rows[0])
    wrapper.vm.openAction(wrapper.vm.rows[0], 'APPROVE')
    wrapper.vm.form.note = '材料清晰，学号可核'
    await wrapper.vm.confirmAction()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith(
      '管理员必须先绑定 MFA 才能执行 STUDENT_VERIFICATION_REVIEW（AUTH_MFA_REQUIRED · trace trace-2）',
    )
    expect(mockElMessage.error.mock.calls[0][0]).not.toContain('列表已刷新')
    expect(wrapper.vm.phase).toBe('success')
    expect(wrapper.vm.dialogVisible).toBe(true)
    wrapper.unmount()
  })

  it('列表读失败：errorText 带码与 trace，安全排查能直接对日志', async () => {
    mockAdminApi.listAdminVerifications.mockRejectedValueOnce(new V2ApiError({
      code: 'ACCESS_DENIED', number: 40_300, httpStatus: 403, message: '需要管理端角色',
      traceId: 'trace-3', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    expect(wrapper.vm.phase).toBe('error')
    expect(wrapper.vm.errorText).toContain('ACCESS_DENIED')
    expect(wrapper.vm.errorText).toContain('trace-3')
    wrapper.unmount()
  })

  // ---------- V69：凭证原图 / 认证类型文案 / 认证截止倒计时 / 驳回枚举口径 ----------

  it('认证类型文案：V69 的六格（新增校园卡，学信网截图与录取通知书的说法对齐材料本体）', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.verificationTypeText('CAMPUS_CARD')).toBe('校园卡')
    expect(wrapper.vm.verificationTypeText('ACADEMIC_NETWORK')).toBe('学信网截图')
    expect(wrapper.vm.verificationTypeText('ENROLLMENT_PROOF')).toBe('录取通知书/在读证明')
    expect(wrapper.vm.verificationTypeText('STUDENT_CARD')).toBe('学生证')
    expect(wrapper.vm.verificationTypeText('EDU_EMAIL')).toBe('教育邮箱')
    expect(wrapper.vm.verificationTypeText('OFFLINE_COUNTER')).toBe('线下窗口')
    expect(wrapper.vm.verificationTypeText(undefined)).toBe('—')
    wrapper.unmount()
  })

  it('认证截止倒计时：超时红色 / 剩不足 24 小时橙色 / 其余常规色；行上无 deadline 不参与', async () => {
    const wrapper = await mountPage()
    // 冻结"现在"：倒计时是 Date.parse 差值，锚一个确定时刻才能断言分层
    wrapper.vm.now = Date.parse('2026-09-18T00:00:00Z')
    expect(wrapper.vm.deadlineCell(row({ reviewDeadlineAt: '2026-09-16T12:00:00Z' })))
      .toMatchObject({ type: 'danger', text: expect.stringContaining('已超时') })
    expect(wrapper.vm.deadlineCell(row({ reviewDeadlineAt: '2026-09-18T20:00:00Z' })))
      .toMatchObject({ type: 'warning', text: expect.stringContaining('剩') })
    expect(wrapper.vm.deadlineCell(row({ reviewDeadlineAt: '2026-09-25T00:00:00Z' })))
      .toMatchObject({ type: 'info', text: expect.stringContaining('剩') })
    expect(wrapper.vm.deadlineCell(row({ reviewDeadlineAt: undefined }))).toBeNull()
    wrapper.unmount()
  })

  it('凭证原图：hasEvidence 行按请求签短时签名 URL，地址与有效期进弹窗模型', async () => {
    const withEvidence = row({ hasEvidence: true })
    mockAdminApi.listAdminVerifications.mockResolvedValue(pageBody([withEvidence]))
    mockAdminApi.getVerificationEvidenceUrl.mockResolvedValue({
      url: 'https://signed.example/verification/evidence/1',
      expiresAt: previewExpires, applicationVersion: 7, evidenceVersion: 1, reviewEvidenceToken: 'fixture-preview',
    })
    const wrapper = await mountPage()
    await wrapper.vm.openEvidence(wrapper.vm.rows[0])
    await flushPromises()
    expect(mockAdminApi.getVerificationEvidenceUrl).toHaveBeenCalledWith(withEvidence.id, 1, expect.objectContaining({ skipCache: true }))
    expect(wrapper.vm.evidenceVisible).toBe(true)
    expect(wrapper.vm.evidenceUrl).toBe('https://signed.example/verification/evidence/1')
    expect(wrapper.vm.evidenceExpiresAt).toBe(previewExpires)
    wrapper.unmount()
  })

  it('凭证打不开（404/403）：关弹窗并提示"该记录没有可读的凭证材料"，两类码不区分', async () => {
    mockAdminApi.getVerificationEvidenceUrl.mockRejectedValue(new V2ApiError({
      code: 'NOT_FOUND', number: 40_404, httpStatus: 404,
      message: 'evidence not readable', traceId: 'trace-ev-1', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    await wrapper.vm.openEvidence(wrapper.vm.rows[0])
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('该记录没有可读的凭证材料')
    expect(wrapper.vm.evidenceVisible).toBe(false)
    wrapper.unmount()
  })

  it('驳回弹窗亮出封闭枚举口径：材料不清 / 非本校学生 / 重复提交 / 材料过期 / 其他', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.rows[0], 'REJECT')
    await wrapper.vm.$nextTick()
    expect(wrapper.text()).toContain('驳回原因（封闭枚举）：材料不清 / 非本校学生 / 重复提交 / 材料过期 / 其他')
    wrapper.unmount()
  })
  it('凭证原图进的是 DOM：img 的 src 就是那条签名地址（只断视图模型会给绑定错位打掩护）', async () => {
    mockAdminApi.listAdminVerifications.mockResolvedValue(pageBody([row({ hasEvidence: true })]))
    mockAdminApi.getVerificationEvidenceUrl.mockResolvedValue({
      url: 'https://signed.example/verification/evidence/42',
      expiresAt: previewExpires, applicationVersion: 7, evidenceVersion: 1, reviewEvidenceToken: 'fixture-preview',
    })
    const wrapper = await mountPage()
    await wrapper.vm.openEvidence(wrapper.vm.rows[0])
    await flushPromises()

    // 模板里是 <el-image :src="evidenceUrl">；挂载器把 ElImage stub 成单个 <img />，
    // 非 prop 属性按 Vue 的 fallthrough 落到那个 img 上。这里读的是渲染结果，不是 wrapper.vm 的 ref——
    // 上一版只断 vm.evidenceUrl，等于把"地址到了弹窗模型"当成"管理员看得见图"。
    // 状态到了还要等一次渲染：flushPromises 只保证 await 的那条链跑完，DOM 上的 v-else-if 分支
    // 是下一次 tick 才挂上去的（少这一步就会读出"0 个 img"，看着像没数据，其实是没渲染）。
    await wrapper.vm.$nextTick()
    const img = wrapper.find('img')
    if (!img.exists()) throw new Error('弹窗里没有渲染出凭证图片元素（find("img") 读到 0 个）')
    expect(img.attributes('src')).toBe('https://signed.example/verification/evidence/42')
    wrapper.unmount()
  })

  it('503 CAPABILITY_NOT_CONFIGURED 不许冒充"这条记录没有材料"：那是本环境没有出口', async () => {
    mockAdminApi.getVerificationEvidenceUrl.mockRejectedValue(new V2ApiError({
      code: 'CAPABILITY_NOT_CONFIGURED', number: 50_300, httpStatus: 503,
      message: 'blob storage not configured', traceId: 'trace-ev-503', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    await wrapper.vm.openEvidence(wrapper.vm.rows[0])
    await flushPromises()

    // 默认部署就是这一格（OSS_ENABLED 缺省 false ⇒ 服务端显式 503）。把它并进"没有可读的凭证材料"，
    // 管理员会去追问学生"你到底传没传"，而事实是这套环境根本没有对象存储。
    const spoken = mockElMessage.error.mock.calls.at(-1)?.[0] as string
    expect(spoken).toContain('CAPABILITY_NOT_CONFIGURED')
    expect(spoken).not.toContain('没有可读的凭证材料')
    wrapper.unmount()
  })
})

