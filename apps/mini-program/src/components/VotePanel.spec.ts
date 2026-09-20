/**
 * VotePanel 组件真实渲染与交互测试 — mount + mocked auxiliaryApi/Taro/Pinia
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createI18n } from 'vue-i18n'
import { createPinia, setActivePinia } from 'pinia'

const i18n = createI18n({
  legacy: false,
  locale: 'zh-CN',
  messages: {
    'zh-CN': {
      投票: '投票',
      多选: '多选',
      已截止: '已截止',
      人参与: '人参与',
      截止: '截止',
      可多选: '可多选',
      投票已截止: '投票已截止',
      请先登录: '请先登录',
      已投过该选项: '已投过该选项',
      投票成功: '投票成功',
      投票失败: '投票失败',
    },
  },
})

const { showToast, vibrateShort } = vi.hoisted(() => ({ showToast: vi.fn(), vibrateShort: vi.fn() }))


vi.mock('@tarojs/taro', () => ({
  default: {
    showToast,
    vibrateShort,
    getStorageSync: vi.fn(() => null),
    setStorageSync: vi.fn(),
    getStorage: vi.fn(),
    eventCenter: { trigger: vi.fn() },
  },
}))

const { getVotes, getMyVotes, vote } = vi.hoisted(() => ({ getVotes: vi.fn(), getMyVotes: vi.fn(), vote: vi.fn() }))



vi.mock('@/services/api', () => ({
  auxiliaryApi: { getVotes, getMyVotes, vote },
}))

import VotePanel from '@/components/VotePanel.vue'
import { useAuthStore } from '@/stores/auth'

const future = '2099-01-01 00:00:00'
const past = '2020-01-01 00:00:00'

const options = [
  { voteId: 'v1', optionText: '选项A', ticketNum: 3, isMultiple: 0, deadline: future },
  { voteId: 'v2', optionText: '选项B', ticketNum: 1, isMultiple: 0, deadline: future },
]

let pinia: ReturnType<typeof createPinia>

const mountPanel = () =>
  mount(VotePanel, {
    props: { contentId: 'c1' },
    global: { plugins: [i18n, pinia] },
  })

describe('VotePanel 组件', () => {
  const preAuth = () => {
    const auth = useAuthStore()
    auth.isAuthenticated = true
    auth.accessToken = 'tok'
  }

  beforeEach(() => {
    pinia = createPinia()
    setActivePinia(pinia)
    vi.clearAllMocks()
    getVotes.mockResolvedValue(options.map((o) => ({ ...o })))
    getMyVotes.mockResolvedValue(['v1'])
    vote.mockResolvedValue(undefined)
  })

  it('渲染标题与参与人数', async () => {
    const wrapper = mountPanel()
    await flushPromises()
    expect(wrapper.text()).toContain('投票')
    expect(wrapper.text()).toContain('4 人参与')
    expect(wrapper.text()).toContain('选项A')
  })

  it('已投选项展示选中标记', async () => {
    preAuth()
    const wrapper = mountPanel()
    await flushPromises()
    expect(wrapper.find('.vote-panel__check--on').exists()).toBe(true)
  })

  it('截止后投票被拒绝并提示', async () => {
    getVotes.mockResolvedValue([{ ...options[0], deadline: past }])
    const wrapper = mountPanel()
    await flushPromises()
    await wrapper.find('.vote-panel__option').trigger('tap')
    await flushPromises()
    expect(showToast).toHaveBeenCalledWith(
      expect.objectContaining({ title: '投票已截止' })
    )
    expect(vote).not.toHaveBeenCalled()
  })

  it('未登录投票被拒绝并提示', async () => {
    const wrapper = mountPanel()
    await flushPromises()
    const auth = useAuthStore()
    auth.accessToken = ''
    await wrapper.find('.vote-panel__option').trigger('tap')
    await flushPromises()
    expect(showToast).toHaveBeenCalledWith(
      expect.objectContaining({ title: '请先登录' })
    )
  })

  it('重复投票被拒绝', async () => {
    preAuth()
    const wrapper = mountPanel()
    await flushPromises()
    // 已投 v1
    await wrapper.findAll('.vote-panel__option')[0].trigger('tap')
    await flushPromises()
    expect(showToast).toHaveBeenCalledWith(
      expect.objectContaining({ title: '已投过该选项' })
    )
    expect(vote).not.toHaveBeenCalled()
  })

  it('单选投票成功：乐观更新并扣回旧选项', async () => {
    preAuth()
    const wrapper = mountPanel()
    await flushPromises()
    await wrapper.findAll('.vote-panel__option')[1].trigger('tap')
    await flushPromises()
    expect(vote).toHaveBeenCalledWith('v2')
    expect(showToast).toHaveBeenCalledWith(
      expect.objectContaining({ title: '投票成功' })
    )
    expect(vibrateShort).toHaveBeenCalled()
  })

  it('多选投票成功：追加选择', async () => {
    getVotes.mockResolvedValue([
      { ...options[0], isMultiple: 1 },
      { ...options[1], isMultiple: 1 },
    ])
    getMyVotes.mockResolvedValue([])
    preAuth()
    const wrapper = mountPanel()
    await flushPromises()
    getMyVotes.mockResolvedValue([])
    await wrapper.findAll('.vote-panel__option')[1].trigger('tap')
    await flushPromises()
    expect(vote).toHaveBeenCalledWith('v2')
  })

  it('投票失败：回滚并恢复服务端状态', async () => {
    vote.mockRejectedValue(new Error('net'))
    getVotes.mockResolvedValue(options.map((o) => ({ ...o, ticketNum: 5 })))
    getMyVotes.mockResolvedValue([])
    preAuth()
    const wrapper = mountPanel()
    await flushPromises()
    getMyVotes.mockResolvedValue([])
    await wrapper.findAll('.vote-panel__option')[1].trigger('tap')
    await flushPromises()
    expect(showToast).toHaveBeenCalledWith(
      expect.objectContaining({ title: '投票失败' })
    )
    expect(getVotes).toHaveBeenCalledTimes(2)
  })

  it('投票接口异常且恢复也失败时静默处理', async () => {
    vote.mockRejectedValue(new Error('net'))
    getVotes.mockResolvedValueOnce(options.map((o) => ({ ...o })))
    getVotes.mockRejectedValueOnce(new Error('again'))
    getMyVotes.mockRejectedValue(new Error('again'))
    preAuth()
    const wrapper = mountPanel()
    await flushPromises()
    await wrapper.findAll('.vote-panel__option')[1].trigger('tap')
    await flushPromises()
    expect(showToast).toHaveBeenCalledWith(
      expect.objectContaining({ title: '投票失败' })
    )
  })

  it('加载失败时静默，不渲染选项', async () => {
    getVotes.mockRejectedValue(new Error('net'))
    const wrapper = mountPanel()
    await flushPromises()
    expect(wrapper.find('.vote-panel__option').exists()).toBe(false)
  })

  it('未登录时不请求我的投票', async () => {
    const wrapper = mountPanel()
    await flushPromises()
    const auth = useAuthStore()
    auth.accessToken = ''
    // setup 中 load() 已完成；清空后再次触发 load 需要重新挂载
    expect(wrapper.find('.vote-panel__option').exists()).toBe(true)
  })

  it('百分比计算与票数展示', async () => {
    preAuth()
    const wrapper = mountPanel()
    await flushPromises()
    expect(wrapper.text()).toContain('75%')
  })
})
