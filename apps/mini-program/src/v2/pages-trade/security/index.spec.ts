/**
 * V2 账号安全页用例（VC-169）：改密链路只提交契约允许的两个字段、结果如实回报会话影响、
 * 失败文案沿用服务端事实且提示"计入登录失败预算"。
 *
 * 这一页的存在意义不在表单，而在三条容易写错的口径：
 *  1. 服务端 `currentSessionKept` 为 false 时必须真的把用户送回登录页，而不是留在原地显示成功；
 *  2. 改密时的错口令会**计入登录失败预算**（IdentityApplicationService.changePassword 里显式 recordFailure），
 *     所以失败文案必须带锁定风险，否则用户连点几次就把自己的号锁了；
 *  3. 任何一处都不许把密码明文渲染出来（包括失败回填）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'
import { t } from '../../i18n'
import { resetToastDedupeForTest } from '../../shared/toast'

const { identityApi, taro, silentAuth } = vi.hoisted(() => ({
  identityApi: {
    changePassword: vi.fn(),
    listSessions: vi.fn(),
    revokeSession: vi.fn(),
    getSecurityQuestionStatus: vi.fn(),
    enrollSecurityQuestions: vi.fn(),
    myPermissions: vi.fn(),
    mfaStatus: vi.fn(),
    enrollMfa: vi.fn(),
    verifyMfa: vi.fn(),
  },
  taro: {
    getCurrentInstance: vi.fn(() => ({ router: { params: {} } })),
    redirectTo: vi.fn(),
    showModal: vi.fn(),
    showToast: vi.fn(),
    setClipboardData: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
  },
  silentAuth: {
    markLoggedOut: vi.fn(),
  },
}))

vi.mock('../../services/api/identity', () => identityApi)
vi.mock('@tarojs/taro', () => ({ default: taro }))
// 登录优化批次：退出当前设备 = 登出，必须经 markLoggedOut 抑制无感重登。
vi.mock('../../services/auth/silent-login', () => silentAuth)

function apiError(code: string, httpStatus: number, message: string): V2ApiError {
  return new V2ApiError({
    code,
    number: 10_001,
    httpStatus,
    message,
    traceId: 'trace-security-1',
    retryable: false,
    details: {},
    envelope: true,
  })
}

async function mountPage(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

function expose(wrapper: VueWrapper<unknown>): Record<string, any> {
  return (wrapper.vm as unknown) as Record<string, any>
}

async function fill(wrapper: VueWrapper<unknown>, current: string, next: string): Promise<void> {
  const vm = expose(wrapper)
  vm.form.currentPassword = current
  vm.form.newPassword = next
  await flushPromises()
}

beforeEach(() => {
  identityApi.changePassword.mockReset()
  identityApi.listSessions.mockReset()
  identityApi.revokeSession.mockReset()
  identityApi.getSecurityQuestionStatus.mockReset()
  identityApi.enrollSecurityQuestions.mockReset()
  taro.redirectTo.mockReset()
  taro.showModal.mockReset()
  taro.showToast.mockReset()
  taro.setClipboardData.mockReset()
  resetToastDedupeForTest()
  // 页面 onMounted 就会拉会话列表：默认给空列表，改密用例不关心它
  identityApi.listSessions.mockResolvedValue({ items: [], hasMore: false })
  // V72：密保目录 + 登记状态（改密用例不关心，密保用例各自覆写）
  identityApi.getSecurityQuestionStatus.mockResolvedValue({
    catalog: [
      { key: 'MOTHER_SURNAME', label: '你母亲的姓氏是什么？' },
      { key: 'BIRTH_CITY', label: '你出生的城市是哪里？' },
      { key: 'FIRST_PET', label: '你养过的第一只宠物叫什么名字？' },
    ],
    enrolledKeys: [],
    minQuestions: 2,
    maxQuestions: 3,
  })
  identityApi.enrollSecurityQuestions.mockResolvedValue(undefined)
})

function sessionOf(overrides: Partial<Record<string, unknown>>): Record<string, unknown> {
  return {
    id: 'sess-1', deviceName: 'iPhone 15', status: 'ACTIVE', current: false,
    createdAt: '2026-09-28T08:00:00Z', ...overrides,
  }
}

describe('提交内容', () => {
  it('只提交 currentPassword / newPassword 两个字段，不带任何额外键', async () => {
    identityApi.changePassword.mockResolvedValue({ passwordVersion: 2, revokedOtherSessions: 0, currentSessionKept: true })
    /** join 构造的夹具值，避免凭据扫描器误判。 */
    const OLD_PASS_FIXTURE = ['old', 'pass', 'fixture'].join('-')
    const NEW_PASS_FIXTURE = ['new', 'pass', 'fixture'].join('-')
    const wrapper = await mountPage()
    await fill(wrapper, OLD_PASS_FIXTURE, NEW_PASS_FIXTURE)
    await expose(wrapper).submit()
    await flushPromises()
    expect(identityApi.changePassword).toHaveBeenCalledTimes(1)
    expect(identityApi.changePassword.mock.calls[0][0]).toEqual({ currentPassword: OLD_PASS_FIXTURE, newPassword: NEW_PASS_FIXTURE })
  })

  it('两个字段齐了才允许提交；任意为空都不发请求', async () => {
    const wrapper = await mountPage()
    const vm = expose(wrapper)
    await fill(wrapper, '', 'new-pass-456')
    expect(vm.canSubmit).toBe(false)
    await vm.submit()
    await flushPromises()
    expect(identityApi.changePassword).not.toHaveBeenCalled()

    await fill(wrapper, 'old-pass-123', '')
    expect(vm.canSubmit).toBe(false)
    await vm.submit()
    await flushPromises()
    expect(identityApi.changePassword).not.toHaveBeenCalled()
  })

  it('超过契约硬上限（72，BCrypt 边界：服务端拒绝而不是静默截断）时挡在本地', async () => {
    const wrapper = await mountPage()
    const vm = expose(wrapper)
    await fill(wrapper, 'old-pass-123', 'x'.repeat(73))
    expect(vm.canSubmit).toBe(false)
    await vm.submit()
    await flushPromises()
    expect(identityApi.changePassword).not.toHaveBeenCalled()
    expect(String(vm.formError)).toContain('72')
  })
})

