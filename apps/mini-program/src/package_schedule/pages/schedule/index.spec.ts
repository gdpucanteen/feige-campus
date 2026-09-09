/**
 * 课表页"今日高亮"测试 — P1-4
 * 今日列表头/列体高亮仅在浏览本周时生效；当前节次按设置页 periods 推算。
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { todayWeekDay } from './today-info'

// ============ Mock Taro ============
const mockTaro = {
  showToast: vi.fn(),
  stopPullDownRefresh: vi.fn(),
  getStorageSync: vi.fn<(_key?: unknown) => string>(() => ''),
  navigateTo: vi.fn(),
  showActionSheet: vi.fn(),
  showModal: vi.fn(),
}
const hooks: { show: Array<() => void>; pull: Array<() => void> } = { show: [], pull: [] }
vi.mock('@tarojs/taro', () => ({
  default: mockTaro,
  useDidShow: (cb: () => void) => { hooks.show.push(cb) },
  usePullDownRefresh: (cb: () => void) => { hooks.pull.push(cb) },
}))

vi.mock('vue-i18n', () => ({
  useI18n: () => ({ t: (key: string) => key }),
}))

const mockCourseList = vi.fn()
vi.mock('@/services/api', () => ({
  operationApi: { courseList: mockCourseList, courseAdd: vi.fn(), courseDelete: vi.fn() },
}))

const authState = { schoolId: 1, user: { id: 'u1' } }
vi.mock('@/stores/auth', () => ({
  useAuthStore: () => authState,
}))

vi.mock('@/components/CustomNavBar.vue', () => ({
  default: { template: '<div class="nav-bar-stub" />' },
}))
vi.mock('@/components/Skeleton.vue', () => ({
  default: { template: '<div class="skeleton-stub" />' },
}))

/** 4 周前的周一（保证 computeCurrentWeek 落在 1~20 内，且初始视图即"本周"） */
const mondayFourWeeksAgo = () => {
  const d = new Date()
  const day = d.getDay() === 0 ? 7 : d.getDay()
  const m = new Date(d.getFullYear(), d.getMonth(), d.getDate() - (day - 1) - 28)
  return `${m.getFullYear()}-${String(m.getMonth() + 1).padStart(2, '0')}-${String(m.getDate()).padStart(2, '0')}`
}

const mountPage = async () => {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, {
    global: { stubs: { 'scroll-view': { template: '<div><slot /></div>' } } },
  })
  await flushPromises()
  hooks.show.forEach((cb) => cb())
  await flushPromises()
  return wrapper
}

describe('package_schedule 课表今日高亮', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    hooks.show = []
    hooks.pull = []
    mockCourseList.mockResolvedValue([])
  })

  it('本周视图: 今日列表头+列体高亮，当前节次时间格高亮（读设置 periods）', async () => {
    mockTaro.getStorageSync.mockImplementation((key: unknown) => {
      if (String(key).startsWith('feige-time-schedule:')) {
        return JSON.stringify({
          semesterStartMonday: mondayFourWeeksAgo(),
          periods: { morning: [{ slot: 'morning', period: 1, startTime: '00:00', endTime: '23:59' }] },
        })
      }
      return ''
    })
    const wrapper = await mountPage()

    const today = todayWeekDay()
    // 表头: 恰好一列高亮，且是今天
    const todayHeaders = wrapper.findAll('.schedule-page__grid-cell--day-today')
    expect(todayHeaders).toHaveLength(1)
    expect(todayHeaders[0].text()).toContain(['一', '二', '三', '四', '五', '六', '日'][today - 1])
    // 列体: 今日列 12 行浅色底
    expect(wrapper.findAll('.schedule-page__grid-cell--today')).toHaveLength(12)
    // 当前节次: 第 1 节（00:00-23:59 覆盖任意时刻）
    const nowCells = wrapper.findAll('.schedule-page__grid-cell--now')
    expect(nowCells).toHaveLength(1)
    expect(nowCells[0].text()).toBe('1')
  })

  it('翻到非本周后今日高亮消失', async () => {
    mockTaro.getStorageSync.mockImplementation((key: unknown) => {
      if (String(key).startsWith('feige-time-schedule:')) {
        return JSON.stringify({
          semesterStartMonday: mondayFourWeeksAgo(),
          periods: { morning: [{ slot: 'morning', period: 1, startTime: '00:00', endTime: '23:59' }] },
        })
      }
      return ''
    })
    const wrapper = await mountPage()
    expect(wrapper.findAll('.schedule-page__grid-cell--day-today')).toHaveLength(1)

    // ‹ 翻到上一周
    await wrapper.findAll('.schedule-page__week-btn')[0].trigger('tap')
    await flushPromises()
    expect(wrapper.findAll('.schedule-page__grid-cell--day-today')).toHaveLength(0)
    expect(wrapper.findAll('.schedule-page__grid-cell--now')).toHaveLength(0)
    expect(wrapper.findAll('.schedule-page__grid-cell--today')).toHaveLength(0)
  })

  it('当前时刻不在任何节次时段内时不高亮节次', async () => {
    mockTaro.getStorageSync.mockImplementation((key: unknown) => {
      if (String(key).startsWith('feige-time-schedule:')) {
        return JSON.stringify({
          semesterStartMonday: mondayFourWeeksAgo(),
          periods: { morning: [{ slot: 'morning', period: 1, startTime: '03:00', endTime: '03:10' }] },
        })
      }
      return ''
    })
    const wrapper = await mountPage()
    expect(wrapper.findAll('.schedule-page__grid-cell--now')).toHaveLength(0)
    // 今日列高亮不受节次影响
    expect(wrapper.findAll('.schedule-page__grid-cell--day-today')).toHaveLength(1)
  })
})
