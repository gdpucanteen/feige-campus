/**
 * 低代码编辑器视图交互测试（阶段三）。
 * 钉住最小闭环：模板新建 → 页面树渲染 → 组件面板插入 → 草稿保存/加载/乐观锁。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { defineComponent, reactive } from 'vue'
import { createGlobalConfig } from '@/test/mount-helper'
import adminZh from '../../../../../../packages/i18n/src/locales/zh-CN/admin.json'

// 编辑器局部 EP 桩件（覆盖共享桩）：保真 value 绑定与类型化 change 事件，
// 与生产 el-input/el-select 的 `:model-value` + `@change` 事件语义一致。
// DOM 层仍渲染原生元素，使 data-test 钩子与 setValue/trigger 交互保持可用。
const editorEpStubs = {
  ElButton: defineComponent({
    emits: ['click'],
    template: '<button v-bind="$attrs" @click="$emit(\'click\', $event)"><slot /></button>',
  }),
  ElInput: defineComponent({
    inheritAttrs: false,
    props: { modelValue: { type: [String, Number], default: '' }, type: { type: String, default: 'text' } },
    emits: ['update:modelValue', 'change'],
    template: `
      <textarea
        v-if="type === 'textarea'"
        v-bind="$attrs"
        :value="modelValue"
        @input="$emit('update:modelValue', $event.target.value)"
        @change="$emit('change', $event.target.value)"
      />
      <input
        v-else
        v-bind="$attrs"
        :value="modelValue"
        @input="$emit('update:modelValue', $event.target.value)"
        @change="$emit('change', $event.target.value)"
      />`,
  }),
  ElSelect: defineComponent({
    props: { modelValue: { type: [String, Number], default: '' } },
    emits: ['update:modelValue', 'change'],
    template: `<select v-bind="$attrs" :value="modelValue" @change="$emit('update:modelValue', $event.target.value); $emit('change', $event.target.value)">
      <slot />
    </select>`,
  }),
  // 共享桩的 ElOption 是空 `<option />`（不渲染 attrs/slot）⇒ option.text() 恒为空串。
  // 批量样式用例要核对"键候选 + 支持数"的 label，故本地补一个透传 attrs 的桩；
  // 既有用例只数 option 个数，不受影响。
  ElOption: defineComponent({
    inheritAttrs: false,
    template: '<option v-bind="$attrs"><slot /></option>',
  }),
  ElInputNumber: defineComponent({
    inheritAttrs: false,
    props: { modelValue: { type: Number, default: 0 } },
    emits: ['update:modelValue', 'change'],
    template: `<input v-bind="$attrs" type="number" :value="modelValue" @change="$emit('update:modelValue', Number($event.target.value)); $emit('change', Number($event.target.value))" />`,
  }),
  // 页面设置面板的投放端开关：受控（:model-value + @change），桩把 checked 原样回传即可。
  ElCheckbox: defineComponent({
    inheritAttrs: false,
    props: { modelValue: { type: Boolean, default: false } },
    emits: ['update:modelValue', 'change'],
    template: `<label class="el-checkbox" v-bind="$attrs"><input type="checkbox" :checked="modelValue" @change="$emit('update:modelValue', $event.target.checked); $emit('change', $event.target.checked)" /><slot /></label>`,
  }),
  ElSwitch: defineComponent({
    inheritAttrs: false,
    props: { modelValue: { type: Boolean, default: false } },
    emits: ['update:modelValue', 'change'],
    template: `<input v-bind="$attrs" type="checkbox" :checked="modelValue" @change="$emit('update:modelValue', $event.target.checked); $emit('change', $event.target.checked)" />`,
  }),
  ElColorPicker: defineComponent({
    inheritAttrs: false,
    props: { modelValue: { type: String, default: '' } },
    emits: ['update:modelValue'],
    template: `<input v-bind="$attrs" type="color" :value="modelValue" @input="$emit('update:modelValue', $event.target.value)" />`,
  }),
  // 共享桩的 ElDialog 只渲染默认插槽；编辑器 JSON 导入对话框的按钮在 footer 插槽，这里补齐。
  ElDialog: defineComponent({
    inheritAttrs: false,
    props: { modelValue: { type: Boolean, default: false }, title: { type: String, default: '' } },
    emits: ['update:modelValue'],
    template: `<div v-if="modelValue" class="el-dialog" v-bind="$attrs"><slot /><slot name="footer" /></div>`,
  }),
}

// vue-i18n mock: 用真实 zh-CN 消息解析，保证中文断言不漂移。
// probe 模式（默认关）：t 一律返回 «键»、te 一律为真——用来观察「渲染出的是 i18n 键路径
// 还是注册表原文」，钉住 index.vue 里动态拼键（propFieldDescs/propItemDescs/actionFieldDescs）的拼接正确性。
const probe = vi.hoisted(() => ({ i18nProbeMode: false, teDenyPrefix: '' as string }))
function resolveKey(key: string): string {
  const parts = key.split('.')
  let val: unknown = adminZh
  for (const part of parts) {
    if (val && typeof val === 'object' && part in (val as Record<string, unknown>)) {
      val = (val as Record<string, unknown>)[part]
    } else {
      return key
    }
  }
  return typeof val === 'string' ? val : key
}

// 透传真实模块（保留 createI18n 等导出，供 vitest.setup 的测试 i18n 插件使用），只覆盖 useI18n。
vi.mock('vue-i18n', async (importOriginal) => ({
  ...(await importOriginal<typeof import('vue-i18n')>()),
  useI18n: () => ({
    t: (key: string, params?: Record<string, unknown>) => {
      if (probe.i18nProbeMode) return `«${key}»`
      // 与 te 保持一致：被 teDenyPrefix 判定为缺失的键，t 也返回裸键
      // （贴合 vue-i18n 真实行为——缺失键回退成键名本身，如此才能验证 issueMsg 的兜底分支）
      if (probe.teDenyPrefix && key.startsWith(probe.teDenyPrefix)) return key
      let resolved = resolveKey(key)
      if (params) {
        for (const [pk, pv] of Object.entries(params)) {
          resolved = resolved.split('{' + pk + '}').join(String(pv))
        }
      }
      return resolved
    },
    // te 用于注册表派生标签的「键存在性」判定（见 index.vue registryLabel / issueMsg）。
    // teDenyPrefix：把某前缀下的键强制判为「不存在」，用于覆盖键缺失时的兜底分支
    // （模拟前后端版本错开：服务端回传的 messageKey 客户端 bundle 里没有）。
    te: (key: string) => {
      if (probe.teDenyPrefix && key.startsWith(probe.teDenyPrefix)) return false
      return probe.i18nProbeMode ? true : resolveKey(key) !== key
    },
  }),
}))
import { instantiateTemplate } from '../../../../../../packages/api-contract/src/lowcode/templates'
import { CANVAS_READY_TIMEOUT_MS } from './fallback-canvas'
import { styleFieldKeys } from './panel'
import { resolveComponent } from '../../../../../../packages/api-contract/src/lowcode/component-registry'

/** 取登记组件的 manifest（样式覆盖面断言用）；未登记直接抛，别让测试拿着 undefined 空转。 */
function manifestOf(componentType: string) {
  const resolution = resolveComponent(componentType)
  if (resolution.status !== 'ok') throw new Error(`未登记组件 ${componentType}`)
  return resolution.manifest
}

const mocks = vi.hoisted(() => ({
  createPageDraft: vi.fn(),
  getPageDraft: vi.fn(),
  appendPageDraft: vi.fn(),
  releasePage: vi.fn(),
  listPages: vi.fn(),
  listPublishedAgreements: vi.fn(),
  getAdminMediaDownloadUrl: vi.fn(),
  getAdminMediaAuditUrl: vi.fn(),
  listPageRevisions: vi.fn(),
  getPageRevision: vi.fn(),
  listAdminMedia: vi.fn(),
  createMedia: vi.fn(),
  completeMediaUpload: vi.fn(),
  route: { query: {} as Record<string, unknown> },
  routeLeaveGuards: [] as Array<(...args: unknown[]) => unknown>,
  confirmBox: vi.fn(),
  promptBox: vi.fn(),
}))

vi.mock('../../api/admin', () => ({
  createPageDraft: (...args: unknown[]) => mocks.createPageDraft(...args),
  getPageDraft: (...args: unknown[]) => mocks.getPageDraft(...args),
  appendPageDraft: (...args: unknown[]) => mocks.appendPageDraft(...args),
  releasePage: (...args: unknown[]) => mocks.releasePage(...args),
  listPages: (...args: unknown[]) => mocks.listPages(...args),
  getAdminMediaDownloadUrl: (...args: unknown[]) => mocks.getAdminMediaDownloadUrl(...args),
  getAdminMediaAuditUrl: (...args: unknown[]) => mocks.getAdminMediaAuditUrl(...args),
  listPageRevisions: (...args: unknown[]) => mocks.listPageRevisions(...args),
  getPageRevision: (...args: unknown[]) => mocks.getPageRevision(...args),
  listAdminMedia: (...args: unknown[]) => mocks.listAdminMedia(...args),
  createMedia: (...args: unknown[]) => mocks.createMedia(...args),
  completeMediaUpload: (...args: unknown[]) => mocks.completeMediaUpload(...args),
}))

vi.mock('../../api/agreements', () => ({
  listPublishedAgreements: (...args: unknown[]) => mocks.listPublishedAgreements(...args),
}))

vi.mock('vue-router', () => ({
  useRoute: () => mocks.route,
  onBeforeRouteLeave: (guard: (...args: unknown[]) => unknown) => {
    mocks.routeLeaveGuards.push(guard)
  },
}))

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({
  ElMessage: mockElMessage,
  ElMessageBox: { confirm: mocks.confirmBox, prompt: mocks.promptBox },
}))

async function mountEditor() {
  const mod = await import('./index.vue')
  return mount(mod.default, createGlobalConfig({ stubs: editorEpStubs }))
}

beforeEach(() => {
  mocks.createPageDraft.mockReset()
  mocks.getPageDraft.mockReset()
  mocks.appendPageDraft.mockReset()
  mocks.releasePage.mockReset()
  mocks.listPages.mockReset()
  mocks.listPages.mockResolvedValue({ items: [] })
  mocks.listPublishedAgreements.mockReset()
  mocks.listPublishedAgreements.mockResolvedValue({ items: [
    { docKey: 'TRADING_RULES', title: '二手交易规则', version: 'v1', updatedAt: '2026-12-03T00:00:00Z' },
    { docKey: 'USER_AGREEMENT', title: '用户协议', version: 'v1', updatedAt: '2026-12-03T00:00:00Z' },
  ] })
  mocks.getAdminMediaDownloadUrl.mockReset()
  mocks.getAdminMediaDownloadUrl.mockResolvedValue({ mediaId: 'x', url: 'https://cdn.example/signed.png', expiresAt: '2026-10-07T00:00:00Z' })
  mocks.getAdminMediaAuditUrl.mockReset()
  mocks.getAdminMediaAuditUrl.mockResolvedValue({ mediaId: 'x', url: 'https://cdn.example/audit-signed.png', expiresAt: '2026-10-08T00:00:00Z', moderationState: 'PENDING' })
  mocks.listPageRevisions.mockReset()
  mocks.listPageRevisions.mockResolvedValue([])
  mocks.getPageRevision.mockReset()
  mocks.listAdminMedia.mockReset()
  mocks.listAdminMedia.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
  mocks.createMedia.mockReset()
  mocks.createMedia.mockResolvedValue({
    id: 'm-new', state: 'PENDING_UPLOAD', mimeType: 'image/png', sizeBytes: 3,
    uploadUrl: 'http://minio.test/put-here', uploadExpiresAt: '2026-10-08T00:00:00Z',
  })
  mocks.completeMediaUpload.mockReset()
  mocks.completeMediaUpload.mockResolvedValue({ id: 'm-new', state: 'SCANNING' })
  mocks.confirmBox.mockReset()
  mocks.confirmBox.mockResolvedValue('confirm')
  mocks.promptBox.mockReset()
  mocks.route = reactive({ query: {} as Record<string, unknown> })
  mocks.routeLeaveGuards.length = 0
  window.localStorage.clear()
})