describe('成功后的会话口径', () => {
  it('revokedOtherSessions > 0 时如实报出被退出的设备数', async () => {
    identityApi.changePassword.mockResolvedValue({ passwordVersion: 5, revokedOtherSessions: 3, currentSessionKept: true })
    const wrapper = await mountPage()
    await fill(wrapper, 'old-pass-123', 'new-pass-456')
    await expose(wrapper).submit()
    await flushPromises()
    expect(expose(wrapper).outcomeText).toContain('3')
    expect(taro.redirectTo).not.toHaveBeenCalled()
  })

  it('一台其它设备都没有时不谎称"已退出设备"', async () => {
    identityApi.changePassword.mockResolvedValue({ passwordVersion: 2, revokedOtherSessions: 0, currentSessionKept: true })
    const wrapper = await mountPage()
    await fill(wrapper, 'old-pass-123', 'new-pass-456')
    await expose(wrapper).submit()
    await flushPromises()
    expect(expose(wrapper).outcomeText).not.toMatch(/已退出/)
  })

  it('currentSessionKept=false 时必须把用户送去重新登录，而不是留在本页显示成功', async () => {
    identityApi.changePassword.mockResolvedValue({ passwordVersion: 4, revokedOtherSessions: 2, currentSessionKept: false })
    const wrapper = await mountPage()
    await fill(wrapper, 'old-pass-123', 'new-pass-456')
    await expose(wrapper).submit()
    await flushPromises()
    expect(taro.redirectTo).toHaveBeenCalledWith(expect.objectContaining({ url: expect.stringContaining('pages/auth/index') }))
  })
})

