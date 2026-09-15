/**
 * TemplateLibraryDialog 云端保存表单（v7-r2 L-3 修复）测试
 * 修复前: emit('save-as-cloud-template') 后立即清空表单，父级保存是异步的，
 *         失败（名称重复/超限/schema 非法/网络）后用户输入丢失。
 * 修复后: 以 cloudSaving true→false 边沿 + cloudTemplates 新增行判定成功，成功才清空。
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { defineComponent } from 'vue'
import TemplateLibraryDialog from './TemplateLibraryDialog.vue'
import { createGlobalConfig } from '@/test/mount-helper'
import type { PageBuilderTemplate } from '@/api/types'

vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))

vi.mock('../registry', () => ({
  pageTemplates: [{ name: '空白页', icon: null, blocks: () => [] }],
}))

/** 支持 v-model 的 ElInput stub（通用 stub 不回传 update:modelValue） */
const VModelInput = defineComponent({
  inheritAttrs: false,
  props: ['modelValue', 'size'],
  emits: ['update:modelValue'],
  template: `<input :value="modelValue" @input="$emit('update:modelValue', $event.target.value)" />`,
})

/** 声明 emits 避免 click 监听 fallthrough 与 $emit 双触发 */
const VModelButton = defineComponent({
  emits: ['click'],
  template: `<button @click="$emit('click')"><slot /></button>`,
})

const EXISTING: PageBuilderTemplate = { id: '1', name: '旧模板', schema: '{}' }
const SAVED: PageBuilderTemplate = { id: '2', name: '新模板', schema: '{}' }

const mountDialog = (cloudTemplates: PageBuilderTemplate[] = [EXISTING], cloudSaving = false) =>
  mount(TemplateLibraryDialog, {
    ...createGlobalConfig({ stubs: { ElInput: VModelInput, ElButton: VModelButton } }),
    props: {
      visible: true,
      blocks: [],
      userTemplates: [],
      cloudTemplates,
      cloudLoading: false,
      isMine: () => false,
      cloudSaving,
    },
  })

/** 输入顺序: [0]=本地模板名 [1]=云端名 [2]=云端描述 [3]=云端搜索词（ElTabs stub 渲染全部 pane） */
const fillCloudForm = async (w: ReturnType<typeof mount>, name: string, desc: string) => {
  await w.findAll('input')[1].setValue(name)
  await w.findAll('input')[2].setValue(desc)
}

const cloudValues = (w: ReturnType<typeof mount>) => {
  const inputs = w.findAll('input')
  return { name: inputs[1].element.value, desc: inputs[2].element.value }
}

const clickSaveCloud = async (w: ReturnType<typeof mount>) => {
  const btn = w.findAll('button').find((b) => b.text().includes('保存到云端'))
  expect(btn).toBeDefined()
  await btn!.trigger('click')
  await flushPromises()
}

describe('TemplateLibraryDialog 云端保存表单（L-3）', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('点击保存即 emit 完整 payload，且异步结果未知前不清空表单', async () => {
    const w = mountDialog()
    await fillCloudForm(w, '新模板', '首页布局')
    await clickSaveCloud(w)

    expect(w.emitted('save-as-cloud-template')).toEqual([[{ name: '新模板', description: '首页布局' }]])
    expect(cloudValues(w)).toEqual({ name: '新模板', desc: '首页布局' })
    w.unmount()
  })

  it('cloudSaving 结束且列表出现新模板（成功）→ 表单清空', async () => {
    const w = mountDialog()
    await fillCloudForm(w, '新模板', '首页布局')
    await clickSaveCloud(w)

    await w.setProps({ cloudSaving: true })
    await w.setProps({ cloudSaving: false, cloudTemplates: [SAVED, EXISTING] })
    await flushPromises()

    expect(cloudValues(w)).toEqual({ name: '', desc: '' })
    w.unmount()
  })

  it('cloudSaving 结束但列表无新增（失败）→ 表单保留，用户可改后重试', async () => {
    const w = mountDialog()
    await fillCloudForm(w, '重名模板', '描述')
    await clickSaveCloud(w)

    await w.setProps({ cloudSaving: true })
    // 父级保存失败: 不 unshift 新模板，仅复位 saving（错误 toast 由 useCloudTemplates 透出）
    await w.setProps({ cloudSaving: false })
    await flushPromises()

    expect(cloudValues(w)).toEqual({ name: '重名模板', desc: '描述' })
    w.unmount()
  })

  it('本地校验失败路径（父级不置 cloudSaving）→ 无 false 边沿，表单保留', async () => {
    const w = mountDialog()
    await fillCloudForm(w, '坏模板', '')
    await clickSaveCloud(w)

    // 父级本地校验拦截: cloudSaving 恒为 false，期间列表他动（如刷新）也不清空表单
    await w.setProps({ cloudTemplates: [EXISTING] })
    await flushPromises()

    expect(cloudValues(w)).toEqual({ name: '坏模板', desc: '' })
    w.unmount()
  })
})