describe('PageEditorV3', () => {
  it('未建页时展示固定模板选择，点击模板进入工作台', async () => {
    const wrapper = await mountEditor()
    expect(wrapper.find('[data-template="campus-home-v1"]').exists()).toBe(true)
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    expect(wrapper.find('.pe3__tree').exists()).toBe(true)
    expect(wrapper.text()).toContain('区域 · header-region')
    expect(wrapper.text()).toContain('home-banner')
    wrapper.unmount()
  })

  it('组件面板插入节点：默认骨架进入树并触发必填校验错误', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-component="badge"]').trigger('click')
    expect(wrapper.find('[data-node-id="badge"]').exists()).toBe(true)
    expect(wrapper.find('.pe3__issue--error').exists()).toBe(true)
    wrapper.unmount()
  })

  it('保存草稿：无校验错误时调用 createPageDraft 并回写未脏状态', async () => {
    mocks.createPageDraft.mockResolvedValue({ pageId: 'p1', revision: 1, version: 3, state: 'DRAFT' })
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-test="save-draft"]').trigger('click')
    await flushPromises()

    expect(mocks.createPageDraft).toHaveBeenCalledTimes(1)
    const body = mocks.createPageDraft.mock.calls[0][0] as { slug: string; name: string; schema: string }
    expect(body.slug).toBe('home')
    expect(body.name).toBe('校园首页')
    expect(JSON.parse(body.schema).schemaVersion).toBe('3.0')
    expect(mockElMessage.success).toHaveBeenCalled()
    expect(wrapper.find('.pe3__dirty').exists()).toBe(false)
    wrapper.unmount()
  })

  it('第一次保存后再次保存使用 appendPageDraft，并携带服务端 version 乐观锁', async () => {
    mocks.createPageDraft.mockResolvedValue({ pageId: 'p1', revision: 1, version: 3, state: 'DRAFT' })
    mocks.appendPageDraft.mockResolvedValue({ pageId: 'p1', revision: 2, version: 4, state: 'DRAFT' })
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-test="save-draft"]').trigger('click')
    await flushPromises()

    await wrapper.find('[data-test="page-title"]').setValue('校园首页（二次编辑）')
    await wrapper.find('[data-test="page-title"]').trigger('change')
    await wrapper.find('[data-test="save-draft"]').trigger('click')
    await flushPromises()

    expect(mocks.createPageDraft).toHaveBeenCalledTimes(1)
    expect(mocks.appendPageDraft).toHaveBeenCalledTimes(1)
    expect(mocks.appendPageDraft).toHaveBeenCalledWith('p1', {
      schema: expect.any(String),
      expectedVersion: 3,
    })
    expect(mockElMessage.success).toHaveBeenCalledTimes(2)
    expect(wrapper.find('.pe3__dirty').exists()).toBe(false)
    wrapper.unmount()
  })

  it('草稿回执缺模板头 version 时不发布：不得拿 revision 冒充 expectedVersion（P3-2）', async () => {
    // 契约 `PageDraft.required = [pageId, revision, state]`：version 可选。旧实现在此回退成
    // `draft.version ?? draft.revision`，把 revision（草稿修订号）当**模板头乐观锁**发给 PUBLISH
    // ⇒ 服务端按模板头版本 CAS 必然失败 ⇒ 谎报"已被他人修改"。本用例钉住"缺位即不发布"。
    mocks.createPageDraft.mockResolvedValue({ pageId: 'p1', revision: 1, state: 'DRAFT' })
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-test="save-publish"]').trigger('click')
    await flushPromises()

    expect(mocks.createPageDraft).toHaveBeenCalledTimes(1)
    expect(mocks.releasePage).not.toHaveBeenCalled()
    // 草稿确实已 append 成功：不能谎报"保存失败"让管理员重存（append-only，会多出一条修订）。
    expect(mockElMessage.warning).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('存在校验错误时草稿仍可保存；发布才阻断（失败可见）', async () => {
    mocks.createPageDraft.mockResolvedValue({ pageId: 'p1', revision: 1, version: 3, state: 'DRAFT' })
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-component="badge"]').trigger('click')
    await wrapper.find('[data-test="save-draft"]').trigger('click')
    await flushPromises()

    // 草稿是工作中间态：带校验错误也应能保存，否则运营无法保存半成品。
    expect(mocks.createPageDraft).toHaveBeenCalledTimes(1)
    expect(mockElMessage.success).toHaveBeenCalled()

    // 发布仍要求 schema 完整：错误可见，且不调用发布接口。
    await wrapper.find('[data-test="save-publish"]').trigger('click')
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('校验错误'))
    expect(mocks.releasePage).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('发布调用失败：错误可见，草稿保留（不再静默吞掉）', async () => {
    mocks.createPageDraft.mockResolvedValue({ pageId: 'p1', revision: 1, version: 3, state: 'DRAFT' })
    mocks.releasePage.mockRejectedValue(new Error('release failed'))
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-test="save-publish"]').trigger('click')
    await flushPromises()

    expect(mocks.createPageDraft).toHaveBeenCalledTimes(1)
    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('发布失败'))
    wrapper.unmount()
  })

  it('通过 pageId 加载服务器草稿，不被模板选择态覆盖', async () => {
    const schema = JSON.stringify(instantiateTemplate('campus-home-v1'))
    mocks.route.query = { pageId: 'p1' }
    mocks.getPageDraft.mockResolvedValue({
      pageId: 'p1',
      revision: 4,
      version: 7,
      state: 'DRAFT',
      schema,
    })

    const wrapper = await mountEditor()
    await flushPromises()

    expect(mocks.getPageDraft).toHaveBeenCalledWith('p1')
    expect(wrapper.find('.pe3__picker').exists()).toBe(false)
    expect(wrapper.find('[data-test="page-key"]').element).toHaveProperty('value', 'home')
    expect(wrapper.find('[data-test="page-title"]').element).toHaveProperty('value', '校园首页')
    expect(wrapper.find('[data-test="save-draft"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('保存 409 冲突：选择保留本地修改时不重读，本地内容与未保存标记原样', async () => {
    mocks.createPageDraft.mockResolvedValue({ pageId: 'p1', revision: 1, version: 3, state: 'DRAFT' })
    mocks.appendPageDraft.mockRejectedValue({ httpStatus: 409 })
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-test="save-draft"]').trigger('click')
    await flushPromises()

    await wrapper.find('[data-test="page-title"]').setValue('本地未合并标题')
    await wrapper.find('[data-test="page-title"]').trigger('change')
    mocks.confirmBox.mockRejectedValueOnce(new Error('cancel'))
    await wrapper.find('[data-test="save-draft"]').trigger('click')
    await flushPromises()

    expect(mocks.appendPageDraft).toHaveBeenCalledWith('p1', {
      schema: expect.any(String),
      expectedVersion: 3,
    })
    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('409'))
    expect(mocks.confirmBox).toHaveBeenCalled()
    expect(mocks.getPageDraft).not.toHaveBeenCalled()
    expect(wrapper.find('.pe3__dirty').exists()).toBe(true)
    expect(wrapper.find('[data-test="page-title"]').element).toHaveProperty('value', '本地未合并标题')
    wrapper.unmount()
  })

  it('保存 409 冲突：确认后一键重读服务端最新草稿', async () => {
    mocks.createPageDraft.mockResolvedValue({ pageId: 'p1', revision: 1, version: 3, state: 'DRAFT' })
    mocks.appendPageDraft.mockRejectedValue({ httpStatus: 409 })
    mocks.getPageDraft.mockResolvedValue({
      pageId: 'p1',
      revision: 2,
      version: 4,
      state: 'DRAFT',
      schema: JSON.stringify(instantiateTemplate('campus-home-v1')),
    })
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-test="save-draft"]').trigger('click')
    await flushPromises()

    await wrapper.find('[data-test="page-title"]').setValue('将被丢弃的本地标题')
    await wrapper.find('[data-test="page-title"]').trigger('change')
    await wrapper.find('[data-test="save-draft"]').trigger('click')
    await flushPromises()

    expect(mocks.getPageDraft).toHaveBeenCalledWith('p1')
    // 重读后回到服务端 head 内容，乐观锁推进到重读到的 version
    expect(wrapper.find('[data-test="page-title"]').element).toHaveProperty('value', '校园首页')
    expect(wrapper.find('.pe3__dirty').exists()).toBe(false)
    wrapper.unmount()
  })

  it('保存 409 冲突：确认重读前先留 conflict 备份，重读不再等于静默丢弃本地工作', async () => {
    mocks.createPageDraft.mockResolvedValue({ pageId: 'p1', revision: 1, version: 3, state: 'DRAFT' })
    mocks.appendPageDraft.mockRejectedValue({ httpStatus: 409 })
    mocks.getPageDraft.mockResolvedValue({
      pageId: 'p1',
      revision: 2,
      version: 4,
      state: 'DRAFT',
      schema: JSON.stringify(instantiateTemplate('campus-home-v1')),
    })
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-test="save-draft"]').trigger('click')
    await flushPromises()

    await wrapper.find('[data-test="page-title"]').setValue('冲突前的本地标题')
    await wrapper.find('[data-test="page-title"]').trigger('change')
    await wrapper.find('[data-test="save-draft"]').trigger('click')
    await flushPromises()

    const conflictKeys: string[] = []
    for (let index = 0; index < window.localStorage.length; index += 1) {
      const key = window.localStorage.key(index)
      if (key && key.startsWith('feige-lowcode-v3-conflict::p1::')) conflictKeys.push(key)
    }
    expect(conflictKeys).toHaveLength(1)
    const backup = JSON.parse(window.localStorage.getItem(conflictKeys[0]!)!) as { schema: string; pageKey: string }
    expect(backup.pageKey).toBe('home')
    expect(backup.schema).toContain('冲突前的本地标题')
    // 重读仍然生效：内容回到服务端 head
    expect(wrapper.find('[data-test="page-title"]').element).toHaveProperty('value', '校园首页')
    wrapper.unmount()
  })

  it('键盘：画布内 Tab/Shift+Tab 移节点，页面外 Tab 不劫持、工具栏 Tab 不抢焦点', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    // 从第一个节点开始，Tab 才有“下一个”可去；选中最后一个时应当放行浏览器移出画布。
    const nodes = wrapper.findAll('.pe3__node-row')
    await nodes[0].trigger('click')
    await flushPromises()

    const before = wrapper.find('.pe3__node-row.is-selected').attributes('data-node-id')
    // wrapper 未挂到 document，元素事件不会冒泡到 window；用 target 覆盖模拟“焦点在画布内”。
    const canvasTab = new KeyboardEvent('keydown', { key: 'Tab' })
    Object.defineProperty(canvasTab, 'target', { value: wrapper.find('.pe3__canvas').element })
    window.dispatchEvent(canvasTab)
    await flushPromises()
    const after = wrapper.find('.pe3__node-row.is-selected').attributes('data-node-id')
    expect(after).not.toBe(before)
    expect(wrapper.find(`[data-node-id="${after}"]`).attributes('role')).toBe('treeitem')
    expect(wrapper.find(`[data-node-id="${after}"]`).attributes('aria-selected')).toBe('true')
    expect(wrapper.find('[data-test="a11y-selection-announcer"]').text()).toContain(after ?? '')

    // 焦点不在画布/节点树（例如 page body）时，Tab 必须走原生焦点顺序，不能改选中。
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Tab' }))
    await flushPromises()
    expect(wrapper.find('.pe3__node-row.is-selected').attributes('data-node-id')).toBe(after)

    const save = wrapper.find('[data-test="save-draft"]')
    const toolbarTab = new KeyboardEvent('keydown', { key: 'Tab' })
    Object.defineProperty(toolbarTab, 'target', { value: save.element })
    window.dispatchEvent(toolbarTab)
    await flushPromises()
    expect(wrapper.find('.pe3__node-row.is-selected').attributes('data-node-id')).toBe(after)

    // 画布内部也有按钮（缩放/重载）：焦点在按钮上时 Tab 必须留给浏览器，不能被节点切换吃掉。
    const zoomTab = new KeyboardEvent('keydown', { key: 'Tab' })
    Object.defineProperty(zoomTab, 'target', { value: wrapper.find('[data-test="zoom-in"]').element })
    window.dispatchEvent(zoomTab)
    await flushPromises()
    expect(wrapper.find('.pe3__node-row.is-selected').attributes('data-node-id')).toBe(after)

    // 到最后一个节点后不再回卷到第一个：放行浏览器原生的“移出画布”，避免键盘陷阱。
    const rows = wrapper.findAll('.pe3__node-row')
    const last = rows[rows.length - 1]
    await last.trigger('click')
    await flushPromises()
    const lastId = last.attributes('data-node-id')
    const lastTab = new KeyboardEvent('keydown', { key: 'Tab' })
    Object.defineProperty(lastTab, 'target', { value: wrapper.find('.pe3__canvas').element })
    window.dispatchEvent(lastTab)
    await flushPromises()
    expect(wrapper.find('.pe3__node-row.is-selected').attributes('data-node-id')).toBe(lastId)
    wrapper.unmount()
  })

  it('快捷键：Ctrl+S 保存草稿，Ctrl+D 复制选中节点', async () => {
    mocks.createPageDraft.mockResolvedValue({ pageId: 'p1', revision: 1, version: 3, state: 'DRAFT' })
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-node-id="home-title"]').trigger('click')

    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'd', ctrlKey: true }))
    await flushPromises()
    expect(wrapper.find('[data-node-id="home-title-copy"]').exists()).toBe(true)

    window.dispatchEvent(new KeyboardEvent('keydown', { key: 's', ctrlKey: true }))
    await flushPromises()
    expect(mocks.createPageDraft).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('打开 H5 预览使用配置的公开路由，并携带会话 sourceId', async () => {
    const openSpy = vi.spyOn(window, 'open').mockReturnValue(null)
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-test="open-h5-preview"]').trigger('click')

    expect(openSpy).toHaveBeenCalledWith(
      expect.stringMatching(/^\/editor-preview-v3\?sourceId=editor-/),
      'feige-lowcode-v3-preview',
      expect.stringMatching(/^(?:[^,]*,)*noopener(?:,[^,]*)*$/),
    )
    // 回归守卫：features 串必须含 noopener。预览窗口承载的是小程序 H5 产物（可被学生侧
    // 输入影响渲染），而管理端令牌在同 origin 的 Web Storage 里；没有 noopener 时
    // window.opener 回到管理端页面，H5 侧脚本可读走令牌。
    expect(openSpy.mock.calls[0][2]).toContain('noopener')
    openSpy.mockRestore()
    wrapper.unmount()
  })

  it('页面树每个区域只渲染一行区域头（回归：遗留重复行）', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    const regions = wrapper.findAll('.pe3__region')
    expect(regions.length).toBeGreaterThan(0)
    expect(wrapper.findAll('.pe3__region-row')).toHaveLength(regions.length)
    wrapper.unmount()
  })

  it('JSON 编辑降级路径（looseObj 数组）：坏 JSON 拒绝、类型错误进校验面板、合法数组清错', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    // data-list.items 是 looseObj（无属性白名单），无结构化描述 → 走 JSON textarea
    await wrapper.find('[data-component="data-list"]').trigger('click')

    const textarea = () => wrapper.find('[data-test="prop-json-items"]')
    expect(textarea().exists()).toBe(true)
    // items 非必填：插入骨架无 items 键，textarea 初始为空串
    expect((textarea().element as HTMLTextAreaElement).value).toBe('')

    // 坏 JSON：拒绝写入，props 保持 []，字段级错误可见，且保留用户输入不被重置
    await textarea().setValue('{ broken')
    await textarea().trigger('change')
    expect(wrapper.find('[data-test="prop-json-items-error"]').exists()).toBe(true)
    expect((textarea().element as HTMLTextAreaElement).value).toBe('{ broken')

    // 合法 JSON 但类型不符：写入文档，由校验面板报“必须是数组”
    await textarea().setValue('"oops"')
    await textarea().trigger('change')
    expect(wrapper.find('[data-test="prop-json-items-error"]').exists()).toBe(false)
    expect(
      wrapper.findAll('.pe3__issue--error').map((issue) => issue.text())
        .some((text) => text.includes('items') && text.includes('数组')),
    ).toBe(true)

    // 合法数组：写入并消除校验错误
    await textarea().setValue('[{"custom":"x"}]')
    await textarea().trigger('change')
    expect((textarea().element as HTMLTextAreaElement).value).toContain('"custom": "x"')
    expect(wrapper.findAll('.pe3__issue--error')).toHaveLength(0)
    wrapper.unmount()
  })

  it('属性面板给文本字段提供语言键输入，技术字段不提供', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')

    await wrapper.find('[data-component="text"]').trigger('click')
    const i18nInput = wrapper.find('[data-test="prop-i18n-content"]')
    expect(i18nInput.exists()).toBe(true)
    await i18nInput.setValue('mini.settings.fontTitle')
    await i18nInput.trigger('change')
    expect((i18nInput.element as HTMLInputElement).value).toBe('mini.settings.fontTitle')

    // 技术字段（素材/颜色/动作 key）不显示语言键输入，避免把运维字段当文案配。
    await wrapper.find('[data-component="image"]').trigger('click')
    expect(wrapper.find('[data-test="prop-i18n-assetId"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="prop-i18n-fit"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('结构化数组编辑器：添加/填写/排序/删除（tabs.items）', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-component="tabs"]').trigger('click')

    // 结构化编辑器就位（不走 JSON textarea），初始为空；字段描述以悬浮提示透出
    expect(wrapper.find('[data-test="prop-array-items"]').exists()).toBe(true)
    expect(wrapper.find('[data-test="prop-json-items"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="prop-desc-items"]').attributes('title')).toBeTruthy()

    // 添加条目：条目 schema 无必填列，空对象合法；填空串时由 minLength 触发校验引导
    await wrapper.find('[data-test="prop-array-items-add"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test="prop-array-items-row-0"]').exists()).toBe(true)
    expect(wrapper.findAll('.pe3__issue--error')).toHaveLength(0)

    await wrapper.find('[data-test="prop-array-items-0-key"]').setValue('a')
    await wrapper.find('[data-test="prop-array-items-0-key"]').trigger('change')
    await wrapper.find('[data-test="prop-array-items-0-label"]').setValue('A')
    await wrapper.find('[data-test="prop-array-items-0-label"]').trigger('change')
    expect(wrapper.findAll('.pe3__issue--error')).toHaveLength(0)

    // 清空 key：违反 minLength(1)，校验面板报错引导
    await wrapper.find('[data-test="prop-array-items-0-key"]').setValue('')
    await wrapper.find('[data-test="prop-array-items-0-key"]').trigger('change')
    expect(
      wrapper.findAll('.pe3__issue--error').map((issue) => issue.text())
        .some((text) => text.includes('key')),
    ).toBe(true)
    await wrapper.find('[data-test="prop-array-items-0-key"]').setValue('a')
    await wrapper.find('[data-test="prop-array-items-0-key"]').trigger('change')
    expect(wrapper.findAll('.pe3__issue--error')).toHaveLength(0)

    // 第二条填写后上移，行序交换
    await wrapper.find('[data-test="prop-array-items-add"]').trigger('click')
    await wrapper.find('[data-test="prop-array-items-1-key"]').setValue('b')
    await wrapper.find('[data-test="prop-array-items-1-key"]').trigger('change')
    await wrapper.find('[data-test="prop-array-items-1-label"]').setValue('B')
    await wrapper.find('[data-test="prop-array-items-1-label"]').trigger('change')

    await wrapper.find('[data-test="prop-array-items-up-1"]').trigger('click')
    await flushPromises()
    expect((wrapper.find('[data-test="prop-array-items-0-key"]').element as HTMLInputElement).value).toBe('b')

    // 删除第一条，剩原第二条
    await wrapper.find('[data-test="prop-array-items-remove-0"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test="prop-array-items-row-1"]').exists()).toBe(false)
    expect((wrapper.find('[data-test="prop-array-items-0-key"]').element as HTMLInputElement).value).toBe('a')
    expect(wrapper.findAll('.pe3__issue--error')).toHaveLength(0)
    wrapper.unmount()
  })

  it('描述文本走 i18n 动态键（探针模式：属性/条目/动作字段三类键拼接正确）', async () => {
    // 探针模式下 te 恒真、t 返回 «键»——渲染出 «…» 才说明走了 i18n 键而不是注册表原文兜底；
    // 键路径写错会连兜底都绕不开（te 恒真），从而把拼错暴露成断言失败。
    probe.i18nProbeMode = true
    try {
      const wrapper = await mountEditor()
      await wrapper.find('[data-template="campus-home-v1"]').trigger('click')

      // ① 顶层属性说明：propFieldDescs.<组件>.<字段>
      await wrapper.find('[data-component="text"]').trigger('click')
      expect(wrapper.find('[data-test="prop-desc-content"]').attributes('title'))
        .toBe('«admin.v2.pageEditor.propFieldDescs.text.content»')

      // ② 数组条目子属性说明：propItemDescs.<组件>.<字段>.<子键>
      await wrapper.find('[data-component="tabs"]').trigger('click')
      await wrapper.find('[data-test="prop-array-items-add"]').trigger('click')
      await flushPromises()
      expect(wrapper.find('[data-test="prop-item-desc-items-key"]').attributes('title'))
        .toBe('«admin.v2.pageEditor.propItemDescs.tabs.items.key»')

      // ③ 动作字段说明：actionFieldDescs.<动作>.<字段>
      await wrapper.find('[data-test="action-create"]').trigger('click')
      expect(wrapper.find('[data-test="action-field-desc-pageKey"]').attributes('title'))
        .toBe('«admin.v2.pageEditor.actionFieldDescs.navigate.pageKey»')
      wrapper.unmount()
    } finally {
      probe.i18nProbeMode = false
    }
  })

  it('校验问题走 i18n 动态键（探针模式：validationMsgs 键前缀拼装正确）', async () => {
    probe.i18nProbeMode = true
    try {
      const wrapper = await mountEditor()
      await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
      await wrapper.find('[data-component="tabs"]').trigger('click')
      // items 填成字符串 → 通用 JSON Schema 校验报「必须是数组」，且该站点带插值参数
      await wrapper.find('[data-test="prop-array-items-add"]').trigger('click')
      await flushPromises()
      await wrapper.find('[data-test="prop-array-items-0-key"]').setValue('')
      await wrapper.find('[data-test="prop-array-items-0-key"]').trigger('change')

      const texts = wrapper.findAll('.pe3__issue--error').map((n) => n.text())
      // 渲染出 «键» 说明走了 i18n 键而不是把 message 原文硬渲染出来
      expect(texts.some((text) => text.includes('«admin.v2.pageEditor.validationMsgs.jsonSchemaMinLength»')))
        .toBe(true)
      wrapper.unmount()
    } finally {
      probe.i18nProbeMode = false
    }
  })

  it('校验问题按当前语言解析，且插值参数被替换（不留 {min} 裸占位）', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-component="tabs"]').trigger('click')
    await wrapper.find('[data-test="prop-array-items-add"]').trigger('click')
    await flushPromises()
    await wrapper.find('[data-test="prop-array-items-0-key"]').setValue('')
    await wrapper.find('[data-test="prop-array-items-0-key"]').trigger('change')

    const texts = wrapper.findAll('.pe3__issue--error').map((n) => n.text())
    const hit = texts.find((text) => text.includes('长度不得小于'))
    expect(hit).toBeTruthy()
    expect(hit).toContain('长度不得小于 1')
    expect(hit).not.toContain('{min}')
    wrapper.unmount()
  })

  it('messageKey 在当前语言缺失时回退源语言 message，不把裸键漏到界面', async () => {
    // 模拟版本错开：validationMsgs.* 全部判定为「键不存在」
    probe.teDenyPrefix = 'admin.v2.pageEditor.validationMsgs.'
    try {
      const wrapper = await mountEditor()
      await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
      await wrapper.find('[data-component="tabs"]').trigger('click')
      await wrapper.find('[data-test="prop-array-items-add"]').trigger('click')
      await flushPromises()
      await wrapper.find('[data-test="prop-array-items-0-key"]').setValue('')
      await wrapper.find('[data-test="prop-array-items-0-key"]').trigger('change')

      const texts = wrapper.findAll('.pe3__issue--error').map((n) => n.text())
      expect(texts.length).toBeGreaterThan(0)
      // 兜底后应渲染校验器给的原文；绝不能出现 validationMsgs.xxx 这种裸键
      expect(texts.some((text) => text.includes('长度不得小于'))).toBe(true)
      expect(texts.some((text) => text.includes('validationMsgs.'))).toBe(false)
      wrapper.unmount()
    } finally {
      probe.teDenyPrefix = ''
    }
  })

  it('保存成功后刷新“打开已有页面”草稿清单', async () => {
    mocks.createPageDraft.mockResolvedValue({ pageId: 'p1', revision: 1, version: 3, state: 'DRAFT' })
    const wrapper = await mountEditor()
    await flushPromises()
    expect(mocks.listPages).toHaveBeenCalledTimes(1)

    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-test="save-draft"]').trigger('click')
    await flushPromises()

    expect(mocks.listPages).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('“打开已有页面”下拉加载失败时明确提示，不静默清空（P3-3）', async () => {
    // 静默清空会让管理员把 403/网络失败读成"我一条草稿都没有"（失败零反馈，与 P3-2 同族）。
    mocks.listPages.mockRejectedValue(new Error('403'))
    const wrapper = await mountEditor()
    await flushPromises()

    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('草稿加载失败'))
    wrapper.unmount()
  })

  it('route.query.pageId 响应式变化：干净状态直接载入草稿', async () => {
    const wrapper = await mountEditor()
    await flushPromises()
    expect(mocks.getPageDraft).not.toHaveBeenCalled()

    mocks.getPageDraft.mockResolvedValue({
      pageId: 'p2', revision: 1, version: 1, state: 'DRAFT',
      schema: JSON.stringify(instantiateTemplate('campus-home-v1')),
    })
    mocks.route.query = { pageId: 'p2' }
    await flushPromises()

    expect(mocks.getPageDraft).toHaveBeenCalledWith('p2')
    expect(wrapper.find('[data-test="page-title"]').element).toHaveProperty('value', '校园首页')
    wrapper.unmount()
  })

  it('有未保存修改时切换 pageId 需确认：取消不载入，确认才载入', async () => {
    mocks.getPageDraft.mockResolvedValue({
      pageId: 'p2', revision: 1, version: 1, state: 'DRAFT',
      schema: JSON.stringify(instantiateTemplate('campus-home-v1')),
    })
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-test="page-title"]').setValue('未保存标题')
    await wrapper.find('[data-test="page-title"]').trigger('change')
    expect(wrapper.find('.pe3__dirty').exists()).toBe(true)

    mocks.confirmBox.mockRejectedValueOnce(new Error('cancel'))
    mocks.route.query = { pageId: 'p2' }
    await flushPromises()
    expect(mocks.confirmBox).toHaveBeenCalled()
    expect(mocks.getPageDraft).not.toHaveBeenCalled()

    mocks.route.query = { pageId: 'p3' }
    await flushPromises()
    expect(mocks.getPageDraft).toHaveBeenCalledWith('p3')
    wrapper.unmount()
  })

  it('应用内路由离开守卫：干净放行；未保存经确认决定', async () => {
    const wrapper = await mountEditor()
    await flushPromises()
    expect(mocks.routeLeaveGuards.length).toBeGreaterThan(0)
    const guard = mocks.routeLeaveGuards.at(-1)! as () => Promise<boolean>

    await expect(guard()).resolves.toBe(true)
    expect(mocks.confirmBox).not.toHaveBeenCalled()

    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-test="page-title"]').setValue('脏')
    await wrapper.find('[data-test="page-title"]').trigger('change')

    mocks.confirmBox.mockRejectedValueOnce(new Error('cancel'))
    await expect(guard()).resolves.toBe(false)
    await expect(guard()).resolves.toBe(true)
    wrapper.unmount()
  })

  it('外部拖入内容（无编辑器内部拖拽负载）被忽略，不再当作节点移动', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    const lastRegionRow = wrapper.findAll('.pe3__region-row').at(-1)!

    await lastRegionRow.trigger('drop', { dataTransfer: { getData: () => 'home-title' } })

    // home-title 仍留在第一个区域，未被外部拖入“移动”
    const homeTitleStillFirst = wrapper
      .findAll('.pe3__region')[0]
      .text()
      .includes('home-title')
    expect(homeTitleStillFirst).toBe(true)
    wrapper.unmount()
  })

  it('打开已有页面：确认取消时不加载草稿', async () => {
    mocks.listPages.mockResolvedValue({
      items: [{ id: 'p1', key: 'home', name: '校园首页', state: 'DRAFT' }],
    })
    const wrapper = await mountEditor()
    await flushPromises()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-test="page-title"]').setValue('脏')
    await wrapper.find('[data-test="page-title"]').trigger('change')

    mocks.confirmBox.mockRejectedValueOnce(new Error('cancel'))
    const select = wrapper.find('[data-test="open-existing"]')
    // el-select 语义：setValue 即触发一次 change（EP 选择即提交）；无值重置副作用
    await select.setValue('p1')
    await flushPromises()

    expect(mocks.confirmBox).toHaveBeenCalled()
    expect(mocks.getPageDraft).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('工作台内嵌画布 iframe 携带会话 sourceId 与嵌入标记', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    const frame = wrapper.find('[data-test="canvas-frame"]')
    expect(frame.exists()).toBe(true)
    const src = frame.attributes('src') ?? ''
    expect(src).toContain('/editor-preview-v3?sourceId=editor-')
    expect(src).toContain('embed=1')
    wrapper.unmount()
  })

  it('画布点击节点 → 编辑器选中该节点并切到其属性', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('.pe3__props').text()).not.toContain('home-banner')

    const src = wrapper.find('[data-test="canvas-frame"]').attributes('src') ?? ''
    const sourceId = new URL(src, window.location.origin).searchParams.get('sourceId') ?? ''
    window.dispatchEvent(new MessageEvent('message', { origin: window.location.origin, source: null,
      data: { type: 'lowcode-v3-tap', sourceId, nodeId: 'home-banner', regionId: 'banner-region' },
    }))
    await flushPromises()

    expect(wrapper.find('[data-node-id="home-banner"]').classes()).toContain('is-selected')
    expect(wrapper.find('.pe3__props').text()).toContain('home-banner')
    wrapper.unmount()
  })

  it('画布 Ctrl/Cmd/Shift 点选 → 加选而不是替换选区（AD-10）', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await flushPromises()
    const src = wrapper.find('[data-test="canvas-frame"]').attributes('src') ?? ''
    const sourceId = new URL(src, window.location.origin).searchParams.get('sourceId') ?? ''
    const tap = (nodeId: string, regionId: string, additive?: boolean) => {
      window.dispatchEvent(new MessageEvent('message', { origin: window.location.origin, source: null,
        data: { type: 'lowcode-v3-tap', sourceId, nodeId, regionId, ...(additive ? { additive: true } : {}) },
      }))
    }

    tap('home-banner', 'banner-region')
    await flushPromises()
    tap('home-title', 'header-region', true)
    await flushPromises()

    expect(wrapper.find('.pe3__node-row[data-node-id="home-banner"]').classes()).toContain('is-selected')
    expect(wrapper.find('.pe3__node-row[data-node-id="home-title"]').classes()).toContain('is-selected')

    // 不按键的普通点选仍替换选区：前一枚退出选中
    tap('home-banner', 'banner-region')
    await flushPromises()
    expect(wrapper.find('.pe3__node-row[data-node-id="home-banner"]').classes()).toContain('is-selected')
    expect(wrapper.find('.pe3__node-row[data-node-id="home-title"]').classes()).not.toContain('is-selected')
    wrapper.unmount()
  })

  it('画布缩放：按钮步进、上下限 50%~200%、点百分比重置（AD-11）', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await flushPromises()

    const stageZoom = () => wrapper.find('[data-test="canvas-stage"]').attributes('style') ?? ''
    const click = async (test: string) => { await wrapper.find(`[data-test="${test}"]`).trigger('click') }

    for (let i = 0; i < 20; i += 1) await click('zoom-in')
    expect(stageZoom()).toContain('--pe3-zoom: 2')
    await click('zoom-in')
    expect(stageZoom()).toContain('--pe3-zoom: 2')
    expect(wrapper.find('[data-test="zoom-reset"]').text()).toBe('200%')

    await click('zoom-reset')
    expect(stageZoom()).toContain('--pe3-zoom: 1')

    for (let i = 0; i < 20; i += 1) await click('zoom-out')
    expect(stageZoom()).toContain('--pe3-zoom: 0.5')
    expect(wrapper.find('[data-test="zoom-reset"]').text()).toBe('50%')
    wrapper.unmount()
  })

  it('帮助浮层与历史面板支持 Esc 关闭、点面板外关闭（AD-9）', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await flushPromises()

    await wrapper.find('[data-test="toggle-help"]').trigger('click')
    expect(wrapper.find('[data-test="shortcuts-help"]').exists()).toBe(true)
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }))
    await flushPromises()
    expect(wrapper.find('[data-test="shortcuts-help"]').exists()).toBe(false)

    await wrapper.find('[data-test="toggle-history"]').trigger('click')
    expect(wrapper.find('[data-test="history-panel"]').exists()).toBe(true)
    // 点面板内部不关闭
    await wrapper.find('[data-test="history-panel"]').trigger('pointerdown')
    expect(wrapper.find('[data-test="history-panel"]').exists()).toBe(true)
    // 点面板外（页面主体）关闭
    document.body.dispatchEvent(new Event('pointerdown', { bubbles: true }))
    await flushPromises()
    expect(wrapper.find('[data-test="history-panel"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('机型视口预设驱动画布实际宽度（桌面 1280 / 手机 390）（AD-4）', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await flushPromises()

    expect(wrapper.find('[data-test="canvas-frame"]').attributes('style') ?? '').toContain('width: 1280px')
    await wrapper.find('[data-test="canvas-device"]').setValue('mobile')
    await flushPromises()
    expect(wrapper.find('[data-test="canvas-frame"]').attributes('style') ?? '').toContain('width: 390px')
    wrapper.unmount()
  })

  it('P2-1：跨源 window 消息不得驱动画布（origin 校验）', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await flushPromises()
    const src = wrapper.find('[data-test="canvas-frame"]').attributes('src') ?? ''
    const sourceId = new URL(src, window.location.origin).searchParams.get('sourceId') ?? ''
    window.dispatchEvent(new MessageEvent('message', {
      origin: 'https://evil.example',
      source: null,
      data: { type: 'lowcode-v3-tap', sourceId, nodeId: 'home-banner', regionId: 'banner-region' },
    }))
    await flushPromises()
    expect(wrapper.find('[data-node-id="home-banner"]').classes()).not.toContain('is-selected')
    wrapper.unmount()
  })

  it('编辑器选中节点 → 预览弹窗收到 select 高亮消息（同源 origin）', async () => {
    const popup = { postMessage: vi.fn() }
    const openSpy = vi.spyOn(window, 'open').mockReturnValue(popup as unknown as Window)
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-test="open-h5-preview"]').trigger('click')
    await wrapper.find('[data-node-id="home-title"]').trigger('click')
    await flushPromises()

    const selectCalls = popup.postMessage.mock.calls.filter(
      ([payload]) => (payload as { type?: string }).type === 'lowcode-v3-select',
    )
    expect(selectCalls.length).toBeGreaterThan(0)
    const [payload, targetOrigin] = selectCalls.at(-1)!
    expect(payload).toMatchObject({
      type: 'lowcode-v3-select',
      sourceId: expect.stringContaining('editor-'),
      nodeId: 'home-title',
    })
    expect(targetOrigin).toBe(window.location.origin)
    openSpy.mockRestore()
    wrapper.unmount()
  })

  it('自动保存：编辑去抖写入 localStorage，保存成功后清除', async () => {
    vi.useFakeTimers()
    try {
      mocks.createPageDraft.mockResolvedValue({ pageId: 'p1', revision: 1, version: 3, state: 'DRAFT' })
      const wrapper = await mountEditor()
      await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
      await wrapper.find('[data-test="page-title"]').setValue('自动保存标题')
      await wrapper.find('[data-test="page-title"]').trigger('change')
      await vi.advanceTimersByTimeAsync(1200)

      // 备份按 pageKey 分槽写入（多标签编辑不同页不再互相覆盖），旧单键不再被新写入使用
      const slotKey = 'feige-lowcode-v3-autosave::home'
      const raw = window.localStorage.getItem(slotKey)
      expect(raw).toBeTruthy()
      expect(String((JSON.parse(raw!) as { schema: string }).schema)).toContain('自动保存标题')

      await wrapper.find('[data-test="save-draft"]').trigger('click')
      await flushPromises()
      await vi.advanceTimersByTimeAsync(1200)
      expect(window.localStorage.getItem(slotKey)).toBeNull()
      wrapper.unmount()
    } finally {
      vi.useRealTimers()
    }
  })

  it('挂载检测到本地草稿：可丢弃，也可恢复（置脏并续用服务端乐观锁）', async () => {
    const schema = JSON.stringify(instantiateTemplate('campus-home-v1'))
    const seed = () => window.localStorage.setItem('feige-lowcode-v3-autosave', JSON.stringify({
      schema, serverPageId: 'p7', serverVersion: 9, serverRevision: 4, savedAt: '2026-10-07T01:02:00.000Z',
    }))

    seed()
    const discarded = await mountEditor()
    await flushPromises()
    expect(discarded.find('[data-test="restore-banner"]').exists()).toBe(true)
    await discarded.find('[data-test="restore-discard"]').trigger('click')
    expect(discarded.find('[data-test="restore-banner"]').exists()).toBe(false)
    expect(window.localStorage.getItem('feige-lowcode-v3-autosave')).toBeNull()
    discarded.unmount()

    seed()
    mocks.appendPageDraft.mockResolvedValue({ pageId: 'p7', revision: 5, version: 10, state: 'DRAFT' })
    const restored = await mountEditor()
    await flushPromises()
    await restored.find('[data-test="restore-accept"]').trigger('click')
    await flushPromises()
    expect(restored.find('[data-test="page-title"]').element).toHaveProperty('value', '校园首页')
    expect(restored.find('.pe3__dirty').exists()).toBe(true)

    await restored.find('[data-test="save-draft"]').trigger('click')
    await flushPromises()
    expect(mocks.appendPageDraft).toHaveBeenCalledWith('p7', { schema: expect.any(String), expectedVersion: 9 })
    restored.unmount()
  })

  it('事件与动作：新建 navigate 动作并绑定 tap（表单按注册表派生）', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-component="button"]').trigger('click')

    // 插入的按钮未绑定事件：出现添加事件入口
    await wrapper.find('[data-test="event-add-name"]').setValue('tap')
    await wrapper.find('[data-test="event-add-submit"]').trigger('click')

    // 动作编辑器出现（新建+绑定模式），navigate 默认 internal-page
    expect(wrapper.find('[data-test="action-editor"]').exists()).toBe(true)
    await wrapper.find('[data-test="action-field-target"]').setValue('internal-page')
    await wrapper.find('[data-test="action-field-pageKey"]').setValue('activity-detail')
    await wrapper.find('[data-test="action-save"]').trigger('click')
    await flushPromises()

    expect(wrapper.find('[data-test="action-editor"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="event-row-tap"]').exists()).toBe(true)
    expect(wrapper.find('[data-test="event-target-tap"]').text()).toContain('页面跳转（navigate）')
    expect(wrapper.find('[data-test="action-row-navigate"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('规则中心导航可从可搜索文档列表选择指定协议并切回目录', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-test="action-create"]').trigger('click')
    const pageSelect = wrapper.find('[data-test="action-field-pageKey"]')
    expect(pageSelect.attributes()).toHaveProperty('filterable')
    expect(pageSelect.find('option[value="agreement"]').exists()).toBe(true)
    await pageSelect.setValue('agreement')
    await flushPromises()
    expect(mocks.listPublishedAgreements).toHaveBeenCalledWith(undefined, { skipCache: true })
    const documentSelect = wrapper.find('[data-test="action-agreement"]')
    expect(documentSelect.attributes()).toHaveProperty('filterable')
    expect(documentSelect.find('option[value="TRADING_RULES"]').attributes('label')).toBe('二手交易规则')
    await documentSelect.setValue('TRADING_RULES')
    expect(JSON.parse(String((wrapper.find('[data-test="action-params"]').element as HTMLTextAreaElement).value)))
      .toEqual({ docKey: { type: 'literal', value: 'TRADING_RULES' } })
    await documentSelect.setValue('')
    expect((wrapper.find('[data-test="action-params"]').element as HTMLTextAreaElement).value).toBe('{}')
    await documentSelect.setValue('TRADING_RULES')
    await wrapper.find('[data-test="action-save"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test="action-editor"]').exists()).toBe(false)
    expect(wrapper.findAll('.pe3__issue--error')).toHaveLength(0)
    await wrapper.findAll('[data-test^="action-edit-"]').at(-1)!.trigger('click')
    expect((wrapper.find('[data-test="action-agreement"]').element as HTMLSelectElement).value).toBe('TRADING_RULES')
    wrapper.unmount()
  })

  it('协议列表加载失败可重试，已有参数不因失败而丢失', async () => {
    mocks.listPublishedAgreements.mockRejectedValueOnce(new Error('network'))
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-test="action-create"]').trigger('click')
    await wrapper.find('[data-test="action-field-pageKey"]').setValue('agreement')
    await flushPromises()
    expect(wrapper.find('[data-test="action-agreement-error"]').exists()).toBe(true)
    await wrapper.find('[data-test="action-params"]').setValue('{"docKey":{"type":"literal","value":"TRADING_RULES"}}')
    await wrapper.find('[data-test="action-agreement-retry"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test="action-agreement"] option[value="TRADING_RULES"]').exists()).toBe(true)
    expect((wrapper.find('[data-test="action-agreement"]').element as HTMLSelectElement).value).toBe('TRADING_RULES')
    wrapper.unmount()
  })

  it('低代码协议选择器按游标加载，避免一次性拉全规则目录', async () => {
    mocks.listPublishedAgreements.mockResolvedValueOnce({ items: [
      { docKey: 'ARTICLE_A', title: '规则 A', version: 'v1', updatedAt: '2026-12-03T00:00:00Z' },
    ], nextCursor: 'ARTICLE_A', hasMore: true }).mockResolvedValueOnce({ items: [
      { docKey: 'ARTICLE_B', title: '规则 B', version: 'v1', updatedAt: '2026-12-03T00:00:00Z' },
    ], hasMore: false })
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-test="action-create"]').trigger('click')
    await wrapper.find('[data-test="action-field-pageKey"]').setValue('agreement')
    await flushPromises()
    expect(wrapper.find('[data-test="action-agreement"] option[value="ARTICLE_B"]').exists()).toBe(false)
    await wrapper.find('[data-test="action-agreement-more"]').trigger('click')
    await flushPromises()
    expect(mocks.listPublishedAgreements).toHaveBeenLastCalledWith('ARTICLE_A', { skipCache: true })
    expect(wrapper.find('[data-test="action-agreement"] option[value="ARTICLE_B"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('删除绑定了事件的节点：动作本体保留但提示孤儿动作，避免静默烂在动作面板（AD-2）', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-component="button"]').trigger('click')

    await wrapper.find('[data-test="event-add-name"]').setValue('tap')
    await wrapper.find('[data-test="event-add-submit"]').trigger('click')
    await wrapper.find('[data-test="action-field-target"]').setValue('internal-page')
    await wrapper.find('[data-test="action-field-pageKey"]').setValue('activity-detail')
    await wrapper.find('[data-test="action-save"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test="event-row-tap"]').exists()).toBe(true)

    mockElMessage.warning.mockClear()
    await wrapper.find('[data-test="toolbar-remove"]').trigger('click')
    await flushPromises()

    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('动作'))
    // 动作本体按设计保留（可能被其他事件续用），不是顺手删除
    expect(wrapper.find('[data-test="action-row-navigate"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('多选时 Ctrl+C 复制整批节点，不再只取主选中（AD-3）', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await flushPromises()

    const rows = wrapper.findAll('.pe3__node-row')
    expect(rows.length).toBeGreaterThan(1)
    await rows[0].trigger('click')
    await rows[1].trigger('click', { ctrlKey: true })

    mockElMessage.success.mockClear()
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'c', ctrlKey: true }))
    await flushPromises()
    expect(mockElMessage.success).toHaveBeenCalled()

    const beforePaste = wrapper.findAll('.pe3__node-row').length
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'v', ctrlKey: true }))
    await flushPromises()
    expect(wrapper.findAll('.pe3__node-row').length).toBe(beforePaste + 2)
    wrapper.unmount()
  })

  it('事件与动作：引用已有动作直接绑定，不新增动作', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-component="button"]').trigger('click')

    await wrapper.find('[data-test="event-add-name"]').setValue('tap')
    await wrapper.find('[data-test="event-add-mode"]').setValue('existing')
    await wrapper.find('[data-test="event-add-existing"]').setValue('share-home')
    await wrapper.find('[data-test="event-add-submit"]').trigger('click')
    await flushPromises()

    expect(wrapper.find('[data-test="event-row-tap"]').exists()).toBe(true)
    expect(wrapper.find('[data-test="event-target-tap"]').text()).toContain('share-home')
    expect(wrapper.find('[data-test="action-row-share"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('事件与动作：form-submit 字段映射结构化编辑（逐行填写→保存即对象；面板渲染受注册表驱动）', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-component="button"]').trigger('click')

    await wrapper.find('[data-test="event-add-name"]').setValue('tap')
    await wrapper.find('[data-test="event-add-submit"]').trigger('click')

    // 动作类型切到 form-submit：结构化字段映射编辑器出现（默认空映射，逐行填写替代手写 JSON）
    await wrapper.find('[data-test="action-type"]').setValue('form-submit')
    await flushPromises()
    expect(wrapper.find('[data-test="field-mapping-editor"]').exists()).toBe(true)

    await wrapper.find('[data-test="mapping-add"]').trigger('click')
    await wrapper.find('[data-test="mapping-param-0"]').setValue('pickupPoint')
    await wrapper.find('[data-test="mapping-field-0"]').setValue('errandPickupPoint')
    await wrapper.find('[data-test="action-save"]').trigger('click')
    await flushPromises()

    // 保存成功：编辑器关闭、动作已建立（行文本含「表单提交」）
    expect(wrapper.find('[data-test="action-editor"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('表单提交（form-submit')
    wrapper.unmount()
  })

  it('事件与动作：form-submit 字段映射租户上下文字段即时拒绝（早于发布暴露问题）', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-component="button"]').trigger('click')

    await wrapper.find('[data-test="event-add-name"]').setValue('tap')
    await wrapper.find('[data-test="event-add-submit"]').trigger('click')

    await wrapper.find('[data-test="action-type"]').setValue('form-submit')
    await flushPromises()
    await wrapper.find('[data-test="mapping-add"]').trigger('click')
    await wrapper.find('[data-test="mapping-param-0"]').setValue('schoolId')
    await flushPromises()
    expect(wrapper.find('[data-test="mapping-forbidden-0"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('schoolId 属于租户上下文字段')
    wrapper.unmount()
  })

  it('页面动作：独立新建、编辑 config、删除未引用动作', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')

    // 独立新建：navigate → internal-page → activity-detail
    await wrapper.find('[data-test="action-create"]').trigger('click')
    await wrapper.find('[data-test="action-field-pageKey"]').setValue('activity-detail')
    await wrapper.find('[data-test="action-save"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test="action-row-navigate"]').exists()).toBe(true)
    expect(wrapper.findAll('.pe3__issue--error')).toHaveLength(0)

    // 编辑已有动作（share）
    await wrapper.find('[data-test="action-edit-share-home"]').trigger('click')
    await wrapper.find('[data-test="action-field-title"]').setValue('新分享标题')
    await wrapper.find('[data-test="action-save"]').trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.pe3__issue--error')).toHaveLength(0)

    // 删除未引用动作：模板动作被引用删除被拦截，独立新建的可删
    await wrapper.find('[data-test="action-remove-go-activity"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test="action-row-go-activity"]').exists()).toBe(true)
    expect(mockElMessage.warning).toHaveBeenCalled()

    await wrapper.find('[data-test="action-remove-navigate"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test="action-row-navigate"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('素材 ID 预览：换取签名地址渲染缩略图，失败显示可读错误', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-node-id="home-banner"]').trigger('click')

    // 模板 slides 已有两条：预览第一条
    await wrapper.find('[data-test="asset-preview-0-assetId"]').trigger('click')
    await flushPromises()
    expect(mocks.getAdminMediaDownloadUrl).toHaveBeenCalledWith('asset_home_banner_1')
    expect(wrapper.find('[data-test="asset-thumb"]').attributes('src')).toBe('https://cdn.example/signed.png')

    // 失败路径：404 → 可读错误
    mocks.getAdminMediaDownloadUrl.mockRejectedValueOnce({ httpStatus: 404 })
    await wrapper.find('[data-test="asset-preview-1-assetId"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test="asset-preview-error"]').text()).toContain('素材不存在')
    wrapper.unmount()
  })

  it('审核模式：开启后预览走 audit-url，显示媒体审核态徽标（2026-10-08 产品拍板）', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-node-id="home-banner"]').trigger('click')

    // 开启审核模式（预览仍走 download-url，开关后走 audit-url）
    // ElSwitch 桩的根元素即 checkbox（attrs 落根），直接对元素 setValue 触发 change
    await wrapper.find('[data-test="asset-audit-switch-0-assetId"]').setValue(true)
    await wrapper.find('[data-test="asset-preview-0-assetId"]').trigger('click')
    await flushPromises()
    expect(mocks.getAdminMediaDownloadUrl).not.toHaveBeenCalledWith('asset_home_banner_1')
    expect(mocks.getAdminMediaAuditUrl).toHaveBeenCalledWith('asset_home_banner_1')
    expect(wrapper.find('[data-test="asset-thumb"]').attributes('src')).toBe('https://cdn.example/audit-signed.png')
    // 签发时刻的审核态随响应回显（待审媒体在审核语境下可见）
    expect(wrapper.find('[data-test="asset-audit-state-0-assetId"]').text()).toBe('PENDING')
    wrapper.unmount()
  })

  it('条件显隐：属性面板添加/应用/清除 visibleWhen，非法入参显示可读错误（2026-10-08 自定义闭环）', async () => {
    mocks.createPageDraft.mockResolvedValue({ pageId: 'p1', revision: 1, version: 1, state: 'DRAFT' })
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-node-id="home-title"]').trigger('click')

    // 无条件：显示添加按钮
    await wrapper.find('[data-test="visible-when-add"]').trigger('click')
    await wrapper.find('[data-test="visible-when-field"]').setValue('state')
    await wrapper.find('[data-test="visible-when-value"]').setValue('PUBLISHED')
    await wrapper.find('[data-test="visible-when-apply"]').trigger('click')

    // 非法入参：清空字段后应用 → 白名单错误可见（文档未被污染）
    await wrapper.find('[data-test="visible-when-field"]').setValue('')
    await wrapper.find('[data-test="visible-when-apply"]').trigger('click')
    expect(wrapper.find('[data-test="visible-when-error"]').text()).toContain('字段路径')

    // 恢复合法条件并保存 → schema 携带 visibleWhen
    await wrapper.find('[data-test="visible-when-field"]').setValue('state')
    await wrapper.find('[data-test="visible-when-apply"]').trigger('click')
    await wrapper.find('[data-test="save-draft"]').trigger('click')
    await flushPromises()
    const firstBody = mocks.createPageDraft.mock.calls.at(-1)![0] as { schema: string }
    const firstSchema = JSON.parse(firstBody.schema)
    const titleNode = firstSchema.regions[0].nodes.find((n: { id: string }) => n.id === 'home-title')
    expect(titleNode.visibleWhen).toEqual({ fieldPath: 'state', operator: 'eq', value: 'PUBLISHED' })

    // 清除 → 再保存（此时已走 append 追加修订）→ visibleWhen 归 null
    await wrapper.find('[data-test="visible-when-clear"]').trigger('click')
    await wrapper.find('[data-test="save-draft"]').trigger('click')
    await flushPromises()
    const secondBody = mocks.appendPageDraft.mock.calls.at(-1)![1] as { schema: string }
    const secondTitle = JSON.parse(secondBody.schema).regions[0].nodes.find((n: { id: string }) => n.id === 'home-title')
    expect(secondTitle.visibleWhen ?? null).toBeNull()
    wrapper.unmount()
  })

  it('数据绑定：模板绑定可见，编辑保存走逐节点覆盖，可解除后重建', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')

    // 模板自带 activity-list ← ds-activity-list
    expect(wrapper.find('[data-test="binding-row-activity-list"]').exists()).toBe(true)
    expect(wrapper.find('[data-test="binding-row-activity-list"]').text()).toContain('活动列表')

    // 编辑：改映射仍保存成功（from 白名单内）
    await wrapper.find('[data-test="binding-edit-activity-list"]').trigger('click')
    expect(wrapper.find('[data-test="binding-editor"]').exists()).toBe(true)
    expect(wrapper.find('[data-test="binding-from-0"]').element).toHaveProperty('value', 'items')
    await wrapper.find('[data-test="binding-to-0"]').setValue('props.items')
    await wrapper.find('[data-test="binding-save"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test="binding-editor"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="binding-row-activity-list"]').exists()).toBe(true)

    // 解除 → 重建（默认选中第一个可绑定组件）
    await wrapper.find('[data-test="binding-remove-activity-list"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test="binding-row-activity-list"]').exists()).toBe(false)

    await wrapper.find('[data-test="binding-create"]').trigger('click')
    // 重建时默认选中第一个可绑定节点；text 在 2026-11-09 已声明绑定能力，
    // 这里显式选回 activity-list，继续验证"解除后可按原目标重建"。
    await wrapper.find('[data-test="binding-node"]').setValue('activity-list')
    await wrapper.find('[data-test="binding-from-0"]').setValue('items')
    await wrapper.find('[data-test="binding-to-0"]').setValue('props.items')
    await wrapper.find('[data-test="binding-save"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test="binding-row-activity-list"]').exists()).toBe(true)
    expect(wrapper.findAll('.pe3__issue--error')).toHaveLength(0)
    wrapper.unmount()
  })

  it('数据绑定：空映射行被过滤后触发"至少一条映射"守卫，编辑器保持打开', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-test="binding-create"]').trigger('click')
    // 默认空行（from/to 均未选择）→ 保存时被过滤
    await wrapper.find('[data-test="binding-save"]').trigger('click')
    await flushPromises()

    expect(mockElMessage.warning).toHaveBeenCalledWith('至少需要一条字段映射')
    expect(wrapper.find('[data-test="binding-editor"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('保存点：每次保存留快照，载回旧版后续存为新修订并携带快照时的乐观锁', async () => {
    mocks.createPageDraft.mockResolvedValue({ pageId: 'p1', revision: 1, version: 3, state: 'DRAFT' })
    mocks.appendPageDraft.mockResolvedValue({ pageId: 'p1', revision: 2, version: 4, state: 'DRAFT' })
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-test="save-draft"]').trigger('click')
    await flushPromises()

    await wrapper.find('[data-test="page-title"]').setValue('第二版标题')
    await wrapper.find('[data-test="page-title"]').trigger('change')
    await wrapper.find('[data-test="save-draft"]').trigger('click')
    await flushPromises()

    expect(wrapper.find('[data-test="saved-point-1"]').exists()).toBe(true)
    expect(wrapper.find('[data-test="saved-point-2"]').exists()).toBe(true)

    // 载回 r1：标题还原、置脏
    await wrapper.find('[data-test="saved-point-load-1"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test="page-title"]').element).toHaveProperty('value', '校园首页')
    expect(wrapper.find('.pe3__dirty').exists()).toBe(true)

    // 再保存：append 携带快照时的 version=3（服务端 head 已前移时将按 409 提示重读）
    mocks.appendPageDraft.mockClear()
    mocks.appendPageDraft.mockResolvedValue({ pageId: 'p1', revision: 3, version: 5, state: 'DRAFT' })
    await wrapper.find('[data-test="save-draft"]').trigger('click')
    await flushPromises()
    expect(mocks.appendPageDraft).toHaveBeenCalledWith('p1', { schema: expect.any(String), expectedVersion: 3 })
    expect(wrapper.find('[data-test="saved-point-3"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('保存点：超过 10 条按页裁剪，保留最新', async () => {
    mocks.createPageDraft.mockResolvedValue({ pageId: 'p1', revision: 1, version: 3, state: 'DRAFT' })
    let nextRevision = 1
    mocks.appendPageDraft.mockImplementation(() => {
      nextRevision += 1
      return Promise.resolve({ pageId: 'p1', revision: nextRevision, version: nextRevision + 2, state: 'DRAFT' })
    })
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')

    for (let i = 0; i < 11; i += 1) {
      await wrapper.find('[data-test="page-title"]').setValue(`第 ${i} 版`)
      await wrapper.find('[data-test="page-title"]').trigger('change')
      await wrapper.find('[data-test="save-draft"]').trigger('click')
      await flushPromises()
    }

    const raw = window.localStorage.getItem('feige-lowcode-v3-saved-points')
    expect(raw).toBeTruthy()
    const all = JSON.parse(raw!) as Record<string, Array<{ revision: number }>>
    expect(all.p1).toHaveLength(10)
    expect(all.p1.at(-1)?.revision).toBe(11)
    expect(wrapper.find('[data-test="saved-point-1"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="saved-point-11"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('服务端修订：列表渲染、按修订载回置脏、再保存携带当前模板头乐观锁', async () => {
    mocks.route.query = { pageId: 'p1' }
    mocks.getPageDraft.mockResolvedValue({
      pageId: 'p1', revision: 2, version: 5, state: 'DRAFT',
      schema: JSON.stringify(instantiateTemplate('campus-home-v1')),
    })
    mocks.listPageRevisions.mockResolvedValue([
      { revision: 2, createdAt: '2026-10-07T02:00:00Z', createdBy: 'admin-1' },
      { revision: 1, createdAt: '2026-10-06T01:00:00Z', createdBy: 'admin-1' },
    ])
    mocks.getPageRevision.mockResolvedValue({
      pageId: 'p1', revision: 1, version: 5, state: 'DRAFT',
      schema: JSON.stringify(instantiateTemplate('campus-home-v1')),
    })
    mocks.appendPageDraft.mockResolvedValue({ pageId: 'p1', revision: 3, version: 6, state: 'DRAFT' })

    const wrapper = await mountEditor()
    await flushPromises()

    expect(wrapper.find('[data-test="server-revision-2"]').exists()).toBe(true)
    expect(wrapper.find('[data-test="server-revision-1"]').exists()).toBe(true)

    await wrapper.find('[data-test="server-revision-load-1"]').trigger('click')
    await flushPromises()
    expect(mocks.getPageRevision).toHaveBeenCalledWith('p1', 1)
    expect(wrapper.find('.pe3__dirty').exists()).toBe(true)

    await wrapper.find('[data-test="save-draft"]').trigger('click')
    await flushPromises()
    expect(mocks.appendPageDraft).toHaveBeenCalledWith('p1', { schema: expect.any(String), expectedVersion: 5 })
    wrapper.unmount()
  })

  it('服务端修订：列表载入失败显示可读提示，不阻塞编辑', async () => {
    mocks.route.query = { pageId: 'p1' }
    mocks.getPageDraft.mockResolvedValue({
      pageId: 'p1', revision: 1, version: 3, state: 'DRAFT',
      schema: JSON.stringify(instantiateTemplate('campus-home-v1')),
    })
    mocks.listPageRevisions.mockRejectedValue(new Error('network down'))

    const wrapper = await mountEditor()
    await flushPromises()

    expect(wrapper.find('[data-test="server-revisions-error"]').exists()).toBe(true)
    expect(wrapper.find('[data-test="page-title"]').element).toHaveProperty('value', '校园首页')
    wrapper.unmount()
  })

  it('素材库选择器：列表点选回填 assetId，游标加载更多，失败显示可读错误', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-node-id="home-banner"]').trigger('click')

    // 打开选择器：拉取素材库第一页
    mocks.listAdminMedia.mockResolvedValue({
      items: [
        { id: '0197aaaa-0000-7000-8000-000000000001', mimeType: 'image/png', sizeBytes: 1024, createdAt: '2026-10-07T01:00:00Z' },
        { id: '0197bbbb-0000-7000-8000-000000000002', mimeType: 'image/jpeg', sizeBytes: 2048, createdAt: '2026-10-06T01:00:00Z' },
      ],
      nextCursor: 'cursor-page-2',
      hasMore: true,
    })
    await wrapper.find('[data-test="asset-pick-0-assetId"]').trigger('click')
    await flushPromises()
    expect(mocks.listAdminMedia).toHaveBeenCalledWith({ limit: 20 })
    expect(wrapper.find('[data-test="asset-picker-0-assetId"]').exists()).toBe(true)

    // 点选回填 assetId 并收起
    await wrapper.find('[data-test="asset-option-0197aaaa-0000-7000-8000-000000000001"]').trigger('click')
    await flushPromises()
    expect((wrapper.find('[data-test="prop-array-slides-0-assetId"]').element as HTMLInputElement).value)
      .toBe('0197aaaa-0000-7000-8000-000000000001')
    expect(wrapper.find('[data-test="asset-picker-0-assetId"]').exists()).toBe(false)

    // 加载更多：重新打开（第一页仍 hasMore），携带游标拉第二页
    mocks.listAdminMedia.mockResolvedValueOnce({
      items: [
        { id: '0197aaaa-0000-7000-8000-000000000001', mimeType: 'image/png', sizeBytes: 1024, createdAt: '2026-10-07T01:00:00Z' },
        { id: '0197bbbb-0000-7000-8000-000000000002', mimeType: 'image/jpeg', sizeBytes: 2048, createdAt: '2026-10-06T01:00:00Z' },
      ],
      nextCursor: 'cursor-page-2',
      hasMore: true,
    })
    await wrapper.find('[data-test="asset-pick-0-assetId"]').trigger('click')
    mocks.listAdminMedia.mockResolvedValueOnce({
      items: [{ id: '0197cccc-0000-7000-8000-000000000003', mimeType: 'image/webp', sizeBytes: 512, createdAt: '2026-10-05T01:00:00Z' }],
      nextCursor: null,
      hasMore: false,
    })
    await wrapper.find('[data-test="asset-picker-more"]').trigger('click')
    await flushPromises()
    expect(mocks.listAdminMedia).toHaveBeenLastCalledWith({ cursor: 'cursor-page-2', limit: 20 })
    expect(wrapper.find('[data-test="asset-option-0197cccc-0000-7000-8000-000000000003"]').exists()).toBe(true)

    // 失败路径：可读错误、不阻塞
    mocks.listAdminMedia.mockRejectedValue(new Error('network down'))
    await wrapper.find('[data-test="asset-pick-1-assetId"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test="asset-picker-error"]').text()).toContain('素材库载入失败')
    wrapper.unmount()
  })

  it('素材选择器「加载更多」有重入守卫：请求在途时连点只发一次（P2 回归）', async () => {
    // 手写分页 + 纯追加（`[...picker.items, ...items]`）+ 无请求代次：在途期间再点会带**同一个 cursor**
    // 追加两遍同一页 ⇒ 列表出现重复项。按钮 disabled 要等本次渲染提交，连点/回车能穿过它。
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-node-id="home-banner"]').trigger('click')

    mocks.listAdminMedia.mockResolvedValueOnce({
      items: [{ id: '0197aaaa-0000-7000-8000-000000000001', mimeType: 'image/png', sizeBytes: 1024, createdAt: '2026-10-07T01:00:00Z' }],
      nextCursor: 'cursor-page-2',
      hasMore: true,
    })
    await wrapper.find('[data-test="asset-pick-0-assetId"]').trigger('click')
    await flushPromises()

    // 第二页请求**悬挂**（不 resolve），把 picker 钉在 loading=true 的"在途"态。
    let releaseSecond!: (value: unknown) => void
    mocks.listAdminMedia.mockImplementationOnce(() => new Promise((resolve) => { releaseSecond = resolve }))

    const callsBefore = mocks.listAdminMedia.mock.calls.length
    // 关键：**不 await** 三次派发。真实连点就是"Vue 还没提交 DOM 更新（disabled 尚未生效）时
    // 第二次 click 已经派发"；若逐次 await，disabled 先生效，缺陷永远被掩盖（本用例首版即栽在这里，
    // 变异验证时缺陷态仍全绿 ⇒ 不是护栏）。
    const moreBtn = wrapper.find('[data-test="asset-picker-more"]')
    void moreBtn.trigger('click')
    void moreBtn.trigger('click')
    void moreBtn.trigger('click')
    await flushPromises()
    // 守卫生效：三次点击只产生一次请求（否则同 cursor 会被追加三遍）
    expect(mocks.listAdminMedia.mock.calls.length).toBe(callsBefore + 1)

    releaseSecond({
      items: [{ id: '0197cccc-0000-7000-8000-000000000003', mimeType: 'image/webp', sizeBytes: 512, createdAt: '2026-10-05T01:00:00Z' }],
      nextCursor: null,
      hasMore: false,
    })
    await flushPromises()

    const optionKeys = wrapper.findAll('[data-test^="asset-option-"]').map((el) => el.attributes('data-test'))
    expect(optionKeys.filter((key) => key === 'asset-option-0197cccc-0000-7000-8000-000000000003')).toHaveLength(1)
    wrapper.unmount()
  })

  it('3.1 嵌套容器：面板插入容器、选中容器内插入子节点、拖拽进容器', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')

    // 面板插入容器（区域末尾）→ 自动选中
    await wrapper.find('[data-component="container"]').trigger('click')
    const containerRow = () => wrapper.find('[data-node-id="container"]')
    expect(containerRow().exists()).toBe(true)
    expect(containerRow().text()).toContain('容器')

    // 选中容器后，面板点击 text 默认插入该容器内
    await wrapper.find('[data-component="text"]').trigger('click')
    const rowIds = () => wrapper.findAll('.pe3__node-row').map((row) => row.attributes('data-node-id'))
    const containerIdx = rowIds().indexOf('container')
    expect(rowIds()[containerIdx + 1]).toBe('text')

    // 拖拽：badge 拖到容器行（jsdom rect 为 0，任意 clientY 命中下半部 = 追加进容器）
    await wrapper.find('[data-component="badge"]').trigger('dragstart')
    await containerRow().trigger('dragover', { clientY: 10 })
    await containerRow().trigger('drop')
    await flushPromises()
    expect(rowIds()).toContain('badge')
    // badge 应排在容器子树内（text 之后）；子行缩进深于容器行
    expect(rowIds().indexOf('badge')).toBeGreaterThan(containerIdx)
    const containerMargin = parseInt(containerRow().attributes('style')?.match(/margin-left: (\d+)px/)?.[1] ?? '0', 10)
    const textRow = wrapper.findAll('.pe3__node-row').find((row) => row.attributes('data-node-id') === 'text')!
    const textMargin = parseInt(textRow.attributes('style')?.match(/margin-left: (\d+)px/)?.[1] ?? '0', 10)
    expect(textMargin).toBeGreaterThan(containerMargin)

    // 仅剩属性引导错误（text/badge 必填文案为空）；容器结构与子节点无阻断
    const errorTexts = wrapper.findAll('.pe3__issue--error').map((issue) => issue.text())
    expect(errorTexts.length).toBeGreaterThan(0)
    expect(errorTexts.every((text) => text.includes('COMPONENT_PROPS_INVALID'))).toBe(true)

    // 层级面包屑（P1）：选中容器内子节点后，属性面板出现祖先链（区域 › 容器 › 子节点），
    // 点击容器环即跳选容器（嵌套场景的层级定位）
    const badgeRow = wrapper.findAll('.pe3__node-row').find((row) => row.attributes('data-node-id') === 'badge')!
    await badgeRow.trigger('click')
    await flushPromises()
    const breadcrumb = wrapper.find('[data-test="selected-breadcrumb"]')
    expect(breadcrumb.exists()).toBe(true)
    expect(breadcrumb.text()).toContain('区域 · header-region')
    // 祖先链的节点名走 componentNameOf()（i18n 出口），不再直渲注册表原文 componentType——
    // 后者在 en/ja/tw 下会漏语言（P3-1）。id 仍是原文，用于精确定位。
    expect(breadcrumb.text()).toContain('容器 · container')
    expect(breadcrumb.text()).toContain('标签 · badge')
    await wrapper.find('[data-test="breadcrumb-container"]').trigger('click')
    await flushPromises()
    expect(wrapper.vm.selectedNodeId).toBe('container')
    wrapper.unmount()
  })

  it('树内拖拽把容器移进自身子树：显式提示且结构原样（不再静默 no-op）', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    // 区域末尾插入一个容器（自动选中），再往容器里插一个 text 子节点
    await wrapper.find('[data-component="container"]').trigger('click')
    await wrapper.find('[data-component="text"]').trigger('click')
    await flushPromises()

    const rowIds = () => wrapper.findAll('.pe3__node-row').map((row) => row.attributes('data-node-id'))
    const before = rowIds()
    expect(before).toContain('container')
    expect(before).toContain('text')

    mockElMessage.warning.mockClear()
    // 容器行拖起，落在 text 行上半部 ⇒ 插入位置是 container 内 text 之前 = 自身子树
    await wrapper.find('.pe3__node-row[data-node-id="container"]').trigger('dragstart')
    await wrapper.find('.pe3__node-row[data-node-id="text"]').trigger('dragover', { clientY: 0 })
    await wrapper.find('.pe3__node-row[data-node-id="text"]').trigger('drop')
    await flushPromises()

    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('该目标位置不可用'))
    expect(rowIds()).toEqual(before)
    wrapper.unmount()
  })

  it('页面树叶子行渲染组件显示名而非注册表原文（P3-1：en/ja/tw 不漏语言）', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await flushPromises()

    const titleRow = wrapper.findAll('.pe3__node-row')
      .find((row) => row.attributes('data-node-id') === 'home-title')!
    expect(titleRow.text()).toContain('文本 · home-title')
    expect(titleRow.text()).not.toContain('text · home-title')
    wrapper.unmount()
  })

  it('画布拖排：move 消息 → 编辑器执行节点移动（树序更新）', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await flushPromises()

    // home-title（第 1 个节点）移入 banner-region 末尾
    const src = wrapper.find('[data-test="canvas-frame"]').attributes('src') ?? ''
    const sourceId = new URL(src, window.location.origin).searchParams.get('sourceId') ?? ''
    window.dispatchEvent(new MessageEvent('message', { origin: window.location.origin, source: null,
      data: { type: 'lowcode-v3-move', sourceId, nodeId: 'home-title', targetParentId: 'banner-region', beforeNodeId: null },
    }))
    await flushPromises()

    const bannerRegion = wrapper.findAll('.pe3__region')[1]
    expect(bannerRegion.text()).toContain('home-title')
    expect(wrapper.find('[data-node-id="home-title"]').classes()).toContain('is-selected')
    wrapper.unmount()
  })

  it('样式面板把"本组件不开放的协议键"显示成禁用行，而不是让控件凭空消失', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await flushPromises()
    await wrapper.find('[data-component="icon"]').trigger('click')
    await flushPromises()
    await wrapper.find('[data-node-id="icon"]').trigger('click')

    const lockedRows = wrapper.findAll('[data-test^="style-locked-"]')
    expect(lockedRows.length).toBeGreaterThan(0)
    const lockedKeys = lockedRows.map((row) => (row.attributes('data-test') ?? '').replace('style-locked-', ''))
    // icon 的尺寸走 props.size ⇒ width/fontSize 归到禁用侧；color/margin 是它自己开放的
    expect(lockedKeys).toContain('width')
    expect(lockedKeys).toContain('fontSize')
    expect(lockedKeys).not.toContain('color')
    expect(lockedKeys).not.toContain('margin')
    expect(lockedRows[0]!.find('input').attributes('disabled')).toBeDefined()

    // 可写侧没被污染：禁用的不是 .pe3__field，width 不会出现在可写控件里
    const openLabels = wrapper.findAll('.pe3__field label').map((label) => label.text())
    expect(openLabels).toContain('color')
    expect(openLabels).not.toContain('width')
    wrapper.unmount()
  })

  /**
   * 多选批量样式（applyStyleToSelection 的视图层闭环）。
   * 钉四件事：① 单选不出现、多选才出现；② 键候选按"支持数"标注；
   * ③ 一次写入全部支持项且播报带计数；④ 一步撤销整体回退（核心层单次提交）。
   */
  it('多选批量样式：单选不出现，多选一次写入全部支持项，一步撤销整体回退', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await flushPromises()

    // 单选：属性面板只针对主选中，没有批量入口
    await wrapper.find('[data-node-id="list-heading"]').trigger('click')
    expect(wrapper.find('[data-test="batch-style-key"]').exists()).toBe(false)

    // Ctrl 加选 activity-list ⇒ 批量面板出现，工具条计数同步
    await wrapper.find('[data-node-id="activity-list"]').trigger('click', { ctrlKey: true })
    expect(wrapper.find('[data-test="selection-count"]').text()).toContain('2')
    const keySelect = wrapper.find('[data-test="batch-style-key"]')
    expect(keySelect.exists()).toBe(true)

    // 键候选按支持数标注：fontSize 被两项都支持（text 与 data-list 都是全量白名单）
    const optionLabels = () => keySelect.findAll('option').map((option) => option.attributes('label'))
    expect(optionLabels()).toContain('fontSize（2/2）')

    // 写入 fontSize=48：两个节点一起生效，播报带"写入/跳过"计数
    await keySelect.setValue('fontSize')
    await wrapper.find('[data-test="batch-style-number"]').setValue('48')
    await wrapper.find('[data-test="batch-style-apply"]').trigger('click')
    expect(mockElMessage.success).toHaveBeenCalledWith(expect.stringContaining('写入 2 项'))
    expect(mockElMessage.success).toHaveBeenCalledWith(expect.stringContaining('跳过 0 项'))

    // 单选复核：两个节点的 fontSize 控件都读到 48
    const fontSizeRow = () => wrapper.findAll('.pe3__field')
      .find((field) => field.find('label').text() === 'fontSize')!
    for (const id of ['list-heading', 'activity-list']) {
      await wrapper.find(`[data-node-id="${id}"]`).trigger('click')
      expect(fontSizeRow().find('input').attributes('value')).toBe('48')
    }

    // 一步撤销：整组回退（list-heading 回模板的 32，activity-list 回未设置）
    await wrapper.find('[data-test="undo"]').trigger('click')
    await flushPromises()
    await wrapper.find('[data-node-id="list-heading"]').trigger('click')
    expect(fontSizeRow().find('input').attributes('value')).toBe('32')
    await wrapper.find('[data-node-id="activity-list"]').trigger('click')
    expect(fontSizeRow().find('input').attributes('value')).toBe('0')
    wrapper.unmount()
  })

  /**
   * 能力差异下的批量写入：manifest 未开放该样式项的节点被跳过，且跳过数如实播报——
   * 不能因为"大部分成功"就报成全部成功（运营据此判断哪些组件没吃到样式）。
   */
  it('多选批量样式：组件能力不支持该项时如实计入"跳过"，只写允许的节点', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await flushPromises()

    // 插入 icon（白名单：color/margin/opacity/left/top，不含 borderRadius）+ 加选 list-heading
    await wrapper.find('[data-component="icon"]').trigger('click')
    await flushPromises()
    await wrapper.find('[data-node-id="list-heading"]').trigger('click', { ctrlKey: true })

    const keySelect = wrapper.find('[data-test="batch-style-key"]')
    expect(keySelect.findAll('option').map((option) => option.attributes('label'))).toContain('borderRadius（1/2）')
    await keySelect.setValue('borderRadius')
    await wrapper.find('[data-test="batch-style-number"]').setValue('12')
    await wrapper.find('[data-test="batch-style-apply"]').trigger('click')

    expect(mockElMessage.success).toHaveBeenCalledWith(expect.stringContaining('写入 1 项'))
    expect(mockElMessage.success).toHaveBeenCalledWith(expect.stringContaining('跳过 1 项'))

    // icon 的圆角确实没被写进去：单选它时 borderRadius 落在禁用行（该组件本就不开放）
    await wrapper.find('[data-node-id="icon"]').trigger('click')
    expect(wrapper.find('[data-test="style-locked-borderRadius"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('拖入 iframe 画布：insert 消息按落点插入，区域目标与容器目标分别走两条寻址分支', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    const src = wrapper.find('[data-test="canvas-frame"]').attributes('src') ?? ''
    const sourceId = new URL(src, window.location.origin).searchParams.get('sourceId') ?? ''
    expect(sourceId).not.toBe('')

    // 先点选插入一个容器（既有路径），给"插进容器内部"这一分支一个真实落点
    await wrapper.find('[data-component="container"]').trigger('click')
    await flushPromises()

    window.dispatchEvent(new MessageEvent('message', { origin: window.location.origin, source: null,
      data: {
        type: 'lowcode-v3-insert', sourceId, componentType: 'badge', componentVersion: '1.0.0',
        targetParentId: 'banner-region', beforeNodeId: null,
      },
    }))
    await flushPromises()
    expect(wrapper.find('[data-node-id="badge"]').exists()).toBe(true)

    window.dispatchEvent(new MessageEvent('message', { origin: window.location.origin, source: null,
      data: {
        type: 'lowcode-v3-insert', sourceId, componentType: 'text', componentVersion: '1.0.0',
        targetParentId: 'container', beforeNodeId: null,
      },
    }))
    await flushPromises()
    const containerRow = wrapper.find('[data-node-id="container"]')
    const nestedRow = wrapper.find('[data-node-id="text"]')
    expect(nestedRow.exists()).toBe(true)
    // 缩进即深度：text 必须比容器更深，才算落进容器而不是插在它后面
    // （Vue 写的是 el.style.marginLeft，序列化进 attribute 是 kebab 的 margin-left，
    //  所以读元素内联样式而不是字符串匹配 attributes）
    const indent = (row: typeof containerRow): number =>
      Number.parseFloat(((row.element as HTMLElement).style?.marginLeft ?? '').replace('px', ''))
    expect(indent(nestedRow)).toBeGreaterThan(indent(containerRow))

    // 非本会话来源的 insert 不许动文档（sourceId 是绑定校验，不是装饰）
    const badgeCountBefore = wrapper.findAll('[data-node-id]').length
    window.dispatchEvent(new MessageEvent('message', { origin: window.location.origin, source: null,
      data: {
        type: 'lowcode-v3-insert', sourceId: `${sourceId}-other`, componentType: 'divider',
        componentVersion: '1.0.0', targetParentId: 'banner-region', beforeNodeId: null,
      },
    }))
    await flushPromises()
    expect(wrapper.findAll('[data-node-id]').length).toBe(badgeCountBefore)
    wrapper.unmount()
  })

  it('画布缩放：resize 消息 → style.width/height 落入文档并同步属性面板', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await flushPromises()

    const src = wrapper.find('[data-test="canvas-frame"]').attributes('src') ?? ''
    const sourceId = new URL(src, window.location.origin).searchParams.get('sourceId') ?? ''
    window.dispatchEvent(new MessageEvent('message', { origin: window.location.origin, source: null,
      data: { type: 'lowcode-v3-resize', sourceId, nodeId: 'home-banner', width: '640px', height: '280px' },
    }))
    await flushPromises()

    // 选区未跟随（缩放不改选中）；文档内样式已写入——通过样式面板可见
    await wrapper.find('[data-node-id="home-banner"]').trigger('click')
    const styleInputs = wrapper.findAll('.pe3__field input')
      .map((input) => ({ label: input.element.parentElement?.querySelector('label')?.textContent?.trim(), value: (input.element as HTMLInputElement).value }))
    const width = styleInputs.find((entry) => entry.label === 'width')
    const height = styleInputs.find((entry) => entry.label === 'height')
    expect(width?.value).toBe('640px')
    expect(height?.value).toBe('280px')
    wrapper.unmount()
  })

  it('3.2 自由坐标：absolute-move 消息 → style.left/top 落入文档并同步属性面板', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await flushPromises()

    const src = wrapper.find('[data-test="canvas-frame"]').attributes('src') ?? ''
    const sourceId = new URL(src, window.location.origin).searchParams.get('sourceId') ?? ''
    window.dispatchEvent(new MessageEvent('message', { origin: window.location.origin, source: null,
      data: { type: 'lowcode-v3-absolute-move', sourceId, nodeId: 'home-banner', left: '120px', top: '88px' },
    }))
    await flushPromises()

    await wrapper.find('[data-node-id="home-banner"]').trigger('click')
    const styleInputs = wrapper.findAll('.pe3__field input')
      .map((input) => ({ label: input.element.parentElement?.querySelector('label')?.textContent?.trim(), value: (input.element as HTMLInputElement).value }))
    expect(styleInputs.find((entry) => entry.label === 'left')?.value).toBe('120px')
    expect(styleInputs.find((entry) => entry.label === 'top')?.value).toBe('88px')
    wrapper.unmount()
  })

  it('素材上传：文件 → createMedia → 直传 PUT → complete，审核中提示可见', async () => {
    const putStub = vi.fn().mockResolvedValue({ ok: true, status: 200 })
    vi.stubGlobal('fetch', putStub)
    try {
      const wrapper = await mountEditor()
      await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
      await wrapper.find('[data-node-id="home-banner"]').trigger('click')

      // 打开选择器：上传按钮可见
      await wrapper.find('[data-test="asset-pick-0-assetId"]').trigger('click')
      const uploadButton = wrapper.find('[data-test="asset-upload-button"]')
      expect(uploadButton.exists()).toBe(true)

      // 模拟选择文件
      const file = new File([new Uint8Array([1, 2, 3])], 'smoke.png', { type: 'image/png' })
      const input = wrapper.find('[data-test="asset-upload-input"]')
      Object.defineProperty(input.element, 'files', { value: [file] })
      await input.trigger('change')
      // FileReader.onload 是宏任务，耗时随机器负载波动；等真实状态而不是固定睡 10ms
      await vi.waitFor(() => expect(mocks.createMedia).toHaveBeenCalledTimes(1))
      await flushPromises()

      // createMedia 携带哈希/尺寸/用途；直传 PUT 打到 MinIO 预签地址；complete 收尾
      const body = mocks.createMedia.mock.calls[0][0] as { fileName: string; mimeType: string; sizeBytes: number; checksumSha256: string; purpose: string }
      expect(body.fileName).toBe('smoke.png')
      expect(body.mimeType).toBe('image/png')
      expect(body.sizeBytes).toBe(3)
      expect(body.checksumSha256).toMatch(/^[0-9a-f]{64}$/)
      expect(body.purpose).toBe('CONTENT_IMAGE')
      expect(putStub).toHaveBeenCalledWith('http://minio.test/put-here', { method: 'PUT', body: file })
      expect(mocks.completeMediaUpload).toHaveBeenCalledWith('m-new')

      // 审核中提示可见，列表已刷新
      expect(wrapper.find('[data-test="asset-upload-message"]').text()).toContain('审核通过')
      expect(mocks.listAdminMedia).toHaveBeenCalledTimes(2)
      wrapper.unmount()
    } finally {
      vi.unstubAllGlobals()
    }
  })

  it('素材上传：失败路径显示可读错误', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-node-id="home-banner"]').trigger('click')
    await wrapper.find('[data-test="asset-pick-0-assetId"]').trigger('click')

    mocks.createMedia.mockRejectedValueOnce(new Error('配额超限'))
    const file = new File([new Uint8Array([9])], 'bad.png', { type: 'image/png' })
    const input = wrapper.find('[data-test="asset-upload-input"]')
    Object.defineProperty(input.element, 'files', { value: [file] })
    await input.trigger('change')
    // FileReader.onload 是宏任务，等错误提示出现而不是固定睡眠
    await vi.waitFor(() =>
      expect(wrapper.find('[data-test="asset-upload-message"]').text()).toContain('上传失败：配额超限'),
    )
    await flushPromises()
    wrapper.unmount()
  })

  it('保存并发布：先保存草稿，再复用正式发布接口指向该草稿 revision', async () => {
    mocks.createPageDraft.mockResolvedValue({ pageId: 'p1', revision: 1, version: 3, state: 'DRAFT' })
    mocks.releasePage.mockResolvedValue({ pageId: 'p1', revision: 1, state: 'PENDING' })
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-test="save-publish"]').trigger('click')
    await flushPromises()

    expect(mocks.createPageDraft).toHaveBeenCalledTimes(1)
    expect(mocks.releasePage).toHaveBeenCalledWith({
      pageId: 'p1',
      action: 'PUBLISH',
      targetVersion: 1,
      expectedVersion: 3,
    })
    expect(mockElMessage.success).toHaveBeenCalledWith(expect.stringContaining('发布已受理'))
    expect(mockElMessage.success).toHaveBeenCalledWith(expect.stringContaining('受理中'))
    wrapper.unmount()
  })

  it('组件面板搜索：按名称/类型过滤（大小写不敏感），清空恢复全量', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    const search = wrapper.find('[data-test="palette-search"]')
    const visibleItems = () => wrapper.findAll('.pe3__component-item').map((item) => item.attributes('data-component'))

    // 展示名命中：分组保留，仅剩命中的网格
    await search.setValue('网格')
    expect(wrapper.findAll('.pe3__panel-group')).toHaveLength(1)
    expect(visibleItems()).toEqual(['grid'])

    // 类型命中不区分大小写
    await search.setValue('DATA-LIST')
    expect(visibleItems()).toEqual(['data-list'])

    // 无命中给出空态提示
    await search.setValue('不存在的东西')
    expect(visibleItems()).toEqual([])
    expect(wrapper.find('[data-test="palette-empty"]').exists()).toBe(true)

    // 清空恢复全量 59 项（2026-11-11 实跑：52 + 钱包账本/邀请阶梯/反馈会话 3 + 帮助 FAQ 1 + 跑腿订单卡片 1 + 二手订单卡片 1 + 骑手入驻卡片 1）
    await search.setValue('')
    expect(wrapper.find('[data-test="palette-empty"]').exists()).toBe(false)
    expect(visibleItems()).toHaveLength(60)
    wrapper.unmount()
  })

  it('组件面板搜索后的插入动线保持可用', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-test="palette-search"]').setValue('标签')
    await wrapper.find('[data-component="badge"]').trigger('click')
    expect(wrapper.find('[data-node-id="badge"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('预览服务未连接：超时无回传消息自动切换内置画布，点选/复制走原有编辑链路', async () => {
    vi.useFakeTimers()
    try {
      const wrapper = await mountEditor()
      await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
      expect(wrapper.find('[data-test="canvas-frame"]').exists()).toBe(true)

      await vi.advanceTimersByTimeAsync(CANVAS_READY_TIMEOUT_MS + 100)
      expect(wrapper.find('[data-test="canvas-frame"]').exists()).toBe(false)
      expect(wrapper.find('[data-test="fallback-canvas"]').exists()).toBe(true)
      expect(wrapper.find('[data-test="canvas-mode-badge"]').exists()).toBe(true)
      expect(wrapper.find('[data-test="fallback-banner"]').text()).toContain('预览服务未连接')

      // 点选内置画布节点 → 右侧属性面板跟随（"属性没办法选中"的根因回归钉）
      await wrapper.find('[data-test="fallback-canvas"] [data-node-id="home-banner"]').trigger('click')
      expect(wrapper.find('.pe3__props').text()).toContain('home-banner')

      // 快捷复制/删除与文档核心同一写路径
      await wrapper.find('[data-test="fb-duplicate-home-banner"]').trigger('click')
      expect(wrapper.find('[data-node-id="home-banner-copy"]').exists()).toBe(true)
      await wrapper.find('[data-test="fb-remove-home-banner-copy"]').trigger('click')
      expect(wrapper.find('[data-node-id="home-banner-copy"]').exists()).toBe(false)

      // 横幅可关闭；关闭只是隐藏提示，不改变回退态
      await wrapper.find('[data-test="fallback-banner-dismiss"]').trigger('click')
      expect(wrapper.find('[data-test="fallback-banner"]').exists()).toBe(false)
      expect(wrapper.find('[data-test="fallback-canvas"]').exists()).toBe(true)
      wrapper.unmount()
    } finally {
      vi.useRealTimers()
    }
  })

  it('预览服务已连接：窗口期内收到画布回传消息则保持 iframe', async () => {
    vi.useFakeTimers()
    try {
      const wrapper = await mountEditor()
      await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
      const src = wrapper.find('[data-test="canvas-frame"]').attributes('src') ?? ''
      const sourceId = new URL(src, window.location.origin).searchParams.get('sourceId') ?? ''
      window.dispatchEvent(new MessageEvent('message', { origin: window.location.origin, source: null,
        data: { type: 'lowcode-v3-tap', sourceId, nodeId: 'home-banner', regionId: 'banner-region' },
      }))
      await vi.advanceTimersByTimeAsync(CANVAS_READY_TIMEOUT_MS + 100)

      expect(wrapper.find('[data-test="canvas-frame"]').exists()).toBe(true)
      expect(wrapper.find('[data-test="fallback-canvas"]').exists()).toBe(false)
      wrapper.unmount()
    } finally {
      vi.useRealTimers()
    }
  })

  it('重试连接：回切 iframe 并重新武装探测（预览仍不可达则再次回退并重出横幅）', async () => {
    vi.useFakeTimers()
    try {
      const wrapper = await mountEditor()
      await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
      await vi.advanceTimersByTimeAsync(CANVAS_READY_TIMEOUT_MS + 100)
      expect(wrapper.find('[data-test="fallback-canvas"]').exists()).toBe(true)

      await wrapper.find('[data-test="fallback-retry"]').trigger('click')
      expect(wrapper.find('[data-test="canvas-frame"]').exists()).toBe(true)
      expect(wrapper.find('[data-test="fallback-banner"]').exists()).toBe(false)

      await vi.advanceTimersByTimeAsync(CANVAS_READY_TIMEOUT_MS + 100)
      expect(wrapper.find('[data-test="fallback-canvas"]').exists()).toBe(true)
      expect(wrapper.find('[data-test="fallback-banner"]').exists()).toBe(true)
      wrapper.unmount()
    } finally {
      vi.useRealTimers()
    }
  })

  it('内置画布拖入：调色板拖拽负载经 drop-at 插入到落点容器', async () => {
    vi.useFakeTimers()
    try {
      const wrapper = await mountEditor()
      await wrapper.find('[data-template="campus-home-v1"]').trigger('click')

      // 先插入一个容器（supportsChildren → 画布内按容器渲染）并切到回退画布
      await wrapper.find('[data-component="container"]').trigger('click')
      await vi.advanceTimersByTimeAsync(CANVAS_READY_TIMEOUT_MS + 100)
      expect(wrapper.find('[data-test="fallback-canvas"]').exists()).toBe(true)

      // 调色板 badge 拖到容器节点下半部 = 追加进容器（jsdom 零尺寸矩形，clientY=10 命中下半）
      await wrapper.find('[data-component="badge"]').trigger('dragstart')
      await wrapper.find('[data-test="fallback-canvas"] [data-node-id="container"]').trigger('dragover', { clientY: 10 })
      await wrapper.find('[data-test="fallback-canvas"] [data-node-id="container"]').trigger('drop', { clientY: 10 })
      await flushPromises()

      expect(wrapper.find('[data-children-for="container"] [data-node-id="badge"]').exists()).toBe(true)
      wrapper.unmount()
    } finally {
      vi.useRealTimers()
    }
  })

  it('样式面板真渲染：divider 的 margin 出「数值 + 单位」两段控件（旧 11 键清单里它一个控件都没有）', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-component="divider"]').trigger('click')
    // 插入即带出树行 id；点树行选中，右侧属性面板才跟着出样式区
    await wrapper.find('[data-node-id="divider"]').trigger('click')

    const field = wrapper.find('.pe3__field[data-style-kind="length"]')
    expect(field.exists()).toBe(true)
    expect(field.find('label').text()).toBe('margin')
    // 单位下拉必须给满协议允许的三档（rpx/px/percent）。
    // 只数个数、不比 text：本套件里 Element Plus 是 stub，option.text() 恒为空串，
    // 拿它做等值比较既测不到真档位、又对模板变异不敏感（实测过：改掉一档它照样同一句红）。
    expect(field.findAll('option')).toHaveLength(3)

    // 同一节点上，注册表允许的其它样式键也都必须有控件（面板不许比协议窄）
    const renderedKeys = wrapper
      .findAll('.pe3__field[data-style-kind]')
      .map((entry) => entry.find('label').text())
    for (const key of styleFieldKeys(manifestOf('divider'))) {
      expect(renderedKeys, `divider.${key} 没有渲染控件`).toContain(key)
    }
    wrapper.unmount()
  })

  it('草稿 JSON 导入：非法 JSON 拒绝且对话框保留，合法草稿过 Schema 门禁载入文档', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-test="json-import"]').trigger('click')
    expect(wrapper.find('[data-test="json-import-dialog"]').exists()).toBe(true)

    // 非法 JSON：报错、对话框不关（用户可改后重试）
    await wrapper.find('[data-test="json-import-text"]').setValue('{ not json')
    await wrapper.find('[data-test="json-import-confirm"]').trigger('click')
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalled()
    expect(wrapper.find('[data-test="json-import-dialog"]').exists()).toBe(true)

    // 合法草稿：成功提示、对话框关闭（载入走 loadFromJson 的 Schema 校验门禁）
    const schema = JSON.stringify(instantiateTemplate('campus-home-v1'))
    await wrapper.find('[data-test="json-import-text"]').setValue(schema)
    await wrapper.find('[data-test="json-import-confirm"]').trigger('click')
    await flushPromises()
    expect(mockElMessage.success).toHaveBeenCalled()
    expect(wrapper.find('[data-test="json-import-dialog"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('校验问题定位：节点级错误渲染「定位」按钮，点击选中出错节点', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-component="badge"]').trigger('click')
    // 再插一个组件把选中态挪走，确保后面的断言确实由「定位」改变了选中
    await wrapper.find('[data-component="divider"]').trigger('click')
    await flushPromises()

    const locate = wrapper.find('[data-test="issue-locate-badge"]')
    expect(locate.exists()).toBe(true)
    expect(wrapper.find('[data-node-id="badge"]').classes()).not.toContain('is-selected')
    await locate.trigger('click')
    expect(wrapper.find('[data-node-id="badge"]').classes()).toContain('is-selected')
    wrapper.unmount()
  })

  it('编辑历史：点击较早一步回退文档（跳过的变更转重做栈）', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-component="badge"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-node-id="badge"]').exists()).toBe(true)

    await wrapper.find('[data-test="toggle-history"]').trigger('click')
    const steps = wrapper.findAll('[data-test^="history-step-"]')
    expect(steps.length).toBeGreaterThan(1)
    // 历史步骤标签由视图层按键解析：渲染的是文案，不是 historySteps.* 裸键
    // （倒序展示：最新一步在最前）
    const labels = wrapper.findAll('.pe3__history-label').map((el) => el.text())
    expect(labels[0]).toBe('插入 badge')
    expect(labels).toContain('从模板新建')
    expect(labels.some((l) => l.includes('historySteps'))).toBe(false)
    // 最后一步 = 最早状态（新建模板时，不含 badge）；点它应回退掉 badge
    await steps[steps.length - 1].trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-node-id="badge"]').exists()).toBe(false)
    wrapper.unmount()
  })
})

