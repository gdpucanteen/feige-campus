import { beforeEach, describe, expect, it, vi } from 'vitest'

/**
 * session store（R-15 第一刀）：只做跨页共享的内存态。
 *
 * 边界断言：
 * 1) token 只经既有 `currentAccessToken()` 读取，store 只保存不可逆指纹；
 * 2) store 不写任何 storage（不引入第二套 token 存储）；
 * 3) authenticated 随存储中的 token 变化（syncFromStorage 后）；
 * 4) viewer / 租户缓存键为内存态，reset 后清空。
 */
const clientMock = vi.hoisted(() => ({ currentAccessToken: vi.fn<() => string | null>(() => null) }))
vi.mock('../services/api/client', () => clientMock)

const { setActivePinia, createPinia } = await import('pinia')
const { useSessionStore, fingerprintAccessToken, syncSessionWithTokensEvent } = await import('./session')
const { clearCrashReport, crashReport, recordCrash } = await import('../shared/crash-buffer')

describe('session store（Pinia）', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    clientMock.currentAccessToken.mockReset()
    clientMock.currentAccessToken.mockReturnValue(null)
    clearCrashReport()
  })

  it('无 token：未登录、指纹为空', () => {
    const store = useSessionStore()
    expect(store.syncFromStorage()).toBe(false)
    expect(store.authenticated).toBe(false)
    expect(store.tokenFingerprint).toBe('')
  })

  it('有 token：登录态为真，指纹稳定、不可逆、不含 token 原文', () => {
    const token = 'v2-access-token-for-test-0123456789'
    clientMock.currentAccessToken.mockReturnValue(token)
    const store = useSessionStore()
    expect(store.syncFromStorage()).toBe(true)
    expect(store.authenticated).toBe(true)
    expect(store.tokenFingerprint).toMatch(/^t[0-9a-f]{8}$/)
    expect(store.tokenFingerprint).not.toContain(token)
    // 同 token 多次同步 = 同指纹（跨页比较登录态是否变化）
    const first = store.tokenFingerprint
    store.syncFromStorage()
    expect(store.tokenFingerprint).toBe(first)
    // 不同 token → 不同指纹
    clientMock.currentAccessToken.mockReturnValue(token + 'x')
    store.syncFromStorage()
    expect(store.tokenFingerprint).not.toBe(first)
  })

  it('指纹函数不落盘、不读 cache：只对入参做单向散列', () => {
    expect(fingerprintAccessToken(null)).toBe('')
    expect(fingerprintAccessToken('abc')).toMatch(/^t[0-9a-f]{8}$/)
    expect(fingerprintAccessToken('abc')).toBe(fingerprintAccessToken('abc'))
    expect(fingerprintAccessToken('abc')).not.toBe(fingerprintAccessToken('abd'))
  })

  it('不引入第二套 token 存储：同步/查看器操作不写 storage', () => {
    clientMock.currentAccessToken.mockReturnValue('token-keep-in-existing-store')
    const setItemSpy = vi.spyOn(Storage.prototype, 'setItem')
    const store = useSessionStore()
    store.syncFromStorage()
    store.markViewer({ id: 'u1', tenantId: 't1', nickname: '同学' })
    store.reset()
    expect(setItemSpy).not.toHaveBeenCalled()
    setItemSpy.mockRestore()
  })

  it('viewer / 租户缓存键为内存态；reset 清空（跨页共享同一实例）', () => {
    const pageA = useSessionStore()
    const pageB = useSessionStore()
    expect(pageA).toBe(pageB)
    pageA.markViewer({ id: 'u1', tenantId: 'school-42', nickname: '同学' })
    expect(pageB.viewer).toEqual({ id: 'u1', tenantId: 'school-42', nickname: '同学' })
    expect(pageB.tenantCacheKey).toBe('tenant:school-42')
    pageB.reset()
    expect(pageA.viewer).toBeNull()
    expect(pageA.tenantCacheKey).toBe('')
    expect(pageA.authenticated).toBe(false)
  })

  it('reset 一并清空上一会话的崩溃诊断缓冲（#130 换号/登出不残留旧会话条目）', () => {
    recordCrash('vue.errorHandler', new Error('old session boom'))
    expect(crashReport()).toHaveLength(1)
    useSessionStore().reset()
    expect(crashReport()).toHaveLength(0)
  })

  it('token 生命周期 → session：saved（登录/401 刷新成功）同步登录态，cleared（登出/会话死亡）reset', () => {
    const token = 'v2-access-token-lifecycle'
    clientMock.currentAccessToken.mockReturnValue(token)
    syncSessionWithTokensEvent('saved')
    const store = useSessionStore()
    expect(store.authenticated).toBe(true)
    expect(store.tokenFingerprint).toMatch(/^t[0-9a-f]{8}$/)

    store.markViewer({ id: 'u1', tenantId: 't1' })
    syncSessionWithTokensEvent('cleared')
    expect(store.authenticated).toBe(false)
    expect(store.viewer).toBeNull()
    expect(store.tenantCacheKey).toBe('')
  })

  it('生命周期同步只读既有 token，不写 storage（不引入第二套 token 存储）', () => {
    clientMock.currentAccessToken.mockReturnValue('token-keep-in-existing-store')
    const setItemSpy = vi.spyOn(Storage.prototype, 'setItem')
    syncSessionWithTokensEvent('saved')
    syncSessionWithTokensEvent('cleared')
    expect(setItemSpy).not.toHaveBeenCalled()
    setItemSpy.mockRestore()
  })
})
