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
  showActionSheet: vi.fn((opts: { success?: (res: { tapIndex: number }) => void }) => {
    // Default to cancellation so an unconfigured action sheet cannot mutate state.
    opts?.success?.({ tapIndex: -1 })
  }),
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
const mockCourseDelete = vi.fn()
vi.mock('@/services/api', () => ({
  operationApi: { courseList: mockCourseList, courseAdd: vi.fn(), courseUpdate: vi.fn(), courseDelete: mockCourseDelete },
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

describe('package_schedule 课程块编辑/删除 — P1-7', () => {
  /** 本周有课的课程（第 5 周渲染在今日列第 1-2 节） */
  const todayCourse = () => ({
    id: 'c1',
    courseName: '高等数学',
    teacherName: '张老师',
    location: 'A101',
    weekDay: todayWeekDay(),
    sectionStart: 1,
    sectionEnd: 2,
    startWeek: 1,
    endWeek: 20,
  })

  beforeEach(() => {
    vi.clearAllMocks()
    hooks.show = []
    hooks.pull = []
    mockCourseList.mockResolvedValue([todayCourse()])
    mockCourseDelete.mockResolvedValue(undefined)
  })

  const mountWithCourse = async () => {
    mockTaro.getStorageSync.mockReturnValue(
      JSON.stringify({
        semesterStartMonday: mondayFourWeeksAgo(),
        periods: { morning: [{ slot: 'morning', period: 1, startTime: '00:00', endTime: '23:59' }] },
      }),
    )
    return mountPage()
  }

  it('点击课程块: 详情弹窗 confirm=编辑（不再是 cancel=删除），确认后跳编辑页回填', async () => {
    const wrapper = await mountWithCourse()
    const courseEl = wrapper.find('.schedule-page__course')
    expect(courseEl.exists()).toBe(true)

    mockTaro.showModal.mockImplementation((opts: { success?: (res: { confirm: boolean }) => void }) => {
      opts?.success?.({ confirm: true }) // 用户点"编辑"
    })
    await courseEl.trigger('tap')
    await flushPromises()

    const opts = mockTaro.showModal.mock.calls[0][0] as { title: string; confirmText: string; cancelText: string }
    expect(opts.title).toBe('高等数学')
    expect(opts.confirmText).toBe('编辑')
    expect(opts.cancelText).toBe('关闭')
    expect(mockTaro.navigateTo).toHaveBeenCalledWith({ url: '/package_schedule/pages/add/index?id=c1' })
    expect(mockCourseDelete).not.toHaveBeenCalled()
  })

  it('长按课程块: ActionSheet 删除 → 二次确认 → 调 courseDelete 并刷新列表', async () => {
    const wrapper = await mountWithCourse()
    const courseEl = wrapper.find('.schedule-page__course')

    mockTaro.showActionSheet.mockImplementation((opts: { success?: (res: { tapIndex: number }) => void }) => {
      opts?.success?.({ tapIndex: 1 }) // 选"删除课程"
    })
    mockTaro.showModal.mockImplementation((opts: { success?: (res: { confirm: boolean }) => void }) => {
      opts?.success?.({ confirm: true }) // 确认删除
    })
    await courseEl.trigger('longpress')
    await flushPromises()

    expect(mockTaro.showActionSheet).toHaveBeenCalled()
    expect(mockCourseDelete).toHaveBeenCalledWith('c1')
    // 删除成功后重新拉取课程列表
    expect(mockCourseList.mock.calls.length).toBeGreaterThanOrEqual(2)
  })

  it('长按课程块: ActionSheet 编辑 → 直接跳编辑页，无需二次弹窗', async () => {
    const wrapper = await mountWithCourse()
    const courseEl = wrapper.find('.schedule-page__course')

    mockTaro.showActionSheet.mockImplementation((opts: { success?: (res: { tapIndex: number }) => void }) => {
      opts?.success?.({ tapIndex: 0 }) // 选"编辑课程"
    })
    await courseEl.trigger('longpress')
    await flushPromises()

    expect(mockTaro.navigateTo).toHaveBeenCalledWith({ url: '/package_schedule/pages/add/index?id=c1' })
    expect(mockCourseDelete).not.toHaveBeenCalled()
  })

  it('删除二次确认取消 → 不调删除接口', async () => {
    const wrapper = await mountWithCourse()
    const courseEl = wrapper.find('.schedule-page__course')

    mockTaro.showActionSheet.mockImplementation((opts: { success?: (res: { tapIndex: number }) => void }) => {
      opts?.success?.({ tapIndex: 1 })
    })
    mockTaro.showModal.mockImplementation((opts: { success?: (res: { confirm: boolean }) => void }) => {
      opts?.success?.({ confirm: false })
    })
    await courseEl.trigger('longpress')
    await flushPromises()

    expect(mockCourseDelete).not.toHaveBeenCalled()
  })
})