/**
 * 页面设置面板：页面级属性（主题/投放端）的编辑动线。
 * 主题候选必须来自契约注册表（编辑器与端侧同源）；投放端受控，"至少一个"由核心层守。
 */
describe('PageEditorV3 页面设置面板', () => {
  it('主题候选来自契约注册表，选择即写入并播报', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await flushPromises()

    // 面板与节点选中无关：建页后即渲染
    expect(wrapper.find('[data-test="page-settings"]').exists()).toBe(true)

    const themeSelect = wrapper.find('[data-test="page-settings-theme"]')
    const labels = () => themeSelect.findAll('option').map((option) => option.attributes('label'))
    // 首项是"不指定"，其余来自注册表（契约中文名经 i18n 渲染）。
    // 2026-12-01：不指定 = 跟随小程序皮肤（不是旧的"用默认主题/校园蓝"）。
    expect(labels()[0]).toBe('不指定（跟随小程序皮肤）')
    expect(labels()).toContain('校园蓝')
    expect(labels()).toContain('深海蓝')
    expect(labels()).toContain('跟随小程序皮肤')

    await themeSelect.setValue('theme-campus-ocean-v1')
    expect(mockElMessage.success).toHaveBeenCalledWith('已设置页面主题')
    wrapper.unmount()
  })

  /**
   * 下拉只有名字时，运营要凭记忆判断"深海蓝到底多深"。色板把契约 tokens 摊开，
   * 且键集与端侧解析同一组——色板显示什么，端侧就渲染什么。
   */
  it('选中主题后展示该主题的色板，键集与契约 token 名一致', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await flushPromises()

    // 2026-12-01 起模板默认「跟随小程序皮肤」，色板要靠显式选一套主题才出现。
    await wrapper.find('[data-test="page-settings-theme"]').setValue('theme-campus-default-v1')
    await flushPromises()
    expect(wrapper.find('[data-test="page-settings-theme-swatch"]').exists()).toBe(true)
    expect(wrapper.find('[data-test="theme-dot-primary"]').exists()).toBe(true)
    expect(wrapper.find('[data-test="theme-dot-background"]').exists()).toBe(true)
    // 正文色必须在色板上：深色主题的可读性取决于它与 background 的对比
    expect(wrapper.find('[data-test="theme-dot-text"]').exists()).toBe(true)
    // 显式选了配色，就不再显示"跟随皮肤"的说明
    expect(wrapper.find('[data-test="page-settings-theme-inherit"]').exists()).toBe(false)

    await wrapper.find('[data-test="page-settings-theme"]').setValue('theme-campus-ocean-v1')
    await flushPromises()
    const dots = wrapper.findAll('.pe3__theme-dot')
    expect(dots.length).toBeGreaterThanOrEqual(7)
    // 换到深海蓝：背景色块取到该主题的值（说明色板随选择实时更新）
    const bgDot = wrapper.find('[data-test="theme-dot-background"]').element as HTMLElement
    expect(bgDot.style.background).toBe('rgb(238, 244, 251)')
    wrapper.unmount()
  })

  /**
   * 「跟随小程序皮肤」没有 token 可摊开：必须换成一句人话说明，
   * 否则运营只看到下拉名字 + 空白，会以为"这主题没配好"。
   */
  it('选「跟随小程序皮肤」时不铺色板，改为说明它会跟着皮肤变', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await flushPromises()

    // 模板默认就是「跟随小程序皮肤」：新页一进来既没有色板、也不是"空主题"。
    const hint = () => wrapper.find('[data-test="page-settings-theme-inherit"]')
    expect(wrapper.find('[data-test="page-settings-theme-swatch"]').exists()).toBe(false)
    expect(hint().exists()).toBe(true)
    expect(hint().text()).toContain('跟随')

    await wrapper.find('[data-test="page-settings-theme"]').setValue('theme-inherit-skin')
    await flushPromises()
    expect(wrapper.findAll('.pe3__theme-dot')).toHaveLength(0)
    expect(hint().exists()).toBe(true)
    wrapper.unmount()
  })

  it('投放端受控：取消一个允许，取消最后一个被核心层拒绝并告警', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await flushPromises()

    const h5 = () => wrapper.find('[data-test="page-settings-target-h5"] input')
    const mini = () => wrapper.find('[data-test="page-settings-target-mini-program"] input')
    // 模板默认两端都投放
    expect(h5().attributes('checked')).toBeDefined()
    expect(mini().attributes('checked')).toBeDefined()

    await mini().setValue(false)
    expect(mockElMessage.success).toHaveBeenCalledWith(expect.stringContaining('已设置投放端'))

    // 取消最后一个：核心层按 schema 的 minItems=1 拒绝，视图告警（不静默吞掉）
    await h5().setValue(false)
    expect(mockElMessage.warning).toHaveBeenCalledWith('至少选择一个投放端')
    wrapper.unmount()
  })

  /**
   * 页面级外观三项。
   *
   * 关键语义是"清除 = 整块移除"：写 `{}` 或 `{style:'default'}` 都能存进草稿，
   * 但 navigation 缺必填 style 会过不了发布校验、share 缺 title 同理。
   * 运营点的是"默认/清除"，期望是回到没有这个配置的状态。
   */
  it('页面级外观：导航栏与分享写入 pageMeta，清除即整块移除', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await flushPromises()

    const vm = wrapper.vm as unknown as { page: { pageMeta: Record<string, unknown> } | null }
    // 默认导航栏：不渲染自定义配色字段
    expect(wrapper.find('[data-test="page-settings-navigation-title"]').exists()).toBe(false)

    await wrapper.find('[data-test="page-settings-navigation-style"]').setValue('custom')
    await flushPromises()
    expect(wrapper.find('[data-test="page-settings-navigation-title"]').exists()).toBe(true)
    expect(vm.page?.pageMeta.navigation).toEqual({ style: 'custom' })

    const navTitle = wrapper.find('[data-test="page-settings-navigation-title"]')
    await navTitle.setValue('校园首页')
    await navTitle.trigger('change')
    await flushPromises()
    expect((vm.page?.pageMeta.navigation as { title?: string }).title).toBe('校园首页')

    // 分享标题必填：填了才写 share
    const shareTitle = wrapper.find('[data-test="page-settings-share-title"]')
    await shareTitle.setValue('来肥哥校园看看')
    await shareTitle.trigger('change')
    await flushPromises()
    expect((vm.page?.pageMeta.share as { title: string }).title).toBe('来肥哥校园看看')

    // 清空分享标题 → 整块移除，而不是留一个缺 title 的对象
    await shareTitle.setValue('')
    await shareTitle.trigger('change')
    await flushPromises()
    expect('share' in (vm.page?.pageMeta ?? {})).toBe(false)

    // 切回默认导航栏 → 整块移除
    await wrapper.find('[data-test="page-settings-navigation-style"]').setValue('')
    await flushPromises()
    expect('navigation' in (vm.page?.pageMeta ?? {})).toBe(false)
    wrapper.unmount()
  })

  it('页面外壳语言键：标题/导航/分享三处可写，清空即删字段', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await flushPromises()

    const vm = wrapper.vm as unknown as { page: { pageMeta: Record<string, unknown> } | null }
    const titleKey = wrapper.find('[data-test="page-settings-title-i18n"]')
    expect(titleKey.exists()).toBe(true)
    await titleKey.setValue('mini.tpl.home.title')
    await titleKey.trigger('change')
    await flushPromises()
    expect(vm.page?.pageMeta.titleI18nKey).toBe('mini.tpl.home.title')

    await titleKey.setValue('')
    await titleKey.trigger('change')
    await flushPromises()
    expect('titleI18nKey' in (vm.page?.pageMeta ?? {})).toBe(false)

    await wrapper.find('[data-test="page-settings-navigation-style"]').setValue('custom')
    await flushPromises()
    const navKey = wrapper.find('[data-test="page-settings-navigation-title-i18n"]')
    expect(navKey.exists()).toBe(true)
    await navKey.setValue('mini.tpl.home.nav')
    await navKey.trigger('change')
    await flushPromises()
    expect((vm.page?.pageMeta.navigation as { titleI18nKey?: string }).titleI18nKey).toBe('mini.tpl.home.nav')

    const shareTitle = wrapper.find('[data-test="page-settings-share-title"]')
    await shareTitle.setValue('来肥哥校园看看')
    await shareTitle.trigger('change')
    await flushPromises()
    const shareTitleKey = wrapper.find('[data-test="page-settings-share-title-i18n"]')
    await shareTitleKey.setValue('mini.tpl.home.share')
    await shareTitleKey.trigger('change')
    await flushPromises()
    expect((vm.page?.pageMeta.share as { titleI18nKey?: string }).titleI18nKey).toBe('mini.tpl.home.share')
    wrapper.unmount()
  })

  it('页面背景色：写入后可清除，清除不残留字段', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await flushPromises()

    const vm = wrapper.vm as unknown as {
      page: { pageMeta: Record<string, unknown> } | null
      onPageBackgroundChange: (value: string) => void
    }
    // ColorPicker 是弹层控件（开面板→点色块），UI 路径已由属性面板的用例覆盖；
    // 这里直接驱动面板的同一个处理函数，断言"面板动作 → pageMeta"这一段契约。
    vm.onPageBackgroundChange('#14161c')
    await flushPromises()
    expect(vm.page?.pageMeta.pageBackground).toBe('#14161c')
    // 有值才渲染清除按钮
    expect(wrapper.find('[data-test="page-settings-background-clear"]').exists()).toBe(true)

    await wrapper.find('[data-test="page-settings-background-clear"]').trigger('click')
    await flushPromises()
    expect('pageBackground' in (vm.page?.pageMeta ?? {})).toBe(false)
    wrapper.unmount()
  })

  /**
   * 回归：颜色样式键一旦设置就永远删不掉。ColorPicker 清空输入 emit ''，
   * setStyle 必须把 '' 映射为 undefined（updateNodeStyle 落盘经 JSON.stringify 丢弃该键），
   * 而不是把空串写进 schema——空串过不了契约 COLOR_RE，发布才炸。
   */
  it('颜色样式键清空即删键：setStyle 传空串映射为 undefined，不残留空串', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-node-id="home-title"]').trigger('click')
    await flushPromises()

    const vm = wrapper.vm as unknown as {
      page: { regions: Array<{ nodes: Array<{ id: string; style: Record<string, unknown> }> }> } | null
      setStyle: (key: string, value: unknown) => void
    }
    const styleOfHomeTitle = () =>
      vm.page!.regions.flatMap((r) => r.nodes).find((n) => n.id === 'home-title')!.style

    vm.setStyle('backgroundColor', '#14161c')
    await flushPromises()
    expect(styleOfHomeTitle().backgroundColor).toBe('#14161c')

    // 清空（ColorPicker emit ''）→ 键删除：内存值回 undefined，序列化 JSON 不再含该键
    vm.setStyle('backgroundColor', '')
    await flushPromises()
    expect(styleOfHomeTitle().backgroundColor).toBeUndefined()
    expect(JSON.stringify(styleOfHomeTitle())).not.toContain('backgroundColor')
    wrapper.unmount()
  })

  it('颜色样式键清空即删键（ColorPicker UI 路径）：HEX 输入清空后 style 键从文档消失', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-node-id="home-title"]').trigger('click')
    await flushPromises()

    const vm = wrapper.vm as unknown as {
      page: { regions: Array<{ nodes: Array<{ id: string; style: Record<string, unknown> }> }> } | null
    }
    const styleOfHomeTitle = () =>
      vm.page!.regions.flatMap((r) => r.nodes).find((n) => n.id === 'home-title')!.style

    // 找到 backgroundColor 字段行的 ColorPicker HEX 直输框
    const colorField = wrapper
      .findAll('.pe3__field[data-style-kind="color"]')
      .find((field) => field.find('label').text() === 'backgroundColor')
    expect(colorField).toBeDefined()
    const hexInput = colorField!.find('[data-test="color-hex-input"]')
    expect(hexInput.exists()).toBe(true)

    // 设置一个颜色 → 文档样式键出现
    await hexInput.setValue('#14161c')
    await hexInput.trigger('change')
    await flushPromises()
    expect(styleOfHomeTitle().backgroundColor).toBe('#14161c')

    // 清空输入 → commitHex emit '' → setStyle 映射为删键
    await hexInput.setValue('')
    await hexInput.trigger('change')
    await flushPromises()
    expect(styleOfHomeTitle().backgroundColor).toBeUndefined()
    expect(JSON.stringify(styleOfHomeTitle())).not.toContain('backgroundColor')
    wrapper.unmount()
  })

  it('树行 ↑/↓ 在首位/末位置灰，避免点击后无声不动', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await flushPromises()

    const rows = wrapper.findAll('.pe3__node-row')
    expect(rows.length).toBeGreaterThan(1)
    const firstId = rows[0].attributes('data-node-id')!
    // 首位：↑ 置灰；同组还有下一个兄弟 ⇒ ↓ 仍可点
    expect(wrapper.find(`[data-test="tree-up-${firstId}"]`).attributes('disabled')).toBeDefined()
    expect(wrapper.find(`[data-test="tree-down-${firstId}"]`).attributes('disabled')).toBeUndefined()

    // 置灰只发生在边界行，不是整列全灰（否则等于把排序功能关掉）
    const ups = wrapper.findAll('[data-test^="tree-up-"]')
    const disabledUps = ups.filter((node) => node.attributes('disabled') !== undefined)
    expect(disabledUps.length).toBeGreaterThan(0)
    expect(disabledUps.length).toBeLessThan(ups.length)
    wrapper.unmount()
  })

  it('颜色字段非法 HEX 就地报错且不写库，改回合法值后错误消失', async () => {
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    await wrapper.find('[data-node-id="home-title"]').trigger('click')
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      page: { regions: Array<{ nodes: Array<{ id: string; style: Record<string, unknown> }> }> } | null
    }
    const styleOfHomeTitle = () =>
      vm.page!.regions.flatMap((r) => r.nodes).find((n) => n.id === 'home-title')!.style

    const colorField = wrapper
      .findAll('.pe3__field[data-style-kind="color"]')
      .find((field) => field.find('label').text() === 'backgroundColor')
    expect(colorField).toBeDefined()
    const hexInput = colorField!.find('[data-test="color-hex-input"]')

    // 非法输入（#GGGGGG）：不允许静默回滚——就地出红字，样式键不落库
    await hexInput.setValue('#GGGGGG')
    await hexInput.trigger('change')
    await flushPromises()
    const errorNode = wrapper.find('[data-test="color-hex-error"]')
    expect(errorNode.exists()).toBe(true)
    expect(errorNode.text().trim().length).toBeGreaterThan(0)
    expect(styleOfHomeTitle().backgroundColor).toBeUndefined()

    // 输入框保留用户原文，方便就地改
    expect((hexInput.element as HTMLInputElement).value).toBe('#GGGGGG')

    // 改成合法 6 位（可省略 #）后错误消失并写库
    await hexInput.setValue('14161c')
    await hexInput.trigger('change')
    await flushPromises()
    expect(wrapper.find('[data-test="color-hex-error"]').exists()).toBe(false)
    expect(styleOfHomeTitle().backgroundColor).toBe('#14161c')
    wrapper.unmount()
  })

  it('存为模板：prompt 命名后写入本机模板并渲染在「我的模板」分组', async () => {
    mocks.promptBox.mockResolvedValue({ value: '我的按钮模板' })
    const wrapper = await mountEditor()
    await wrapper.find('[data-template="campus-home-v1"]').trigger('click')
    // 未选中节点时按钮禁用（:disabled="!selectedNodeId"）：先选中一个树行
    await wrapper.find('[data-node-id="home-title"]').trigger('click')
    await wrapper.find('[data-test="toolbar-save-template"]').trigger('click')
    await flushPromises()

    expect(mocks.promptBox).toHaveBeenCalledTimes(1)
    const raw = window.localStorage.getItem('feige-lowcode-v3-user-templates')
    expect(raw).not.toBeNull()
    const stored = JSON.parse(raw!) as Array<{ name: string; componentType: string }>
    expect(stored[0]?.name).toBe('我的按钮模板')
    expect(stored[0]?.componentType).toBe('text')
    // 面板「我的模板」分组渲染新条目
    expect(wrapper.find('[data-test="panel-group-user-templates"]').exists()).toBe(true)
    expect(wrapper.find('[data-test="user-template-我的按钮模板"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('卸载时清理登记的预览补发延迟定时器，不在死通道上残留回调', async () => {
    const wrapper = await mountEditor()
    const vm = wrapper.vm as unknown as { reloadCanvas: () => void }
    const clearSpy = vi.spyOn(window, 'clearTimeout')
    // reloadCanvas 补发文档/选中：登记 3 个延迟定时器
    vm.reloadCanvas()
    wrapper.unmount()
    expect(clearSpy.mock.calls.length).toBeGreaterThanOrEqual(3)
    clearSpy.mockRestore()
  })
})
