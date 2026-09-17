/**
 * rich-text-editor.vue 覆盖补齐测试
 * 覆盖: 工具栏各命令执行、execCommand 不可用时的 Selection API 后备(含异常回退)、
 *       内容输入消毒与 v-model 派发、外部 modelValue 同步、HTML 手工编辑同步
 */
import { describe, expect, it, vi, beforeEach, afterEach } from 'vitest'
import { defineComponent } from 'vue'
import { mount, type VueWrapper } from '@vue/test-utils'
import RichTextEditor from './rich-text-editor.vue'
import { createGlobalConfig } from '@/test/mount-helper'

vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (key: string) => key }) }))

/** 可交互 ElInput stub：v-model 与 input 事件真实联动 */
const interactiveElInput = defineComponent({
  name: 'ElInput',
  props: ['modelValue'],
  emits: ['update:modelValue', 'input'],
  methods: {
    onInput(e: Event) {
      const v = (e.target as HTMLInputElement).value
      this.$emit('update:modelValue', v)
      this.$emit('input', v)
    },
  },
  template: '<input :value="modelValue" @input="onInput" />',
})

describe('rich-text-editor 覆盖补齐', () => {
  const wrappers: VueWrapper[] = []
  let execSpy: ReturnType<typeof vi.fn>

  beforeEach(() => {
    execSpy = vi.fn()
    ;(document as unknown as { execCommand: unknown }).execCommand = execSpy
    vi.spyOn(console, 'warn').mockImplementation(() => undefined)
  })

  afterEach(() => {
    wrappers.splice(0).forEach((w) => w.unmount())
    vi.restoreAllMocks()
    ;(document as unknown as { execCommand: unknown }).execCommand = undefined
  })

  const mountEditor = (modelValue = '<p>hello</p>') => {
    const w = mount(RichTextEditor, {
      ...createGlobalConfig({ stubs: { ElInput: interactiveElInput } }),
      props: { modelValue },
      attachTo: document.body,
    })
    wrappers.push(w)
    return w
  }

  const editorEl = (w: VueWrapper) => w.find('.rte-content').element as HTMLElement

  it('挂载时同步内容并渲染工具栏', () => {
    const w = mountEditor()
    expect(editorEl(w).innerHTML).toBe('<p>hello</p>')
    expect(w.findAll('button').length).toBeGreaterThan(5)
  })

  it('点击加粗按钮应执行 execCommand bold 并派发更新', async () => {
    const w = mountEditor()
    const boldBtn = w.findAll('button').find((b) => b.text() === 'B')!
    await boldBtn.trigger('click')
    expect(execSpy).toHaveBeenCalledWith('bold', false, undefined)
    expect(w.emitted('update:modelValue')).toBeTruthy()
    expect(w.emitted('change')).toHaveLength(1)
  })

  it('标题按钮应携带 formatBlock 参数', async () => {
    const w = mountEditor()
    const hBtn = w.findAll('button').find((b) => b.text() === 'H')!
    await hBtn.trigger('click')
    expect(execSpy).toHaveBeenCalledWith('formatBlock', false, '<h3>')
  })

  it('引用与对齐命令应执行对应 execCommand', async () => {
    const w = mountEditor()
    for (const [title] of [['引用'], ['居中']] as const) {
      const btn = w.findAll('button').find((b) => b.attributes('title') === title)!
      await btn.trigger('click')
    }
    const calls = execSpy.mock.calls.map((c) => c[0])
    expect(calls).toContain('formatBlock')
    expect(calls).toContain('justifyCenter')
  })

  it('输入事件应对内容消毒并派发', async () => {
    const w = mountEditor()
    editorEl(w).innerHTML = '<script>alert(1)</script><p>text</p>'
    await editorEl(w).dispatchEvent(new Event('input'))
    await w.vm.$nextTick()
    expect(editorEl(w).innerHTML).not.toContain('script')
    expect(w.emitted('update:modelValue')?.[0]?.[0]).toContain('text')
  })

  it('外部 modelValue 变化应同步编辑器内容', async () => {
    const w = mountEditor()
    await w.setProps({ modelValue: '<p>new</p>' })
    await w.vm.$nextTick()
    expect(editorEl(w).innerHTML).toContain('new')
  })

  it('外部 modelValue 与编辑器内容相同时不重复写入', async () => {
    const w = mountEditor()
    await w.setProps({ modelValue: '<p>hello</p>' })
    await w.vm.$nextTick()
    expect(editorEl(w).innerHTML).toBe('<p>hello</p>')
  })

  it('手工编辑 HTML 输入框应同步回编辑器并派发', async () => {
    const w = mountEditor()
    const inputs = w.findAll('input')
    const htmlInput = inputs[inputs.length - 1] // 编辑器内容区下方的 HTML 输入框
    await htmlInput.setValue('<p>from html</p>')
    await w.vm.$nextTick()
    expect(editorEl(w).innerHTML).toContain('from html')
    expect(w.emitted('update:modelValue')?.[0]?.[0]).toContain('from html')
  })

  it('execCommand 不可用时走 Selection API 后备并告警', async () => {
    ;(document as unknown as { execCommand: unknown }).execCommand = undefined
    const w = mountEditor()
    const range = {
      surroundContents: vi.fn(),
    }
    const getSelection = vi.spyOn(window, 'getSelection' as never).mockReturnValue({
      rangeCount: 1,
      getRangeAt: () => range,
    } as never)
    const boldBtn = w.findAll('button').find((b) => b.text() === 'B')!
    await boldBtn.trigger('click')
    expect(console.warn).toHaveBeenCalled()
    expect(range.surroundContents).toHaveBeenCalled()
    getSelection.mockRestore()
  })

  it('surroundContents 跨节点异常时用 extractContents 回退', async () => {
    ;(document as unknown as { execCommand: unknown }).execCommand = undefined
    const w = mountEditor()
    const extracted = { nodeType: 3 }
    const range = {
      surroundContents: vi.fn().mockImplementation(() => { throw new Error('cross node') }),
      extractContents: vi.fn(() => extracted),
      insertNode: vi.fn(),
    }
    vi.spyOn(document, 'createElement').mockReturnValue({ appendChild: vi.fn(), nodeType: 1 } as never)
    vi.spyOn(window, 'getSelection' as never).mockReturnValue({
      rangeCount: 1,
      getRangeAt: () => range,
    } as never)
    const italicBtn = w.findAll('button').find((b) => b.text() === 'I')!
    await italicBtn.trigger('click')
    expect(range.surroundContents).toHaveBeenCalled()
    expect(range.extractContents).toHaveBeenCalled()
    expect(range.insertNode).toHaveBeenCalled()
  })

  it('无选区时后备分支应安全跳过', async () => {
    ;(document as unknown as { execCommand: unknown }).execCommand = undefined
    const w = mountEditor()
    vi.spyOn(window, 'getSelection' as never).mockReturnValue({ rangeCount: 0, getRangeAt: () => ({}) } as never)
    const uBtn = w.findAll('button').find((b) => b.text() === 'U')!
    await uBtn.trigger('click')
    expect(console.warn).toHaveBeenCalled()
  })

  it('文字颜色输入应执行 foreColor 命令', async () => {
    const w = mountEditor()
    const colorInput = w.find('input[type="color"]')
    await colorInput.setValue('#ff0000')
    expect(execSpy).toHaveBeenCalledWith('foreColor', false, '#ff0000')
  })
})
