/**
 * 敏感词库页（V82）交互测试——钉子钉在契约事实上：
 * 挂载即拉词库（limit=200 有界一页 + enabled 筛选服务端消费）；
 * 批量新增按逗号/换行切分、短词滤除、理由必填（2-512）；启停带行版本（expectedRevision）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type WordRow = Schemas['AdminSensitiveWordRecord']

const ElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
const promptMock = vi.fn()
vi.mock('element-plus', () => ({
  ElMessage,
  ElMessageBox: { prompt: (...args: unknown[]) => promptMock(...args) },
}))

const api = {
  listSensitiveWords: vi.fn(),
  addSensitiveWords: vi.fn(),
  setSensitiveWordState: vi.fn(),
  removeSensitiveWord: vi.fn(),
}
vi.mock('../../api/admin', () => api)

let stubRow: WordRow

function row(overrides: Partial<WordRow> = {}): WordRow {
  return {
    id: '0198cccc-7aaa-7ccc-8ddd-eeeeffff0001',
    word: '违禁词甲',
    enabled: true,
    revision: 3,
    createdAt: '2026-10-20T00:00:00Z',
    updatedAt: '2026-10-21T00:00:00Z',
    ...overrides,
  }
}

async function mountPage() {
  const mod = (await import('./sensitive-words.vue')).default
  const config = createGlobalConfig()
  config.stubs = {
    ...config.stubs,
    ElTable: { template: '<div class="el-table"><slot /></div>' },
    ElTableColumn: {
      methods: { stubRow: () => stubRow },
      template: '<div class="el-table-column"><slot :row="stubRow()" :index="0" /></div>',
    },
  }
  return mount(mod, { global: config })
}

describe('敏感词库页（V82）', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    stubRow = row()
    api.listSensitiveWords.mockResolvedValue({ items: [row()] })
    api.addSensitiveWords.mockResolvedValue({ items: [row()], duplicateWords: [] })
    api.setSensitiveWordState.mockResolvedValue(row({ enabled: false, revision: 4 }))
    api.removeSensitiveWord.mockResolvedValue(undefined)
  })

  it('挂载即拉词库（limit=200）：行数据进列表状态（部分列走 prop 直渲，stub 不展开）', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    expect(api.listSensitiveWords).toHaveBeenCalledWith({ limit: 200 })
    const vm = wrapper.vm as unknown as { rows: WordRow[] }
    expect(vm.rows).toHaveLength(1)
    expect(vm.rows[0].word).toBe('违禁词甲')
    // 操作列（slot 渲染）在场
    expect(wrapper.text()).toContain('删除')
    wrapper.unmount()
  })

  it('enabled 筛选服务端消费：切换筛选带参重查', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    api.listSensitiveWords.mockClear()
    const vm = wrapper.vm as unknown as {
      enabledFilter: boolean | null
      onFilterChange: () => void
    }
    vm.enabledFilter = true
    vm.onFilterChange()
    await flushPromises()
    expect(api.listSensitiveWords).toHaveBeenLastCalledWith({ limit: 200, enabled: true })
    wrapper.unmount()
  })

  it('批量新增：逗号/换行切分、短词滤除、理由随行；空词表不发请求', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      addWordsText: string
      addReason: string
      submitAdd: () => Promise<void>
    }
    vm.addWordsText = '违禁词乙， 违禁词丙\nA'
    vm.addReason = '风控更新'
    await vm.submitAdd()
    await flushPromises()
    // 短词 'A'（<2 字）被滤除，两词入参；长度不合规的词单独计数并在成功提示里回告
    expect(api.addSensitiveWords).toHaveBeenCalledWith(['违禁词乙', '违禁词丙'], '风控更新')
    expect(ElMessage.success).toHaveBeenCalledWith(expect.stringContaining('跳过长度不合规 1 个'))

    vm.addWordsText = ''
    await vm.submitAdd()
    expect(ElMessage.warning).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('批量新增超契约 200 词上限：本地截断并明说，请求只带前 200 个', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      addWordsText: string
      addReason: string
      submitAdd: () => Promise<void>
    }
    const many = Array.from({ length: 205 }, (_, i) => `违规词${String(i).padStart(3, '0')}`)
    vm.addWordsText = many.join('，')
    vm.addReason = '风控更新'
    await vm.submitAdd()
    await flushPromises()
    expect(ElMessage.warning).toHaveBeenCalledWith('一次最多添加 200 个词，已截断')
    const sent = api.addSensitiveWords.mock.calls.at(-1)?.[0] as string[]
    expect(sent).toHaveLength(200)
    expect(sent[0]).toBe('违规词000')
    expect(sent[199]).toBe('违规词199')
    expect(ElMessage.success).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('行启停/删除在途时两颗行按钮都禁用（mutating 锁），完成后恢复', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      mutating: boolean
      toggleEnabled: (r: WordRow) => Promise<void>
      removeRow: (r: WordRow) => Promise<void>
    }
    expect(vm.mutating).toBe(false)

    let resolveToggle: (value: WordRow) => void = () => undefined
    api.setSensitiveWordState.mockImplementationOnce(
      () => new Promise<WordRow>((resolve) => { resolveToggle = resolve }))
    promptMock.mockResolvedValue({ value: '停用理由' })
    const pendingToggle = vm.toggleEnabled(stubRow)
    await flushPromises()
    expect(vm.mutating).toBe(true)
    // 本 spec 的挂载只 stub 了 ElTable/ElTableColumn（el-button 是未解析标签），
    // disabled 属性直接落在 el-button 标签上；两颗行按钮（启停+删除）都必须带着它
    expect(wrapper.findAll('[disabled]').length).toBe(2)
    resolveToggle(row({ enabled: false, revision: 4 }))
    await pendingToggle
    await flushPromises()
    expect(vm.mutating).toBe(false)

    let resolveRemove: (value: undefined) => void = () => undefined
    api.removeSensitiveWord.mockImplementationOnce(
      () => new Promise<undefined>((resolve) => { resolveRemove = resolve }))
    promptMock.mockResolvedValue({ value: '删除理由' })
    const pendingRemove = vm.removeRow(stubRow)
    await flushPromises()
    expect(vm.mutating).toBe(true)
    resolveRemove(undefined)
    await pendingRemove
    await flushPromises()
    expect(vm.mutating).toBe(false)
    wrapper.unmount()
  })

  it('启停带行版本（expectedRevision）；删除经确认框', async () => {
    api.removeSensitiveWord.mockResolvedValue(undefined)
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      toggleEnabled: (r: WordRow) => Promise<void>
      removeRow: (r: WordRow) => Promise<void>
    }
    promptMock.mockResolvedValue({ value: '停用理由' })
    await vm.toggleEnabled(stubRow)
    expect(api.setSensitiveWordState).toHaveBeenCalledWith(
      '0198cccc-7aaa-7ccc-8ddd-eeeeffff0001', false, 3, '停用理由')
    promptMock.mockResolvedValue({ value: '删除理由' })
    await vm.removeRow(stubRow)
    expect(api.removeSensitiveWord).toHaveBeenCalledWith(
      '0198cccc-7aaa-7ccc-8ddd-eeeeffff0001', '删除理由')
    wrapper.unmount()
  })
})