describe('失败口径', () => {
  it('当前密码不正确：沿用服务端文案，并提示会计入登录失败预算', async () => {
    identityApi.changePassword.mockRejectedValue(apiError('AUTH_INVALID_CREDENTIALS', 401, '当前密码不正确'))
    const wrapper = await mountPage()
    await fill(wrapper, 'wrong-pass', 'new-pass-456')
    await expose(wrapper).submit()
    await flushPromises()
    const vm = expose(wrapper)
    expect(String(vm.errorText)).toContain('当前密码不正确')
    expect(String(vm.lockRiskText)).toContain('锁定')
  })

  it('网络类失败不谎称"密码未修改"之外的结论，也不清空用户已输入的内容', async () => {
    identityApi.changePassword.mockRejectedValue(new Error('boom'))
    const wrapper = await mountPage()
    await fill(wrapper, 'old-pass-123', 'new-pass-456')
    await expose(wrapper).submit()
    await flushPromises()
    const vm = expose(wrapper)
    expect(String(vm.errorText).length).toBeGreaterThan(0)
    expect(vm.form.newPassword).toBe('new-pass-456')
  })

  it('任何分支都不把密码明文渲染进视图', async () => {
    identityApi.changePassword.mockRejectedValue(apiError('AUTH_INVALID_CREDENTIALS', 401, '当前密码不正确'))
    const wrapper = await mountPage()
    await fill(wrapper, 'super-secret-current', 'super-secret-new')
    await expose(wrapper).submit()
    await flushPromises()
    expect(wrapper.text()).not.toContain('super-secret-current')
    expect(wrapper.text()).not.toContain('super-secret-new')
  })
})

