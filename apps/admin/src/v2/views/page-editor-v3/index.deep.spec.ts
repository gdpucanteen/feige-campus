/**
 * 低代码编辑器视图深层补测（覆盖率棘轮第二轮）：
 *  - 键盘快捷键：Ctrl+Z 撤销复制节点、Ctrl+Shift+Z 重做；
 *  - Ctrl+A 全选节点（批量面板）；
 *  - 工具条缩放：放大 / 缩小 / 重置三键。
 * 不改变业务行为，只补未覆盖分支。
 */
import { reactive } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { defineComponent } from 'vue'
import { createGlobalConfig } from '@/test/mount-helper'
import adminZh from '../../../../../../packages/i18n/src/locales/zh-CN/admin.json'

const editorEpStubs = {
  ElButton: defineComponent({ emits: ['click'], template: '<button v-bind="$attrs" @click="$emit(\'click\', $event)"><slot /></button>' }),
  ElInput: defineComponent({
    inheritAttrs: false,
    props: { modelValue: { type: [String, Number], default: '' }, type: { type: String, default: 'text' } },
    emits: ['update:modelValue', 'change'],
    template: `
      <textarea v-if="type === 'textarea'" v-bind="$attrs" :value="modelValue" @input="$emit('update:modelValue', $event.target.value)" @change="$emit('change', $event.target.value)" />
      <input v-else v-bind="$attrs" :value="modelValue" @input="$emit('update:modelValue', $event.target.value)" @change="$emit('change', $event.target.value)" />`,
  }),
  ElSelect: defineComponent({ props: { modelValue: { type: [String, Number], default: '' } }, emits: ['update:modelValue', 'change'], template: `<select v-bind="$attrs" :value="modelValue" @change="$emit('update:modelValue', $event.target.value); $emit('change', $event.target.value)"><slot /></select>` }),
  ElOption: defineComponent({ inheritAttrs: false, template: '<option v-bind="$attrs"><slot /></option>' }),
  ElInputNumber: defineComponent({ inheritAttrs: false, props: { modelValue: { type: Number, default: 0 } }, emits: ['update:modelValue', 'change'], template: `<input v-bind="$attrs" type="number" :value="modelValue" @change="$emit('update:modelValue', Number($event.target.value)); $emit('change', Number($event.target.value))" />` }),
  ElCheckbox: defineComponent({ inheritAttrs: false, props: { modelValue: { type: Boolean, default: false } }, emits: ['update:modelValue', 'change'], template: `<label class="el-checkbox" v-bind="$attrs"><input type="checkbox" :checked="modelValue" @change="$emit('update:modelValue', $event.target.checked); $emit('change', $event.target.checked)" /><slot /></label>` }),
  ElSwitch: defineComponent({ inheritAttrs: false, props: { modelValue: { type: Boolean, default: false } }, emits: ['update:modelValue', 'change'], template: `<input v-bind="$attrs" type="checkbox" :checked="modelValue" @change="$emit('update:modelValue', $event.target.checked); $emit('change', $event.target.checked)" />` }),
  ElColorPicker: defineComponent({ inheritAttrs: false, props: { modelValue: { type: String, default: '' } }, emits: ['update:modelValue'], template: `<input v-bind="$attrs" type="color" :value="modelValue" @input="$emit('update:modelValue', $event.target.value)" />` }),
  ElDialog: defineComponent({ inheritAttrs: false, props: { modelValue: { type: Boolean, default: false }, title: { type: String, default: '' } }, emits: ['update:modelValue'], template: `<div v-if="modelValue" class="el-dialog" v-bind="$attrs"><slot /><slot name="footer" /></div>` }),
}

function resolveKey(key: string): string {
  const parts = key.split('.')
  let val: unknown = adminZh
  for (const part of parts) {
    if (val && typeof val === 'object' && part in (val as Record<string, unknown>)) val = (val as Record<string, unknown>)[part]
    else return key
  }
  return typeof val === 'string' ? val : key
}

vi.mock('vue-i18n', async (importOriginal) => ({
  ...(await importOriginal<typeof import('vue-i18n')>()),
  useI18n: () => ({
    te: () => true,
    t: (key: string, params?: Record<string, unknown>) => {
      let resolved = resolveKey(key)
      if (params) for (const [pk, pv] of Object.entries(params)) resolved = resolved.split('{' + pk + '}').join(String(pv))
      return resolved
    },
  }),
}))

const mocks = vi.hoisted(() => ({
  createPageDraft: vi.fn(), getPageDraft: vi.fn(), appendPageDraft: vi.fn(), releasePage: vi.fn(), listPages: vi.fn(),
  getAdminMediaDownloadUrl: vi.fn(), getAdminMediaAuditUrl: vi.fn(), listPageRevisions: vi.fn(), getPageRevision: vi.fn(),
  listAdminMedia: vi.fn(), createMedia: vi.fn(), completeMediaUpload: vi.fn(),
  route: { query: {} as Record<string, unknown> },
  routeLeaveGuards: [] as Array<(...args: unknown[]) => unknown>,
  confirmBox: vi.fn(),
}))

