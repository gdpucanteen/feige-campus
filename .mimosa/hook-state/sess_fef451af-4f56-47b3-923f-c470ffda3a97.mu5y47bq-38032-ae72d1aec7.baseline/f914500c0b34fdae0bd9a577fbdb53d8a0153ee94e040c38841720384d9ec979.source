/**
 * useCloudTemplates（pm-editor P1-6 云端模板库）覆盖测试
 * 覆盖: 保存前 schema 校验拦截（不合法不发请求）、保存成功注入列表、
 *       加载失败/成功、删除成功移除、空名称拦截、isMine 归属预判
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { useCloudTemplates } from './useCloudTemplates'
import type { PageBuilderTemplate } from '@/api/types'

const mockTemplates = vi.fn()
const mockCreateTemplate = vi.fn()
const mockDeleteTemplate = vi.fn()

vi.mock('@/api/modules', () => ({
  pageBuilderApi: {
    templates: (...args: unknown[]) => mockTemplates(...args),
    createTemplate: (...args: unknown[]) => mockCreateTemplate(...args),
    deleteTemplate: (...args: unknown[]) => mockDeleteTemplate(...args),
  },
}))

vi.mock('element-plus', () => ({ ElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() } }))
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (v: string) => v }) }))

const VALID_BLOCKS = [{ id: 'a', type: 'text', props: { content: 'hi' } }]
const SAVED: PageBuilderTemplate = { id: '9', name: '首页模板', schema: '{"schemaVersion":1,"blocks":[]}' }

describe('useCloudTemplates', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('保存到云端前先过 parsePageSchema 校验，不合法 schema 不发请求', async () => {
    const { saveAsCloudTemplate } = useCloudTemplates()

    const result = await saveAsCloudTemplate('坏模板', [{ id: '', type: 'nope', props: {} }], {})

    expect(result).toBeNull()
    expect(mockCreateTemplate).not.toHaveBeenCalled()
  })

  it('空名称直接拦截', async () => {
    const { saveAsCloudTemplate } = useCloudTemplates()

    expect(await saveAsCloudTemplate('   ', VALID_BLOCKS, {})).toBeNull()
    expect(mockCreateTemplate).not.toHaveBeenCalled()
  })

  it('校验通过后携带 schema 文本保存并前插列表', async () => {
    mockCreateTemplate.mockResolvedValue(SAVED)
    const { saveAsCloudTemplate, cloudTemplates } = useCloudTemplates()

    const saved = await saveAsCloudTemplate('首页模板', VALID_BLOCKS, { bgColor: '#101010' }, '描述')

    expect(saved).toEqual(SAVED)
    expect(mockCreateTemplate).toHaveBeenCalledWith({
      name: '首页模板',
      description: '描述',
      schema: expect.stringContaining('"schemaVersion":1'),
    })
    // schema 是可被 validateSchemaText 通过的 JSON 文本
    const payload = mockCreateTemplate.mock.calls[0][0] as { schema: string }
    expect(JSON.parse(payload.schema).blocks).toHaveLength(1)
    expect(cloudTemplates.value[0].id).toBe('9')
  })

  it('保存请求失败时返回 null 且不破坏列表', async () => {
    mockCreateTemplate.mockRejectedValue(new Error('页面配置超过500KB'))
    const { saveAsCloudTemplate, cloudTemplates } = useCloudTemplates()

    const result = await saveAsCloudTemplate('超限模板', VALID_BLOCKS, {})

    expect(result).toBeNull()
    expect(cloudTemplates.value).toHaveLength(0)
  })

  it('加载列表成功并标记 loaded', async () => {
    mockTemplates.mockResolvedValue({ list: [SAVED], total: 1, page: 1, pageSize: 100, hasMore: false })
    const { loadCloudTemplates, cloudTemplates, cloudLoaded } = useCloudTemplates()

    await loadCloudTemplates('首页')

    expect(mockTemplates).toHaveBeenCalledWith({ page: 1, pageSize: 100, keyword: '首页' })
    expect(cloudLoaded.value).toBe(true)
    expect(cloudTemplates.value).toEqual([SAVED])
  })

  it('加载失败时清空列表并提示，可再次重试', async () => {
    mockTemplates.mockRejectedValue(new Error('网络错误'))
    const { loadCloudTemplates, cloudTemplates, cloudLoaded } = useCloudTemplates()

    await loadCloudTemplates()

    expect(cloudTemplates.value).toEqual([])
    expect(cloudLoaded.value).toBe(false)

    mockTemplates.mockResolvedValue({ list: [SAVED], total: 1, page: 1, pageSize: 100, hasMore: false })
    await loadCloudTemplates()
    expect(cloudLoaded.value).toBe(true)
  })

  it('删除成功后从列表移除；失败保留原列表', async () => {
    mockDeleteTemplate.mockResolvedValueOnce({})
    const { removeCloudTemplate, cloudTemplates } = useCloudTemplates()
    cloudTemplates.value = [SAVED]

    expect(await removeCloudTemplate('9')).toBe(true)
    expect(cloudTemplates.value).toHaveLength(0)

    mockDeleteTemplate.mockRejectedValueOnce(new Error('仅模板创建者或平台管理员可删除'))
    cloudTemplates.value = [SAVED]
    expect(await removeCloudTemplate('9')).toBe(false)
    expect(cloudTemplates.value).toHaveLength(1)
  })

  it('isMine 仅作体验性预判，未设置 currentActor 时恒为 false', () => {
    const { isMine, currentActor } = useCloudTemplates()

    expect(isMine({ ...SAVED, creatorId: 'alice' })).toBe(false)
    currentActor.value = 'alice'
    expect(isMine({ ...SAVED, creatorId: 'alice' })).toBe(true)
    expect(isMine({ ...SAVED, creatorId: 'bob' })).toBe(false)
  })
})