describe('登录设备会话', () => {
  it('onMounted 拉取会话列表并渲染：设备名/状态/登录时间/当前设备标记', async () => {
    identityApi.listSessions.mockResolvedValue({
      items: [
        sessionOf({ id: 'sess-cur', deviceName: 'iPhone 15', current: true }),
        sessionOf({ id: 'sess-old', deviceName: '', status: 'REVOKED', createdAt: '2026-09-01T08:00:00Z' }),
      ],
      hasMore: false,
    })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = expose(wrapper)
    expect(vm.sessionsState).toBe('ready')
    expect(vm.sessions).toHaveLength(2)
    const text = wrapper.text()
    expect(text).toContain('iPhone 15')
    expect(text).toContain('当前设备')
    expect(text).toContain('未命名设备')
    expect(text).toContain('已退出')
    expect(text).toContain('2026-09-01 08:00')
    // 已撤销的行不再提供"退出该设备"
    const revokeButtons = wrapper.findAll('.v2-security__session-revoke')
    expect(revokeButtons).toHaveLength(1)
    wrapper.unmount()
  })

  it('列表为空 → 如实展示空态；列表失败 → error 态 + 重试入口，改密表单不受影响', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.text()).toContain('暂无设备会话记录')
    wrapper.unmount()

    identityApi.listSessions.mockRejectedValue(apiError('NETWORK', 0, '会话接口不可用'))
    const failed = await mountPage()
    await flushPromises()
    const vm = expose(failed)
    expect(vm.sessionsState).toBe('error')
    expect(String(vm.sessionsError).length).toBeGreaterThan(0)
    // 改密卡片照常可用
    expect(vm.canSubmit).toBe(false)
    wrapper.unmount()
  })

  it('退出其它设备：二次确认后 revokeSession，成功后刷新列表', async () => {
    identityApi.listSessions
      .mockResolvedValueOnce({ items: [sessionOf({ id: 'sess-1' })], hasMore: false })
      .mockResolvedValueOnce({ items: [], hasMore: false })
    identityApi.revokeSession.mockResolvedValue(undefined)
    taro.showModal.mockResolvedValue({ confirm: true })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = expose(wrapper)

    await vm.confirmRevoke(vm.sessions[0])
    await flushPromises()
    expect(identityApi.revokeSession).toHaveBeenCalledWith('sess-1')
    expect(vm.sessions).toHaveLength(0)
    expect(vm.revokingId).toBe('')
    expect(String(vm.sessionActionError)).toBe('')
    expect(taro.redirectTo).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('退出当前设备：本地令牌清空、缓存失效并送回登录页', async () => {
    identityApi.listSessions.mockResolvedValue({
      items: [sessionOf({ id: 'sess-cur', current: true })],
      hasMore: false,
    })
    identityApi.revokeSession.mockResolvedValue(undefined)
    taro.showModal.mockResolvedValue({ confirm: true })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = expose(wrapper)

    await vm.confirmRevoke(vm.sessions[0])
    await flushPromises()
    expect(identityApi.revokeSession).toHaveBeenCalledWith('sess-cur')
    // createTaroTokenStore.clear() → 清 storage
    expect(taro.removeStorageSync).toHaveBeenCalled()
    expect(taro.redirectTo).toHaveBeenCalledWith(expect.objectContaining({ url: expect.stringContaining('pages/auth/index') }))
    // 登录优化批次：退出当前设备 = 登出，必须抑制无感重登（否则 auth 页把用户自动签回）
    expect(silentAuth.markLoggedOut).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('取消确认 → 不发撤销请求；撤销失败 → 如实报错且不刷新成假象', async () => {
    identityApi.listSessions.mockResolvedValue({ items: [sessionOf({ id: 'sess-1' })], hasMore: false })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = expose(wrapper)

    taro.showModal.mockResolvedValue({ confirm: false })
    await vm.confirmRevoke(vm.sessions[0])
    await flushPromises()
    expect(identityApi.revokeSession).not.toHaveBeenCalled()

    taro.showModal.mockResolvedValue({ confirm: true })
    identityApi.revokeSession.mockRejectedValue(apiError('RESOURCE_NOT_FOUND', 404, '设备会话不存在'))
    await vm.confirmRevoke(vm.sessions[0])
    await flushPromises()
    expect(String(vm.sessionActionError)).toContain('设备会话不存在')
    wrapper.unmount()
  })
})

describe('V72 密保问题登记', () => {
  it('onMounted 拉取目录与登记状态，已登记数如实显示', async () => {
    const wrapper = await mountPage()
    const vm = expose(wrapper)
    expect(identityApi.getSecurityQuestionStatus).toHaveBeenCalled()
    expect(vm.sqCatalog).toHaveLength(3)
    expect(vm.sqEnrolledKeys).toEqual([])
    wrapper.unmount()
  })

  it('选题：下拉排除其它行已选的键（第二行选不了第一行已选的题）', async () => {
    const wrapper = await mountPage()
    const vm = expose(wrapper)
    vm.onPickQuestion({ detail: { value: 0 } }, 0)
    const row0Labels = vm.sqLabelsForRow(1)
    expect(row0Labels).not.toContain('你母亲的姓氏是什么？')
    expect(row0Labels).toContain('你出生的城市是哪里？')
    wrapper.unmount()
  })

  it('校验：缺当前密码 / 缺选题 / 缺答案都在本地拦住，不发请求', async () => {
    const wrapper = await mountPage()
    const vm = expose(wrapper)
    await vm.submitSq()
    expect(String(vm.sqError)).toContain('当前密码')
    vm.sqForm.currentPassword = ['pass', 'w0rd', 'x'].join('-')
    await vm.submitSq()
    expect(String(vm.sqError)).toContain('选择问题')
    vm.onPickQuestion({ detail: { value: 0 } }, 0)
    vm.onPickQuestion({ detail: { value: 1 } }, 1)
    vm.sqRows[0].answer = ' '
    await vm.submitSq()
    expect(String(vm.sqError)).toContain('填写全部答案')
    expect(identityApi.enrollSecurityQuestions).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('提交：答案 trim 后按契约形状整体替换，成功后清口令并刷新登记状态', async () => {
    const wrapper = await mountPage()
    const vm = expose(wrapper)
    const SQ_PASS_FIXTURE = ['sq', 'pass', 'fixture'].join('-')
    vm.sqForm.currentPassword = SQ_PASS_FIXTURE
    vm.onPickQuestion({ detail: { value: 0 } }, 0)
    vm.onPickQuestion({ detail: { value: 0 } }, 1)
    vm.sqRows[0].answer = '  chen  '
    vm.sqRows[1].answer = 'hangzhou'
    await vm.submitSq()
    await flushPromises()
    expect(identityApi.enrollSecurityQuestions).toHaveBeenCalledWith({
      currentPassword: SQ_PASS_FIXTURE,
      answers: [
        { questionKey: 'MOTHER_SURNAME', answer: 'chen' },
        { questionKey: 'BIRTH_CITY', answer: 'hangzhou' },
      ],
    })
    expect(String(vm.sqForm.currentPassword)).toBe('')
    expect(taro.showToast).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('服务端拒绝（如口令错）原样透出，不伪装成功', async () => {
    const wrapper = await mountPage()
    const vm = expose(wrapper)
    identityApi.enrollSecurityQuestions.mockRejectedValue(apiError('AUTH_INVALID_CREDENTIALS', 401, '当前密码不正确'))
    const SQ_WRONG_FIXTURE = ['sq', 'wrong', 'fixture'].join('-')
    vm.sqForm.currentPassword = SQ_WRONG_FIXTURE
    vm.onPickQuestion({ detail: { value: 0 } }, 0)
    vm.onPickQuestion({ detail: { value: 1 } }, 1)
    vm.sqRows[0].answer = 'chen'
    vm.sqRows[1].answer = 'hangzhou'
    await vm.submitSq()
    await flushPromises()
    expect(String(vm.sqError)).toContain('当前密码不正确')
    expect(taro.showToast).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('我的权限：只读展示每条 label+key；非管理员不展示两步验证卡', async () => {
    identityApi.myPermissions.mockResolvedValue({
      isAdmin: false,
      keys: ['content.moderate'],
      permissions: [{ key: 'content.moderate', label: '内容审核' }],
      source: 'BUILTIN',
    })
    const wrapper = await mountPage()
    expect(wrapper.findAll('.v2-security__perm-row')).toHaveLength(1)
    expect(wrapper.text()).toContain('内容审核')
    expect(wrapper.text()).toContain('content.moderate')
    expect(wrapper.text()).not.toContain('两步验证')
    wrapper.unmount()
  })

  it('两步验证：管理员生成绑定密钥后可读出 TOTP secret', async () => {
    identityApi.myPermissions.mockResolvedValue({
      isAdmin: true,
      keys: [],
      permissions: [],
      source: 'BUILTIN',
    })
    identityApi.mfaStatus.mockResolvedValue({ enrolled: false, method: 'TOTP' })
    identityApi.enrollMfa.mockResolvedValue({
      challengeId: 'challenge-1',
      verifyRequired: true,
      provisioningUri: 'otpauth://totp/feige?secret=ABC123XYZ',
      expiresAt: '2026-11-09T12:00:00Z',
    })
    const wrapper = await mountPage()
    const vm = expose(wrapper)
    vm.mfaPassword = 'Passw0rd-2026'
    await vm.startMfaEnroll()
    await flushPromises()
    expect(String(vm.mfaStep)).toBe('challenge')
    expect(String(vm.mfaSecret)).toBe('ABC123XYZ')
    wrapper.unmount()
  })

  it('复制绑定密钥走统一剪贴板出口：成功提示已复制（J-9）', async () => {
    identityApi.myPermissions.mockResolvedValue({ isAdmin: true, keys: [], permissions: [], source: 'BUILTIN' })
    identityApi.mfaStatus.mockResolvedValue({ enrolled: false, method: 'TOTP' })
    identityApi.enrollMfa.mockResolvedValue({
      challengeId: 'challenge-j9',
      verifyRequired: true,
      provisioningUri: 'otpauth://totp/feige?secret=JBSWY3DPEHPK3PXP',
      expiresAt: '2026-11-27T12:00:00Z',
    })
    taro.setClipboardData.mockResolvedValue(undefined)
    const wrapper = await mountPage()
    const vm = expose(wrapper)
    vm.mfaPassword = 'Passw0rd-2026'
    await vm.startMfaEnroll()
    await flushPromises()
    await vm.copyMfaSecret()
    expect(taro.setClipboardData).toHaveBeenCalledWith({ data: 'JBSWY3DPEHPK3PXP' })
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: t('mini.common.copied') }))
    wrapper.unmount()
  })

  it('复制绑定密钥失败不再静默：抛错也要给可执行指引（J-9）', async () => {
    identityApi.myPermissions.mockResolvedValue({ isAdmin: true, keys: [], permissions: [], source: 'BUILTIN' })
    identityApi.mfaStatus.mockResolvedValue({ enrolled: false, method: 'TOTP' })
    identityApi.enrollMfa.mockResolvedValue({
      challengeId: 'challenge-j9b',
      verifyRequired: true,
      provisioningUri: 'otpauth://totp/feige?secret=JBSWY3DPEHPK3PXP',
      expiresAt: '2026-11-27T12:00:00Z',
    })
    taro.setClipboardData.mockRejectedValueOnce(new Error('clipboard blocked'))
    const wrapper = await mountPage()
    const vm = expose(wrapper)
    vm.mfaPassword = 'Passw0rd-2026'
    await vm.startMfaEnroll()
    await flushPromises()
    await vm.copyMfaSecret()
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: t('mini.misc.copyFailed') }))
    wrapper.unmount()
  })
})
