/**
 * 添加课程页冲突检测接线测试 — P1-6
 * 提交前比对已存课程: 冲突须弹确认（确认后强制添加 / 取消则不提交）；
 * 课程列表拉取失败降级为直接提交。
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'

const mockTaro = {
  showToast: vi.fn(),
  showModal: vi.fn(),
  navigateTo: vi.fn(),
}
let modalConfirm = true
vi.mock('@tarojs/taro', () => ({ default: mockTaro }))

vi.mock('vue-i18n', () => ({
  useI18n: () => ({ t: (key: string) => key }),
}))

const mockCourseList = vi.fn()
const mockCourseAdd = vi.fn()
vi.mock('@/services/api', () => ({
  operationApi: { courseList: mockCourseList, courseAdd: mockCourseAdd, courseDelete: vi.fn() },
}))

const authState = { schoolId: 1, user: { id: 'u1' } }
vi.mock('@/stores/auth', () => ({
  useAuthStore: () => authState,
}))

vi.mock('@/components/CustomNavBar.vue', () => ({
  default: { template: '<div class="nav-bar-stub" />' },
}))

/** 已存: 周一第1-2节 1-16周 —— 与页面默认新时间段（周一 第1~2节 1~16周）冲突 */
const existingCourse = {
  courseName: '高等数学',
  weekDay: 1,
  sectionStart: 1,
  sectionEnd: 2,
  startWeek: 1,
  endWeek: 16,
}

const mountPage = async () => {
  const mod = await import('./index.vue')
  return mount(mod.default)
}

/** 填课程名 + 添加一个默认时间段 + 点提交 */
const fillAndSubmit = async (wrapper: Awaited<ReturnType<typeof mountPage>>) => {
  await wrapper.findAll('input')[0].setValue('大学英语')
  await wrapper.find('.add-course-page__add-btn').trigger('tap')
  await wrapper.find('.add-course-page__submit').trigger('tap')
  await flushPromises()
}

describe('package_schedule/add 冲突检测', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    modalConfirm = true
    mockTaro.showModal.mockImplementation((opts: { success?: (res: { confirm: boolean }) => void }) => {
      opts?.success?.({ confirm: modalConfirm })
    })
    mockCourseAdd.mockResolvedValue(undefined)
  })

  it('同天同节次已有课程: 弹冲突确认，用户确认后仍提交', async () => {
    mockCourseList.mockResolvedValue([existingCourse])
    const wrapper = await mountPage()
    await fillAndSubmit(wrapper)

    expect(mockTaro.showModal).toHaveBeenCalledTimes(1)
    const opts = mockTaro.showModal.mock.calls[0][0] as { title: string; content: string; confirmText: string }
    expect(opts.title).toBe('检测到时间冲突')
    expect(opts.content).toContain('高等数学')
    expect(opts.confirmText).toBe('仍要添加')

    // modal mock 自动确认 → 强制添加成功
    expect(mockCourseAdd).toHaveBeenCalledTimes(1)
    expect(mockCourseAdd.mock.calls[0][0]).toMatchObject({ courseName: '大学英语', weekDay: 1, sectionStart: 1, sectionEnd: 2 })
  })

  it('用户取消冲突弹窗则不提交', async () => {
    mockCourseList.mockResolvedValue([existingCourse])
    modalConfirm = false
    const wrapper = await mountPage()
    await fillAndSubmit(wrapper)

    expect(mockTaro.showModal).toHaveBeenCalledTimes(1)
    expect(mockCourseAdd).not.toHaveBeenCalled()
    expect(mockTaro.navigateTo).not.toHaveBeenCalled()
  })

  it('无冲突时直接提交，不弹确认', async () => {
    mockCourseList.mockResolvedValue([{ ...existingCourse, weekDay: 5 }])
    const wrapper = await mountPage()
    await fillAndSubmit(wrapper)

    expect(mockTaro.showModal).not.toHaveBeenCalled()
    expect(mockCourseAdd).toHaveBeenCalledTimes(1)
  })

  it('课程列表拉取失败时降级为直接提交', async () => {
    mockCourseList.mockRejectedValue(new Error('network'))
    const wrapper = await mountPage()
    await fillAndSubmit(wrapper)

    expect(mockTaro.showModal).not.toHaveBeenCalled()
    expect(mockCourseAdd).toHaveBeenCalledTimes(1)
  })

  it('V5-R2-F14: startWeek>endWeek 直接拒绝提交（toast 提示，不弹冲突、不调接口）', async () => {
    mockCourseList.mockResolvedValue([existingCourse])
    const wrapper = await mountPage()
    await wrapper.findAll('input')[0].setValue('大学英语')
    await wrapper.find('.add-course-page__add-btn').trigger('tap')
    // 倒置周次: 起=16 止=1（页面上 input-mini 依次为 起始周/结束周）
    const miniInputs = wrapper.findAll('.add-course-page__input-mini')
    expect(miniInputs.length).toBeGreaterThanOrEqual(2)
    await miniInputs[miniInputs.length - 2].setValue('16')
    await miniInputs[miniInputs.length - 1].setValue('1')
    await wrapper.find('.add-course-page__submit').trigger('tap')
    await flushPromises()

    expect(mockTaro.showToast).toHaveBeenCalledTimes(1)
    expect((mockTaro.showToast.mock.calls[0][0] as { title: string }).title).toBe('开始周不能晚于结束周')
    expect(mockTaro.showModal).not.toHaveBeenCalled()
    expect(mockCourseAdd).not.toHaveBeenCalled()
  })
})
