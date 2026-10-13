/**
 * 注册表派生标签的本地化接线测试。
 *
 * 为什么单独一个文件：其余编辑器 spec 的 vue-i18n 替身一律用真实 zh-CN 消息解析
 * （中文断言不漂移）。而这里要钉的是**接线本身**——标签确实走了 i18n，且键缺失时
 * 回退注册表原文而不是把 `componentNames.xxx` 裸键渲染到界面上。
 * 这两条只有把替身换成「可切换键存在性 + 可辨识返回值」的探针才能观察到，
 * 故单独成文、单独 mock（同目录其它 spec 不受影响）。
 */
import { describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'
import type { components } from '@api-schema'

/** te() 的返回值可在用例间切换，用来分别观察「键存在 / 键缺失」两条路径。 */
const probe = vi.hoisted(() => ({ hasKey: true }))

// 透传真实模块（保留 createI18n 等导出，供 vitest.setup 的测试 i18n 插件使用），只覆盖 useI18n。
vi.mock('vue-i18n', async (importOriginal) => ({
  ...(await importOriginal<typeof import('vue-i18n')>()),
  useI18n: () => ({
    // 返回值带上可辨识的包裹符，一眼看出渲染出的是 i18n 结果还是裸键
    t: (key: string) => `«${key}»`,
    te: () => probe.hasKey,
  }),
}))

import FallbackNode from './FallbackNode.vue'

type LowcodeComponentNode = components['schemas']['LowcodeComponentNode']

function nodeOf(componentType: string, id = 'n1'): LowcodeComponentNode {
  return { id, componentType, props: {} } as unknown as LowcodeComponentNode
}

function chipTextOf(componentType: string): string {
  const wrapper = mount(FallbackNode, {
    props: { node: nodeOf(componentType), regionId: 'region-1', parentId: 'region-1' },
  })
  const text = wrapper.find('.pe3__fb-chip').text()
  wrapper.unmount()
  return text
}

describe('回退画布组件 chip 的本地化接线', () => {
  it('键存在：取 i18n 译文（不带裸键、也不带注册表中文）', () => {
    probe.hasKey = true
    const text = chipTextOf('container')
    expect(text).toBe('«admin.v2.pageEditor.componentNames.container» · n1')
    expect(text).not.toContain('容器')
  })

  it('键缺失（草稿含未登记键 / 新增组件未同步 i18n）：回退注册表原文，不漏裸键', () => {
    probe.hasKey = false
    const text = chipTextOf('container')
    // 注册表中文原样兜底——运营看到的是"容器"，不是 componentNames.container
    expect(text).toBe('容器 · n1')
    expect(text).not.toContain('componentNames')
  })

  it('键缺失且组件未登记：回退类型 key 本身（与 fallbackDisplayName 同语义）', () => {
    probe.hasKey = false
    expect(chipTextOf('future-widget' as string)).toBe('future-widget · n1')
  })
})
