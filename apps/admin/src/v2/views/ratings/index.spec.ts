/**
 * 评价申诉裁决页（V2）交互测试——按状态门控的操作按钮：
 * 服务端语义是「隐藏/改写只对 PUBLISHED、恢复只对 HIDDEN」，
 * 对 DELETED 行渲染恢复入口等于引导管理员点一个必 409 的按钮。
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { defineComponent, h, inject, provide, useAttrs, type InjectionKey } from 'vue'
import { createGlobalConfig } from '../../../test/mount-helper'
import Ratings from './index.vue'

vi.mock('element-plus', async (importOriginal) => {
  const mod = await importOriginal<typeof import('element-plus')>()
  return { ...mod, ElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn() } }
})

vi.mock('../../api/admin', () => ({
  listRatings: vi.fn(),
  moderateRating: vi.fn(),
}))

const mockAdminApi = vi.mocked(await import('../../api/admin'), true)

type RatingRow = Record<string, unknown>

function ratingRow(overrides: Partial<RatingRow> = {}): RatingRow {
  return {
    id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001',
    targetType: 'LISTING',
    targetId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002',
    scoreBps: 4800,
    comment: '物美价廉，发货很快',
    state: 'PUBLISHED',
    appealState: null,
    createdAt: '2026-09-18T02:30:00Z',
    ...overrides,
  }
}

const ROW: InjectionKey<Record<string, unknown>> = Symbol('el-table-row')

/**
 * 通用 stub 里的 {@code ElTable} 只会渲染一份硬编码假行，列插槽拿不到真实行数据；
 * 这里换成"逐行渲染"的最小替身，才能按行断言操作列里到底渲染了哪些按钮。
 */
function rowAwareTableStubs() {
  const RowScope = defineComponent({
    props: { row: { type: Object, required: true } },
    setup(props, { slots }) {
      provide(ROW, props.row as Record<string, unknown>)
      return () => h('tr', { 'data-row-id': String((props.row as RatingRow).id ?? '') }, slots.default?.())
    },
  })
  return {
    ElTable: defineComponent({
      props: { data: { type: Array, default: () => [] } },
      setup(props, { slots }) {
        return () =>
          h(
            'table',
            (props.data as RatingRow[]).map((row) =>
              h(RowScope, { row }, { default: () => slots.default?.({ row }) }),
            ),
          )
      },
    }),
    ElTableColumn: defineComponent({
      setup(_, { slots }) {
        const row = inject(ROW, {})
        const prop = (useAttrs().prop as string | undefined) ?? ''
        return () =>
          h('td', { 'data-prop': prop }, slots.default ? slots.default({ row }) : String(row[prop] ?? ''))
      },
    }),
  }
}

async function mountPage() {
  const wrapper = mount(Ratings, createGlobalConfig({ stubs: rowAwareTableStubs() }))
  await flushPromises()
  return wrapper
}

function actionButtonsOf(wrapper: Awaited<ReturnType<typeof mountPage>>, rowId: string) {
  return wrapper.find(`tr[data-row-id="${rowId}"]`).findAll('button')
}

beforeEach(() => {
  vi.clearAllMocks()
  mockAdminApi.listRatings.mockResolvedValue({
    items: [
      ratingRow({ id: 'row-published', state: 'PUBLISHED' }),
      ratingRow({ id: 'row-hidden', state: 'HIDDEN' }),
      ratingRow({ id: 'row-deleted', state: 'DELETED' }),
    ],
    nextCursor: null,
    hasMore: false,
  } as never)
})

describe('V2 评价申诉裁决（按状态门控）', () => {
  it('DELETED 行不渲染任何操作按钮（恢复必 409，不给必失败入口）', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.listRatings).toHaveBeenCalled()
    expect(actionButtonsOf(wrapper, 'row-deleted')).toHaveLength(0)
    wrapper.unmount()
  })

  it('HIDDEN 行只有「恢复」一个入口', async () => {
    const wrapper = await mountPage()
    const buttons = actionButtonsOf(wrapper, 'row-hidden')
    expect(buttons).toHaveLength(1)
    expect(buttons[0]?.text()).toContain('恢复')
    wrapper.unmount()
  })

  it('PUBLISHED 行是「隐藏 + 改写」，不出现恢复', async () => {
    const wrapper = await mountPage()
    const labels = actionButtonsOf(wrapper, 'row-published').map((b) => b.text())
    expect(labels).toHaveLength(2)
    expect(labels.join('/')).toContain('隐藏')
    expect(labels.join('/')).toContain('改写')
    expect(labels.join('/')).not.toContain('恢复')
    wrapper.unmount()
  })
})
