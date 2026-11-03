import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'

const { taro, growthApi, clipboard, shareLink, posterSave } = vi.hoisted(() => ({
  taro: {
    showToast: vi.fn(),
    getCurrentInstance: vi.fn(),
    // useShareAppMessage：页面 setup 期调用，捕获回调供分享路径断言
    useShareAppMessage: vi.fn(),
    nextTick: vi.fn((cb: () => void) => { cb() }),
    createSelectorQuery: vi.fn(),
    getSystemInfoSync: vi.fn(() => ({ pixelRatio: 2 })),
  },
  growthApi: {
    getMyInvite: vi.fn(),
    ensureMyInviteCode: vi.fn(),
    redeemInviteCode: vi.fn(),
    // V137 被邀请人任务进度
    getMyInviteeProgress: vi.fn(),
    // V140 邀请排行榜
    getInviteLeaderboard: vi.fn(),
  },
  clipboard: {
    copyText: vi.fn(),
    copyFailureHint: vi.fn(() => '复制失败，请长按选择文本'),
  },
  shareLink: {
    // 返回类型放宽到 string | null：fail-closed 用例要能覆写成 null（构造不出有效链接）
    buildInviteLink: vi.fn((codeText: string): string | null =>
      `https://h5.feige.example#/v2/pages/auth/index?invite=${codeText}`),
  },
  posterSave: {
    downloadH5Poster: vi.fn(),
    saveWeappCanvasPoster: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({
  default: taro,
  useShareAppMessage: taro.useShareAppMessage,
}))
vi.mock('../../services/api/growth', () => growthApi)
vi.mock('../../shared/clipboard', () => clipboard)
// 邀请深链构造：默认给有效链接（H5 可用）；fail-closed 用例里覆写返回 null
vi.mock('../../shared/share-link', () => shareLink)
vi.mock('../../shared/poster/poster-save', () => posterSave)

function summary(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return { invitedCount: 2, pointsEarned: 60, ...overrides }
}

function code(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    code: 'ABCD2345', state: 'ACTIVE', maxUses: 20, usedCount: 3,
    createdAt: '2026-10-01T00:00:00Z', ...overrides,
  }
}

/** 服务端下发的四档策略（前端不复刻门槛与分值，只照画）。 */
function tiers(overrides: Record<string, unknown>[] = []): Record<string, unknown>[] {
  const base = [
    { tier: 1, threshold: 3, bonusPoints: 30, achieved: false },
    { tier: 2, threshold: 5, bonusPoints: 60, achieved: false },
    { tier: 3, threshold: 10, bonusPoints: 150, achieved: false },
    { tier: 4, threshold: 20, bonusPoints: 300, achieved: false },
  ]
  return base.map((row, index) => ({ ...row, ...(overrides[index] ?? {}) }))
}

async function mountPage(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  clipboard.copyText.mockResolvedValue({ copied: true })
  growthApi.getMyInvite.mockResolvedValue(summary({ code: code() }))
  // V137 进度默认空列表（页面 invitedCount>0 时会拉一次）
  growthApi.getMyInviteeProgress.mockResolvedValue([])
  // V140 排行榜默认给一份两行的榜（空榜另有用例）
  growthApi.getInviteLeaderboard.mockResolvedValue(board())
})

/** V140 排行榜夹具：名次、掩码昵称与人数都由服务端算好，前端只照画。 */
function board(overrides: Record<string, unknown> = {}, rows?: Record<string, unknown>[]): Record<string, unknown> {
  return {
    window: 'WEEK',
    rows: rows ?? [
      { rank: 1, nicknameMasked: '李**', invitedCount: 3 },
      { rank: 3, nicknameMasked: '王**', invitedCount: 2 },
    ],
    myRank: 3,
    myInvitedCount: 2,
    ...overrides,
  }
}

/** V137 被邀请人进度夹具：tasks 与后端 InviteeTaskProgress 同形。 */
function invitee(overrides: Record<string, unknown> = {}, taskOverrides: Record<string, unknown>[] = []): Record<string, unknown> {
  const tasks = [
    { code: 'POST', target: 1, progress: 1, completed: true, claimed: true, rewardPoints: 5 },
    { code: 'COMMENT', target: 1, progress: 0, completed: false, claimed: false, rewardPoints: 3 },
    { code: 'LIKE', target: 1, progress: 0, completed: false, claimed: false, rewardPoints: 2 },
    { code: 'SIGN_IN', target: 1, progress: 1, completed: true, claimed: false, rewardPoints: 2 },
    { code: 'INVITE', target: 1, progress: 0, completed: false, claimed: false, rewardPoints: 10 },
    { code: 'TRADE', target: 1, progress: 0, completed: false, claimed: false, rewardPoints: 6 },
  ].map((row, index) => ({ ...row, ...(taskOverrides[index] ?? {}) }))
  return {
    inviteeId: '01970000-0000-7000-8000-000000000001',
    nicknameMasked: '张**',
    redeemedAt: '2026-10-31T00:00:00Z',
    tasks,
    ...overrides,
  }
}

describe('v2 邀请同学', () => {
  it('有码：渲染邀请码、成绩与已兑换次数；复制走统一出口并提示成功', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { copyCode: () => Promise<void> }

    expect(wrapper.text()).toContain('邀请同学')
    expect(wrapper.text()).toContain('ABCD2345')
    expect(wrapper.text()).toContain('已兑换 3/20')
    expect(wrapper.text()).toContain('2')
    expect(wrapper.text()).toContain('60')

    await vm.copyCode()
    expect(clipboard.copyText).toHaveBeenCalledWith('ABCD2345')
    expect(taro.showToast).toHaveBeenCalledWith({ title: '已复制', icon: 'none' })
    wrapper.unmount()
  })

  it('没码：点击生成调用建码接口并展示新码', async () => {
    growthApi.getMyInvite.mockResolvedValue(summary())
    growthApi.ensureMyInviteCode.mockResolvedValue(code({ code: 'WXYZ6789', usedCount: 0 }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { refreshCode: () => Promise<void> }

    expect(wrapper.text()).toContain('还没有邀请码')
    await vm.refreshCode()
    await flushPromises()
    expect(growthApi.ensureMyInviteCode).toHaveBeenCalled()
    expect(wrapper.text()).toContain('WXYZ6789')
    expect(taro.showToast).toHaveBeenCalledWith({ title: '邀请码已生成', icon: 'none' })
    wrapper.unmount()
  })

  it('兑换：下传输入码、提示奖励积分并刷新成绩', async () => {
    growthApi.redeemInviteCode.mockResolvedValue({
      code: 'WXYZ6789', inviterRewardPoints: 30, inviteeRewardPoints: 10,
      alreadyRedeemed: false, redeemedAt: '2026-10-31T00:00:00Z', tierBonusPoints: 0, tiersAchieved: [],
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { redeemInput: string; redeem: () => Promise<void> }

    vm.redeemInput = ' wxyz6789 '
    await vm.redeem()
    await flushPromises()

    expect(growthApi.redeemInviteCode).toHaveBeenCalledWith('wxyz6789')
    expect(wrapper.text()).toContain('兑换成功，+10 积分')
    expect(wrapper.text()).not.toContain('对方达成阶梯奖励')
    expect(growthApi.getMyInvite).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('阶梯卡：服务端下发四档就画四档，未达成显示"还差 N 人"并按人数折算进度', async () => {
    growthApi.getMyInvite.mockResolvedValue(summary({ code: code(), invitedCount: 2, tiers: tiers() }))
    const wrapper = await mountPage()

    expect(wrapper.text()).toContain('邀请阶梯奖励')
    const rows = wrapper.findAll('.v2-invite__tier')
    expect(rows).toHaveLength(4)
    expect(rows[0]!.text()).toContain('邀请满 3 人')
    expect(rows[0]!.text()).toContain('+30 积分')
    expect(rows[0]!.text()).toContain('还差 1 人')
    expect(rows[3]!.text()).toContain('邀请满 20 人')
    expect(rows[3]!.text()).toContain('还差 18 人')
    expect(rows[0]!.find('.v2-invite__tier-bar-fill').attributes('style')).toContain('width: 67%')
    expect(wrapper.text()).not.toContain('全部档位已达成')
    wrapper.unmount()
  })

  it('阶梯卡：已达成的档写"已达成"并满格，全部达成时给汇总提示', async () => {
    growthApi.getMyInvite.mockResolvedValue(summary({
      code: code(),
      invitedCount: 20,
      tiers: tiers([{ achieved: true, achievedAt: '2026-10-31T00:00:00Z' },
        { achieved: true, achievedAt: '2026-10-31T00:00:00Z' },
        { achieved: true, achievedAt: '2026-10-31T00:00:00Z' },
        { achieved: true, achievedAt: '2026-10-31T00:00:00Z' }]),
    }))
    const wrapper = await mountPage()

    const rows = wrapper.findAll('.v2-invite__tier')
    expect(rows[0]!.text()).toContain('已达成')
    expect(rows[0]!.text()).not.toContain('还差')
    expect(rows[0]!.find('.v2-invite__tier-bar-fill').attributes('style')).toContain('width: 100%')
    expect(wrapper.text()).toContain('全部档位已达成')
    wrapper.unmount()
  })

  it('阶梯卡：服务端没下发 tiers 时不画空卡，也不因缺字段报错', async () => {
    growthApi.getMyInvite.mockResolvedValue(summary({ code: code() }))
    const wrapper = await mountPage()

    expect(wrapper.findAll('.v2-invite__tier')).toHaveLength(0)
    expect(wrapper.text()).toContain('ABCD2345')
    wrapper.unmount()
  })

  it('兑换回执带阶梯奖：如实说明是对方拿到额外积分', async () => {
    growthApi.redeemInviteCode.mockResolvedValue({
      code: 'WXYZ6789', inviterRewardPoints: 30, inviteeRewardPoints: 10,
      alreadyRedeemed: false, redeemedAt: '2026-10-31T00:00:00Z', tierBonusPoints: 90, tiersAchieved: [1, 2],
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { redeemInput: string; redeem: () => Promise<void> }

    vm.redeemInput = 'WXYZ6789'
    await vm.redeem()
    await flushPromises()

    expect(wrapper.text()).toContain('兑换成功，+10 积分')
    expect(wrapper.text()).toContain('对方达成阶梯奖励，额外 +90 积分')
    wrapper.unmount()
  })

  it('阶梯算术：人数远超门槛不出负数、进度封顶 100%，达成行始终满格', async () => {
    growthApi.getMyInvite.mockResolvedValue(summary({
      code: code(),
      invitedCount: 200,
      tiers: tiers([{ achieved: true }, {}, {}, {}]),
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      tierLeft: (row: { threshold: number }) => number
      tierWidth: (row: { threshold: number; achieved: boolean }) => string
    }

    expect(vm.tierLeft({ threshold: 3 })).toBe(0)
    expect(vm.tierWidth({ threshold: 3, achieved: false })).toBe('100%')
    expect(vm.tierWidth({ threshold: 0, achieved: false })).toBe('100%')
    expect(vm.tierWidth({ threshold: 20, achieved: true })).toBe('100%')
    // 未达成的行也画得出来：200/20 折算后封顶，不溢出成 1000%
    expect(vm.tierWidth({ threshold: 20, achieved: false })).toBe('100%')
    wrapper.unmount()
  })

  it('兑换失败与加载失败：如实展示错误，重试可重新加载', async () => {
    growthApi.redeemInviteCode.mockRejectedValue(new V2ApiError({
      code: 'RESOURCE_NOT_FOUND', number: 404, httpStatus: 404, message: '邀请码不存在或已失效',
      traceId: 'trace-invite', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { redeemInput: string; redeem: () => Promise<void> }

    vm.redeemInput = 'FFFF9999'
    await vm.redeem()
    await flushPromises()
    expect(wrapper.text()).toContain('邀请码不存在或已失效')

    growthApi.getMyInvite.mockRejectedValueOnce(new Error('network'))
    const failing = await mountPage()
    expect((failing.vm as unknown as { phase: string }).phase).toBe('error')
    wrapper.unmount()
    failing.unmount()
  })

  // ---------------------------------------------------------------- V137 被邀请人进度

  it('进度区块（V137）：每位被邀请人一行，掩码昵称 + 任务 chip + "还差什么"一句话', async () => {
    growthApi.getMyInvite.mockResolvedValue(summary({ code: code(), invitedCount: 2 }))
    growthApi.getMyInviteeProgress.mockResolvedValue([
      invitee(),
      invitee({ inviteeId: '01970000-0000-7000-8000-000000000002', nicknameMasked: '李**' }),
    ])
    const wrapper = await mountPage()

    expect(wrapper.text()).toContain('他们的任务进度')
    expect(growthApi.getMyInviteeProgress).toHaveBeenCalled()
    const rows = wrapper.findAll('.v2-invite__invitee')
    expect(rows).toHaveLength(2)
    expect(rows[0]!.text()).toContain('张**')
    expect(rows[1]!.text()).toContain('李**')
    // 已完成任务 chip 高亮 + 待领奖文案；未完成任务 chip 显示进度
    expect(rows[0]!.text()).toContain('发布内容')
    expect(rows[0]!.text()).toContain('待领奖')
    expect(rows[0]!.text()).toContain('进度 0/1')
    // "还差什么任务"一句话：未完成项按词表名逗号相连
    expect(rows[0]!.text()).toContain('还差：发表评论、点赞他人、邀请同学、完成一笔成交')
    wrapper.unmount()
  })

  it('进度区块（V137）：全部任务完成给"今日任务全部完成"；服务端没回昵称给兜底文案', async () => {
    growthApi.getMyInviteeProgress.mockResolvedValue([
      invitee({ nicknameMasked: '' }, [
        { completed: true, progress: 1, claimed: false }, { completed: true, progress: 1 },
        { completed: true, progress: 1 }, { completed: true, progress: 1 },
        { completed: true, progress: 1 }, { completed: true, progress: 1 },
      ]),
    ])
    const wrapper = await mountPage()

    expect(wrapper.text()).toContain('同学')
    expect(wrapper.text()).toContain('今日任务全部完成')
    wrapper.unmount()
  })

  it('进度区块（V137）：拉取失败整卡只出"进度加载失败 + 重试"，不拖垮成绩/阶梯', async () => {
    growthApi.getMyInviteeProgress.mockRejectedValue(new Error('network'))
    const wrapper = await mountPage()

    expect(wrapper.text()).toContain('进度加载失败')
    expect(wrapper.text()).toContain('邀请阶梯奖励')
    expect(wrapper.findAll('.v2-invite__invitee')).toHaveLength(0)
    wrapper.unmount()
  })

  it('进度区块（V137）：还没邀请到人（invitedCount=0）整卡不渲染，也不发请求', async () => {
    growthApi.getMyInvite.mockResolvedValue(summary({ code: code(), invitedCount: 0 }))
    const wrapper = await mountPage()

    expect(growthApi.getMyInviteeProgress).not.toHaveBeenCalled()
    expect(wrapper.text()).not.toContain('他们的任务进度')
    wrapper.unmount()
  })

  // ---------------------------------------------------------------- V140 邀请排行榜

  it('排行榜（V140）：默认拉 WEEK 榜，行按服务端名次照画并给出我的名次', async () => {
    const wrapper = await mountPage()

    expect(growthApi.getInviteLeaderboard).toHaveBeenCalledWith('WEEK')
    expect(wrapper.text()).toContain('邀请排行榜')
    const rows = wrapper.findAll('.v2-invite__board-row')
    expect(rows).toHaveLength(2)
    expect(rows[0]!.text()).toContain('李**')
    expect(rows[0]!.text()).toContain('3 人')
    expect(rows[1]!.text()).toContain('王**')
    expect(wrapper.text()).toContain('我的名次：第 3 名 · 邀请 2 人')
    wrapper.unmount()
  })

  it('排行榜（V140）：并列同号不自增——两行都是 1 就画两个 1', async () => {
    growthApi.getInviteLeaderboard.mockResolvedValue(board({}, [
      { rank: 1, nicknameMasked: '李**', invitedCount: 3 },
      { rank: 1, nicknameMasked: '韩**', invitedCount: 3 },
      { rank: 3, nicknameMasked: '王**', invitedCount: 2 },
    ]))
    const wrapper = await mountPage()
    const ranks = wrapper.findAll('.v2-invite__board-rank').map((node) => node.text())

    expect(ranks).toEqual(['1', '1', '3'])
    wrapper.unmount()
  })

  it('排行榜（V140）：切窗口按新窗口重发；同窗口连点不再打接口', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      boardWindow: string; switchBoardWindow: (next: string) => Promise<void>;
      loadBoard: () => Promise<void>;
    }

    await vm.switchBoardWindow('MONTH')
    await flushPromises()
    expect(growthApi.getInviteLeaderboard).toHaveBeenLastCalledWith('MONTH')
    expect(vm.boardWindow).toBe('MONTH')

    growthApi.getInviteLeaderboard.mockClear()
    await vm.switchBoardWindow('MONTH')
    expect(growthApi.getInviteLeaderboard).not.toHaveBeenCalled()

    await vm.switchBoardWindow('ALL')
    await flushPromises()
    expect(growthApi.getInviteLeaderboard).toHaveBeenCalledTimes(1)
    expect(growthApi.getInviteLeaderboard).toHaveBeenCalledWith('ALL')
    wrapper.unmount()
  })

  it('排行榜（V140）：窗口 tab 文案取契约词表三档，选中态跟着 boardWindow 走', async () => {
    const wrapper = await mountPage()
    const tabs = wrapper.findAll('.v2-invite__board-tab')

    expect(tabs.map((node) => node.text())).toEqual(['近7天', '近30天', '总榜'])
    expect(tabs[0]!.classes()).toContain('v2-invite__board-tab--on')
    expect(tabs[1]!.classes()).not.toContain('v2-invite__board-tab--on')
    wrapper.unmount()
  })

  it('排行榜（V140）：窗口内没人上榜给空榜文案；myRank=0 说"暂无名次"而不是第 0 名', async () => {
    growthApi.getInviteLeaderboard.mockResolvedValue(board({ rows: [], myRank: 0, myInvitedCount: 0 }))
    const wrapper = await mountPage()

    expect(wrapper.findAll('.v2-invite__board-row')).toHaveLength(0)
    expect(wrapper.text()).toContain('这个窗口还没有人邀请成功')
    expect(wrapper.text()).toContain('这个窗口你还没有邀请成功，暂无名次')
    expect(wrapper.text()).not.toContain('第 0 名')
    wrapper.unmount()
  })

  it('排行榜（V140）：拉取失败只坏这张卡——成绩/阶梯照常，重试按钮能再拉一次', async () => {
    growthApi.getInviteLeaderboard.mockRejectedValueOnce(new Error('network'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { loadBoard: () => Promise<void>; boardPhase: string }

    expect(wrapper.text()).toContain('排行榜加载失败')
    expect(vm.boardPhase).toBe('error')
    expect(wrapper.text()).toContain('邀请阶梯奖励')
    expect(wrapper.text()).toContain('ABCD2345')

    await vm.loadBoard()
    await flushPromises()
    expect(vm.boardPhase).toBe('ready')
    expect(wrapper.findAll('.v2-invite__board-row')).toHaveLength(2)
    wrapper.unmount()
  })

  // ---------------------------------------------------------------- V137 邀请海报

  it('海报按钮（V137）：有码且链接构造得出来时可见；点开浮层、收起即关', async () => {
    // jsdom 无 canvas 实现：打桩 getContext 返回 null，页面走"合成不了就空预览"分支，
    // 也不会向测试输出刷 "Not implemented" 噪音（feed 海报用例同款处理思路）。
    const getContextSpy = vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(null)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { openPoster: () => void; closePoster: () => void; posterOpen: boolean }

    expect(wrapper.text()).toContain('生成邀请海报')
    expect((vm as unknown as { posterAvailable: boolean }).posterAvailable).toBe(true)
    vm.openPoster()
    expect(vm.posterOpen).toBe(true)
    vm.closePoster()
    expect(vm.posterOpen).toBe(false)
    getContextSpy.mockRestore()
    wrapper.unmount()
  })

  it('海报按钮 fail-closed（V137）：链接构造不出来时整颗按钮不渲染，只留一行说明（不画死链二维码）', async () => {
    shareLink.buildInviteLink.mockReturnValue(null)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { posterAvailable: boolean; openPoster: () => void }

    expect(vm.posterAvailable).toBe(false)
    expect(wrapper.text()).not.toContain('生成邀请海报')
    expect(wrapper.text()).toContain('海报暂不可用')
    // fail-closed 也要 fail-closed 得彻底：openPoster 直接 no-op
    vm.openPoster()
    expect((vm as unknown as { posterOpen: boolean }).posterOpen).toBe(false)
    wrapper.unmount()
    // 显式恢复默认实现，不依赖 mockReset 的版本语义（后续用例还要用有效链接）
    shareLink.buildInviteLink.mockImplementation(
      (codeText: string) => `https://h5.feige.example#/v2/pages/auth/index?invite=${codeText}`,
    )
  })

  it('weapp 分享卡片（V137）：分享路径落 auth 页并带 invite 参数（登录/注册后自动绑定）', async () => {
    const wrapper = await mountPage()

    expect(taro.useShareAppMessage).toHaveBeenCalled()
    const shareFactory = taro.useShareAppMessage.mock.calls[0]![0] as () => { title: string; path: string }
    const share = shareFactory()
    expect(share.path).toBe('/v2/pages/auth/index?invite=ABCD2345')
    wrapper.unmount()
  })

  it('weapp 分享卡片（V137）：还没建码时分享路径落邀请页本页，不带 invite', async () => {
    growthApi.getMyInvite.mockResolvedValue(summary())
    const wrapper = await mountPage()

    const shareFactory = taro.useShareAppMessage.mock.calls[0]![0] as () => { title: string; path: string }
    expect(shareFactory().path).toBe('/v2/pages-trade/invite/index')
    wrapper.unmount()
  })
})
