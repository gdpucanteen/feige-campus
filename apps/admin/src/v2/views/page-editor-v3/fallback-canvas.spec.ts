/**
 * 内置回退画布测试：纯函数（样式映射/落点解析/预览文案）+ 画布组件（渲染/点选/拖放/增删事件）。
 * 钉住：结构可视化语义、与页面树同规则的落点解析、无拖拽负载时 drop 被忽略。
 */
import { describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'
import type { components } from '@api-schema'
import adminZh from '../../../../../../packages/i18n/src/locales/zh-CN/admin.json'
import FallbackCanvas from './FallbackCanvas.vue'
import {
  fallbackAssetId,
  fallbackDisplayName,
  fallbackHasChildren,
  fallbackPreviewText,
  fallbackStyleToCss,
  resolveFallbackDropTarget,
} from './fallback-canvas'

// vue-i18n mock：与 index.spec 同款——用真实 zh-CN 消息解析，保证中文断言不漂移。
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
      let resolved = resolveKey(key)
      if (params) {
        for (const [pk, pv] of Object.entries(params)) {
          resolved = resolved.split('{' + pk + '}').join(String(pv))
        }
      }
      return resolved
    },
    te: (key: string) => resolveKey(key) !== key,
  }),
}))

type LowcodeComponentNode = components['schemas']['LowcodeComponentNode']

function nodeOf(plain: Record<string, unknown>): LowcodeComponentNode {
  return plain as unknown as LowcodeComponentNode
}

describe('fallbackStyleToCss', () => {
  it('数值按 px、{value,unit} 按单位直出、颜色与边框组合映射', () => {
    const css = fallbackStyleToCss({
      width: 200,
      height: '80px',
      padding: { value: 12, unit: 'rpx' },
      margin: { value: 50, unit: 'percent' },
      backgroundColor: '#f5f6fa',
      color: '#303133',
      borderWidth: 2,
      borderColor: '#ebeef5',
      borderRadius: 8,
      fontSize: 14,
      fontWeight: '600',
      textAlign: 'center',
      opacity: 0.8,
      overflow: 'hidden',
    })
    expect(css).toMatchObject({
      width: '200px', height: '80px', padding: '12rpx', margin: '50%',
      background: '#f5f6fa', color: '#303133', border: '2px solid #ebeef5',
      'border-radius': '8px', 'font-size': '14px', 'font-weight': '600',
      'text-align': 'center', opacity: '0.8', overflow: 'hidden',
    })
  })

  it('left/top 出现即注入 position:absolute（与运行时归一化同语义）', () => {
    const both = fallbackStyleToCss({ left: '120px', top: 88 })
    expect(both).toMatchObject({ left: '120px', top: '88px', position: 'absolute' })
    expect(fallbackStyleToCss({ width: 100 }).position).toBeUndefined()
  })

  it('borderWidth 无配套 borderColor 时不产生半成品边框；非法输入返回空对象', () => {
    expect(fallbackStyleToCss({ borderWidth: 2 })).toEqual({})
    expect(fallbackStyleToCss(null)).toEqual({})
    expect(fallbackStyleToCss('nope')).toEqual({})
  })
})

describe('fallback 预览文案与容器判定', () => {
  it('text/rich-text/button/badge 取主字段；rich-text 只取首行', () => {
    expect(fallbackPreviewText(nodeOf({ id: 't', componentType: 'text', props: { content: '正文' } }))).toBe('正文')
    expect(fallbackPreviewText(nodeOf({ id: 'b', componentType: 'button', props: { label: '点我' } }))).toBe('点我')
    expect(fallbackPreviewText(nodeOf({ id: 'r', componentType: 'rich-text', props: { markdown: '# 标题\n正文' } }))).toBe('# 标题')
    expect(fallbackPreviewText(nodeOf({ id: 'i', componentType: 'image', props: { asset: { assetId: 'a1' } } }))).toBe('')
  })

  it('image 取 asset.assetId；容器判定看 nodes 或注册表 supportsChildren', () => {
    expect(fallbackAssetId(nodeOf({ id: 'i', componentType: 'image', props: { asset: { assetId: 'asset_9' } } }))).toBe('asset_9')
    expect(fallbackHasChildren(nodeOf({ id: 's', componentType: 'stack', props: {} }))).toBe(true)
    expect(fallbackHasChildren(nodeOf({ id: 'x', componentType: 'text', props: {} }))).toBe(false)
    expect(fallbackHasChildren(nodeOf({ id: 'x', componentType: 'image-banner', props: {} }))).toBe(false)
  })

  it('展示名来自注册表；未登记类型回退原始 type', () => {
    expect(fallbackDisplayName('stack')).toBe('纵向堆叠')
    expect(fallbackDisplayName('image-banner')).toBe('image-banner')
  })
})

describe('resolveFallbackDropTarget（与页面树同规则）', () => {
  const base = { nodeId: 'n1', parentId: 'region-1', nextSiblingId: 'n2' as string | null }

  it('上半 = 插到自身之前', () => {
    expect(resolveFallbackDropTarget({ ...base, clientY: -10, rectTop: 0, rectHeight: 0, isContainer: false }))
      .toEqual({ parentId: 'region-1', beforeNodeId: 'n1' })
  })

  it('下半叶子 = 之后（锚点取下一个兄弟）', () => {
    expect(resolveFallbackDropTarget({ ...base, clientY: 10, rectTop: 0, rectHeight: 0, isContainer: false }))
      .toEqual({ parentId: 'region-1', beforeNodeId: 'n2' })
  })

  it('下半容器 = 追加进容器末尾', () => {
    expect(resolveFallbackDropTarget({ ...base, clientY: 10, rectTop: 0, rectHeight: 0, isContainer: true }))
      .toEqual({ parentId: 'n1', beforeNodeId: null })
  })
})

