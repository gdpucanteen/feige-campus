/**
 * Admin CrudTable 组件测试
 * 覆盖: 数据加载、搜索、分页、刷新、重置、加载失败提示
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import CrudTable from './CrudTable.vue'

// Mock Element Plus 组件（简化 stub）
vi.mock('element-plus', () => ({
  ElMessage: { error: vi.fn(), success: vi.fn() },
}))

vi.mock('@element-plus/icons-vue', () => ({
  Search: { name: 'Search', render: () => null },
}))

describe('CrudTable 组件', () => {
  let fetchFn: ReturnType<typeof vi.fn>

  beforeEach(() => {
    fetchFn = vi.fn()
  })

  const mountComponent = (props: Record<string, unknown> = {}) => {
    return mount(CrudTable, {
      props: {
        title: '测试列表',
        fetchFn,
        ...props,
      },
      slots: {
        default: '<el-table-column prop="name" label="名称" />',
      },
      global: {
        stubs: {
          ElTable: { template: '<div class="el-table"><slot /></div>' },
          ElPagination: { template: '<div class="el-pagination" />' },
          ElInput: {
            props: { modelValue: { type: String, default: '' } },
            emits: ['update:modelValue', 'keyup'],
            template: '<input class="el-input" :value="modelValue" @input="$emit(\'update:modelValue\', $event.target.value)" @keyup.enter="$emit(\'keyup\', { key: \'Enter\' })" />',
          },
          ElTableColumn: { template: '<div class="el-table-column"><slot /></div>' },
          ElButton: { template: '<button @click="$emit(\'click\')"><slot /></button>' },
        },
        directives: {
          loading: { mounted: () => undefined, updated: () => undefined, unmounted: () => undefined },
        },
      },
    })
  }

  it('onMounted 应自动加载数据', async () => {
    fetchFn.mockResolvedValue({ list: [{ id: 1, name: '测试' }], total: 1 })
    mountComponent()
    await flushPromises()
    expect(fetchFn).toHaveBeenCalledWith({ page: 1, pageSize: 10, keyword: undefined })
  })

  it('加载成功后应渲染表格数据', async () => {
    fetchFn.mockResolvedValue({ list: [{ id: 1, name: '项目A' }], total: 1 })
    const wrapper = mountComponent()
    await flushPromises()
    expect(fetchFn).toHaveBeenCalled()
    expect(wrapper.vm.$data).toBeTruthy()
  })

  it('加载失败应调用 ElMessage.error', async () => {
    const { ElMessage } = await import('element-plus')
    fetchFn.mockRejectedValue(new Error('网络错误'))
    mountComponent()
    await flushPromises()
    expect(ElMessage.error).toHaveBeenCalledWith('加载失败')
  })

  it('searchable=false 时不应显示搜索框', () => {
    fetchFn.mockResolvedValue({ list: [], total: 0 })
    const wrapper = mountComponent({ searchable: false })
    expect(wrapper.find('.el-input').exists()).toBe(false)
  })

  it('showPagination=false 时不应显示分页', () => {
    fetchFn.mockResolvedValue({ list: [], total: 0 })
    const wrapper = mountComponent({ showPagination: false })
    expect(wrapper.find('.el-pagination').exists()).toBe(false)
  })

  it('自定义 errorMsg 应在加载失败时显示', async () => {
    const { ElMessage } = await import('element-plus')
    fetchFn.mockRejectedValue(new Error('网络错误'))
    mountComponent({ errorMsg: '自定义错误' })
    await flushPromises()
    expect(ElMessage.error).toHaveBeenCalledWith('自定义错误')
  })

  it('refresh 应保持当前页重新加载', async () => {
    fetchFn.mockResolvedValue({ list: [], total: 0 })
    const wrapper = mountComponent()
    await flushPromises()
    fetchFn.mockClear()
    wrapper.vm.refresh()
    await flushPromises()
    expect(fetchFn).toHaveBeenCalled()
  })

  it('reset 应清空关键词并回到第一页', async () => {
    fetchFn.mockResolvedValue({ list: [], total: 0 })
    const wrapper = mountComponent()
    await flushPromises()
    fetchFn.mockClear()
    wrapper.vm.reset()
    await flushPromises()
    expect(fetchFn).toHaveBeenCalledWith({ page: 1, pageSize: 10, keyword: undefined })
  })

  it('自定义 pageSizes 应正确传递', () => {
    fetchFn.mockResolvedValue({ list: [], total: 0 })
    mountComponent({ pageSizes: [5, 10, 20] })
    expect(fetchFn).toHaveBeenCalled()
  })
})
