/**
 * usePageTemplates（P1-6）覆盖测试
 * 覆盖: schema 校验归一、存为模板/删除（localStorage 持久化）、JSON 导入校验失败提示
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { validateSchemaText, usePageTemplates } from './usePageTemplates'

vi.mock('element-plus', () => ({ ElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() } }))
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (v: string) => v }) }))

const VALID = JSON.stringify({
  schemaVersion: 1,
  settings: { bgColor: '#123456' },
  blocks: [{ id: 'a', type: 'text', props: { content: 'hi' } }],
})

describe('usePageTemplates cross-tab consistency', () => {
  beforeEach(() => {
    localStorage.clear()
    vi.clearAllMocks()
  })

  it('other tab updates are reflected in the current instance', () => {
    const { userTemplates } = usePageTemplates()
    const remote = [{ id: 'remote', name: 'Remote', schema: VALID, createdAt: 1700000001000 }]
    window.dispatchEvent(new StorageEvent('storage', {
      key: 'pb_user_templates',
      newValue: JSON.stringify(remote),
    }))
    expect(userTemplates.value).toEqual(remote)
  })

  it('saving a template preserves entries written by another tab', () => {
    localStorage.setItem('pb_user_templates', JSON.stringify([
      { id: 'remote', name: 'Remote', schema: VALID, createdAt: 1700000001000 },
    ]))
    const { saveAsTemplate } = usePageTemplates()
    expect(saveAsTemplate('Local', [{ id: 'a', type: 'text', props: {} }], {})).toBe(true)
    const stored = JSON.parse(localStorage.getItem('pb_user_templates') || '[]')
    expect(stored.map((item: { id: string }) => item.id)).toEqual(expect.arrayContaining(['remote']))
    expect(stored).toHaveLength(2)
  })
})

describe('validateSchemaText', () => {
  it('校验合法 schema 并归一 blocks/settings', () => {
    const result = validateSchemaText(VALID)
    expect(result.ok).toBe(true)
    expect(result.blocks).toHaveLength(1)
    expect(result.settings.bgColor).toBe('#123456')
  })

  it('兼容 legacy 数组形态且 settings 为空对象', () => {
    const result = validateSchemaText('[{"id":"a","type":"text","props":{}}]')
    expect(result.ok).toBe(true)
    expect(result.blocks).toHaveLength(1)
    expect(result.settings).toEqual({})
  })

  it('非法 JSON 与校验失败应返回 issues', () => {
    expect(validateSchemaText('{broken').ok).toBe(false)
    const bad = validateSchemaText([{ id: '', type: 'nope', props: {} }])
    expect(bad.ok).toBe(false)
    expect(bad.issues.length).toBeGreaterThan(0)
  })
})

describe('usePageTemplates', () => {
  beforeEach(() => {
    localStorage.clear()
    vi.clearAllMocks()
  })

  it('存为模板应持久化到 localStorage 且可删除', () => {
    const { userTemplates, saveAsTemplate, removeTemplate } = usePageTemplates()
    const blocks = [{ id: 'a', type: 'text', props: {} }]
    expect(saveAsTemplate('我的首页', blocks, { bgColor: '#000' })).toBe(true)
    expect(userTemplates.value).toHaveLength(1)
    expect(userTemplates.value[0].name).toBe('我的首页')
    // 持久化
    const stored = JSON.parse(localStorage.getItem('pb_user_templates') || '[]')
    expect(stored).toHaveLength(1)

    removeTemplate(userTemplates.value[0].id)
    expect(userTemplates.value).toHaveLength(0)
    expect(JSON.parse(localStorage.getItem('pb_user_templates') || '[]')).toHaveLength(0)
  })

  it('空名称或校验失败应拒绝存模板', () => {
    const { userTemplates, saveAsTemplate } = usePageTemplates()
    expect(saveAsTemplate('  ', [{ id: 'a', type: 'text', props: {} }], {})).toBe(false)
    expect(saveAsTemplate('坏模板', [{ id: '', type: 'nope', props: {} }], {})).toBe(false)
    expect(userTemplates.value).toHaveLength(0)
  })

  it('新实例应从 localStorage 恢复模板列表', () => {
    localStorage.setItem('pb_user_templates', JSON.stringify([
      { id: 't1', name: '历史模板', schema: VALID, createdAt: 1700000000000 },
    ]))
    const { userTemplates, removeTemplate } = usePageTemplates()
    expect(userTemplates.value.map(t => t.name)).toEqual(['历史模板'])
    removeTemplate('t1')
  })
})