describe('FallbackCanvas 组件', () => {
  const stackChild = nodeOf({ id: 'title-in', componentType: 'text', componentVersion: '1.0.0', props: { content: '堆叠内文本' } })
  const regions = [
    {
      id: 'region-1', layoutType: 'stack',
      nodes: [
        nodeOf({ id: 'title', componentType: 'text', componentVersion: '1.0.0', props: { content: '标题文本' }, style: { color: '#303133' } }),
        nodeOf({ id: 'cover', componentType: 'image', componentVersion: '1.0.0', props: { asset: { assetId: 'asset_1' } } }),
        nodeOf({
          id: 'st', componentType: 'stack', componentVersion: '1.0.0', props: {},
          nodes: [stackChild],
        }),
      ],
    },
    { id: 'region-2', layoutType: 'row', nodes: [] },
  ]

  function mountCanvas(dragPayload: { kind: 'move' | 'insert'; value: string } | null = null) {
    return mount(FallbackCanvas, {
      props: { regions, selectedId: 'title', dragPayload },
    })
  }

  it('渲染区域结构：chip、主文案/图片占位、子树递归、空区域占位', () => {
    const wrapper = mountCanvas()
    expect(wrapper.find('[data-region-id="region-1"]').exists()).toBe(true)
    expect(wrapper.find('[data-node-id="title"] .pe3__fb-chip').text()).toContain('文本 · title')
    expect(wrapper.find('[data-test="fb-text-title"]').text()).toBe('标题文本')
    expect(wrapper.find('[data-test="fb-img-cover"]').text()).toContain('asset_1')
    // 布局族子树递归（stack 的子节点可见），选中节点带高亮环
    expect(wrapper.find('[data-children-for="stack"] [data-node-id="title-in"]').exists()).toBe(true)
    expect(wrapper.find('[data-node-id="title"]').classes()).toContain('is-selected')
    expect(wrapper.find('[data-region-id="region-2"]').text()).toContain('该区域暂无组件')
    // 区域标签与空态提示走 i18n（tree.region / canvas.regionEmpty）：键被删则 mock 返回裸键，断言即失败
    expect(wrapper.find('[data-region-id="region-1"] .pe3__fb-region-label').text()).toBe('区域 · region-1（stack）')
    expect(wrapper.find('[data-region-id="region-2"] .pe3__fb-empty').text())
      .toBe('该区域暂无组件：从左侧面板点击或拖入插入')
    // node.style 映射进内联样式
    expect(wrapper.find('[data-node-id="title"]').attributes('style')).toContain('color')
  })

  it('点击节点 → select 事件带区域与节点 id（右侧属性面板同路径）', async () => {
    const wrapper = mountCanvas()
    await wrapper.find('[data-node-id="title-in"]').trigger('click')
    expect(wrapper.emitted('select')).toEqual([['region-1', 'title-in']])
  })

  it('快捷动作 ⧉/✕ → duplicate/remove 事件', async () => {
    const wrapper = mountCanvas()
    await wrapper.find('[data-test="fb-duplicate-title"]').trigger('click')
    await wrapper.find('[data-test="fb-remove-title"]').trigger('click')
    expect(wrapper.emitted('duplicate')).toEqual([['title']])
    expect(wrapper.emitted('remove')).toEqual([['title']])
    // 悬浮说明走 i18n（tree.duplicate / tree.remove，与页面树按钮同键同文案），不是硬编码中文
    expect(wrapper.find('[data-test="fb-duplicate-title"]').attributes('title')).toBe('复制')
    expect(wrapper.find('[data-test="fb-remove-title"]').attributes('title')).toBe('删除')
  })

  it('节点拖拽 → dragstart/dragend 事件（负载由 index.vue 统一持有）', async () => {
    const wrapper = mountCanvas()
    await wrapper.find('[data-node-id="title"]').trigger('dragstart')
    await wrapper.find('[data-node-id="title"]').trigger('dragend')
    expect(wrapper.emitted('node-dragstart')).toEqual([['title']])
    expect(wrapper.emitted('node-dragend')).toHaveLength(1)
  })

  it('有拖拽负载时 drop 解析落点：容器下半 = 追加进容器，区域 drop = 追加末尾', async () => {
    const wrapper = mountCanvas({ kind: 'insert', value: 'badge' })
    // jsdom 矩形零尺寸：clientY=10 命中下半部；stack 是容器 → 追加进 stack
    await wrapper.find('[data-node-id="st"]').trigger('dragover', { clientY: 10 })
    expect(wrapper.find('[data-node-id="st"]').classes()).toContain('is-drop-into')
    await wrapper.find('[data-node-id="st"]').trigger('drop', { clientY: 10 })
    expect(wrapper.emitted('drop-at')?.at(-1)).toEqual([{ parentId: 'st', beforeNodeId: null }])

    await wrapper.find('[data-region-id="region-2"]').trigger('drop')
    expect(wrapper.emitted('drop-at')?.at(-1)).toEqual([{ parentId: 'region-2', beforeNodeId: null }])
  })

  it('无拖拽负载：drop 被忽略（外部拖入不做语义猜测），不产生 drop-at', async () => {
    const wrapper = mountCanvas(null)
    await wrapper.find('[data-node-id="st"]').trigger('dragover', { clientY: 10 })
    await wrapper.find('[data-node-id="st"]').trigger('drop', { clientY: 10 })
    await wrapper.find('[data-region-id="region-2"]').trigger('drop')
    expect(wrapper.emitted('drop-at')).toBeUndefined()
  })
})
