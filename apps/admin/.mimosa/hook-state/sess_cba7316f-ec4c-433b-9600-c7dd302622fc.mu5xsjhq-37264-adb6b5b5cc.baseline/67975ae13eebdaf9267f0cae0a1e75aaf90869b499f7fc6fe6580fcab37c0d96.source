/**
 * invite-lottery.vue 深度交互测试
 * 接线同步: 参与名单改走管理端接口 lotteryApi.adminInviteParticipants
 * （GET /v1/admin/invite-code/{lotteryId}/participants），列字段对齐 InviteCodeParticipant 实体
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

const mockLotteryApi = {
  adminInviteParticipants: vi.fn(),
}
const mockSocialFeatureApi = {
  inviteCodeInfo: vi.fn(),
}
vi.mock('@/api', () => ({ lotteryApi: mockLotteryApi, socialFeatureApi: mockSocialFeatureApi }))

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
const mockElMessageBox = { confirm: vi.fn(), alert: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage, ElMessageBox: mockElMessageBox }))
vi.mock('vue-router', () => ({ useRoute: () => ({ params: {}, query: {} }), useRouter: () => ({ push: vi.fn() }) }))
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))
vi.mock('@element-plus/icons-vue', () => createIconMock())
vi.mock('@/stores', () => ({
  useAuthStore: () => ({ schoolId: 1, isLoggedIn: true, role: 'admin' }),
  useAppStore: () => ({ darkMode: false, toggleDarkMode: vi.fn(), initTheme: vi.fn() }),
}))

describe('invite-lottery.vue 深度交互测试（管理端参与名单）', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockSocialFeatureApi.inviteCodeInfo.mockResolvedValue({
      hasLottery: true,
      lottery: { id: 'lot-1', title: '邀请码抽奖', state: 1, drawTime: '', description: '描述' },
    })
    mockLotteryApi.adminInviteParticipants.mockResolvedValue({
      list: [
        { id: 'p1', lotteryId: 'lot-1', userId: 'u1', invitationCode: 'ABC1', haveInvited: 1, inviterUserId: 'u0', tokenCount: 3, isWinner: 1, createTime: '2026-01-01' },
        { id: 'p2', lotteryId: 'lot-1', userId: 'u2', invitationCode: 'ABC2', haveInvited: 0, inviterUserId: '', tokenCount: 1, isWinner: 0, createTime: '2026-01-02' },
      ],
      total: 2,
    })
  })

  async function mountInviteLottery() {
    const mod = await import('./invite-lottery.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return w
  }

  it('应成功挂载并加载活动信息与管理端参与名单', async () => {
    const w = await mountInviteLottery()
    expect(mockSocialFeatureApi.inviteCodeInfo).toHaveBeenCalled()
    expect(mockLotteryApi.adminInviteParticipants).toHaveBeenCalledWith('lot-1', { page: 1, pageSize: 20 })
    expect(w.vm.participants.length).toBe(2)
    expect(w.vm.total).toBe(2)
    expect(w.vm.lottery.id).toBe('lot-1')
    w.unmount()
  })

  it('活动信息缺失（无 lottery.id）时不应调用参与名单接口', async () => {
    mockSocialFeatureApi.inviteCodeInfo.mockResolvedValue({ hasLottery: false, message: '暂无进行中的抽奖活动' })
    const w = await mountInviteLottery()
    expect(mockLotteryApi.adminInviteParticipants).not.toHaveBeenCalled()
    expect(w.vm.participants.length).toBe(0)
    w.unmount()
  })

  it('参与名单加载失败应显示错误并清空', async () => {
    mockLotteryApi.adminInviteParticipants.mockRejectedValueOnce(new Error('fail'))
    const w = await mountInviteLottery()
    expect(mockElMessage.error).toHaveBeenCalledWith('加载失败')
    expect(w.vm.participants.length).toBe(0)
    expect(w.vm.participantsLoading).toBe(false)
    w.unmount()
  })

  it('handleFilter 应重置页码并重新拉取名单', async () => {
    const w = await mountInviteLottery()
    vi.clearAllMocks()
    mockLotteryApi.adminInviteParticipants.mockResolvedValue({ list: [], total: 0 })
    w.vm.page = 3
    await w.vm.handleFilter()
    await flushPromises()
    expect(w.vm.page).toBe(1)
    expect(mockLotteryApi.adminInviteParticipants).toHaveBeenCalledWith('lot-1', { page: 1, pageSize: 20 })
    w.unmount()
  })
})