vi.mock('../../api/admin', () => ({
  createPageDraft: (...a: unknown[]) => mocks.createPageDraft(...a),
  getPageDraft: (...a: unknown[]) => mocks.getPageDraft(...a),
  appendPageDraft: (...a: unknown[]) => mocks.appendPageDraft(...a),
  releasePage: (...a: unknown[]) => mocks.releasePage(...a),
  listPages: (...a: unknown[]) => mocks.listPages(...a),
  getAdminMediaDownloadUrl: (...a: unknown[]) => mocks.getAdminMediaDownloadUrl(...a),
  getAdminMediaAuditUrl: (...a: unknown[]) => mocks.getAdminMediaAuditUrl(...a),
  listPageRevisions: (...a: unknown[]) => mocks.listPageRevisions(...a),
  getPageRevision: (...a: unknown[]) => mocks.getPageRevision(...a),
  listAdminMedia: (...a: unknown[]) => mocks.listAdminMedia(...a),
  createMedia: (...a: unknown[]) => mocks.createMedia(...a),
  completeMediaUpload: (...a: unknown[]) => mocks.completeMediaUpload(...a),
}))
vi.mock('vue-router', () => ({
  useRoute: () => mocks.route,
  onBeforeRouteLeave: (guard: (...args: unknown[]) => unknown) => { mocks.routeLeaveGuards.push(guard) },
}))
const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage, ElMessageBox: { confirm: mocks.confirmBox } }))

async function mountEditor() {
  const mod = await import('./index.vue')
  return mount(mod.default, createGlobalConfig({ stubs: editorEpStubs }))
}

beforeEach(() => {
  mocks.createPageDraft.mockReset()
  mocks.listPages.mockReset(); mocks.listPages.mockResolvedValue({ items: [] })
  mocks.getAdminMediaDownloadUrl.mockReset(); mocks.getAdminMediaDownloadUrl.mockResolvedValue({ mediaId: 'x', url: 'https://cdn.example/signed.png', expiresAt: '2026-10-07T00:00:00Z' })
  mocks.getAdminMediaAuditUrl.mockReset(); mocks.getAdminMediaAuditUrl.mockResolvedValue({ mediaId: 'x', url: 'https://cdn.example/audit.png', expiresAt: '2026-10-08T00:00:00Z', moderationState: 'PENDING' })
  mocks.listPageRevisions.mockReset(); mocks.listPageRevisions.mockResolvedValue([])
  mocks.getPageRevision.mockReset()
  mocks.listAdminMedia.mockReset(); mocks.listAdminMedia.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
  mocks.createMedia.mockReset(); mocks.createMedia.mockResolvedValue({ id: 'm-new', state: 'PENDING_UPLOAD', mimeType: 'image/png', sizeBytes: 3, uploadUrl: 'http://minio.test/put', uploadExpiresAt: '2026-10-08T00:00:00Z' })
  mocks.completeMediaUpload.mockReset(); mocks.completeMediaUpload.mockResolvedValue({ id: 'm-new', state: 'SCANNING' })
  mocks.confirmBox.mockReset(); mocks.confirmBox.mockResolvedValue('confirm')
  mocks.route = reactive({ query: {} as Record<string, unknown> })
  mocks.routeLeaveGuards.length = 0
  window.localStorage.clear()
})

describe('PageEditorV3 深层 · 快捷键与缩放', () => {
  it('Ctrl+Z 撤销复制节点，Ctrl+Shift+Z 重做', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-node-id="home-title"]').trigger('click')

    // Ctrl+D 复制
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'd', ctrlKey: true }))
    await flushPromises()
    expect(wrapper.find('[data-node-id="home-title-copy"]').exists()).toBe(true)

    // Ctrl+Z 撤销 → 复制节点消失
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'z', ctrlKey: true }))
    await flushPromises()
    expect(wrapper.find('[data-node-id="home-title-copy"]').exists()).toBe(false)

    // Ctrl+Shift+Z 重做 → 复制节点回来
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'z', ctrlKey: true, shiftKey: true }))
    await flushPromises()
    expect(wrapper.find('[data-node-id="home-title-copy"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('Ctrl+A 全选节点 → 多选计数与批量样式面板出现', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'a', ctrlKey: true }))
    await flushPromises()
    // 全选后多选态生效：工具条出现"已选 N 项"计数（N>1），属性面板出现批量样式区。
    // （旧断言 `exists() || text()).toContain('')` 恒真，且 [data-test="batch-toolbar"]
    //  这个钩子在组件里根本不存在——改为钉住真实渲染的多选 UI。）
    const countText = wrapper.find('[data-test="selection-count"]').text()
    expect(countText).toMatch(/已选 \d+ 项/)
    expect(Number(countText.match(/已选 (\d+) 项/)?.[1])).toBeGreaterThan(1)
    expect(wrapper.find('[data-test="batch-style-key"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('工具条缩放：+ / − / 100% 重置', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    const zoomIn = wrapper.find('[data-test="zoom-in"]')
    const zoomOut = wrapper.find('[data-test="zoom-out"]')
    const zoomReset = wrapper.find('[data-test="zoom-reset"]')
    expect(zoomIn.exists()).toBe(true)
    await zoomIn.trigger('click')
    await zoomIn.trigger('click')
    expect(zoomReset.text()).toContain('120%')
    await zoomOut.trigger('click')
    expect(zoomReset.text()).toContain('110%')
    await zoomReset.trigger('click')
    expect(zoomReset.text()).toContain('100%')
    wrapper.unmount()
  })
})
