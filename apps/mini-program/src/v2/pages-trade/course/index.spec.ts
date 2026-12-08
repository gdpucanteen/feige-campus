/**
 * 课程详情 + 评课（V94 学生侧）用例：
 * 详情与评分聚合渲染、不可读评价占位、评课提交（scoreX10 整数）、本人评课可删除、
 * 一人一课一条（已有自己的评课时不再展示表单）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'

const { taro, campusApi, identityApi } = vi.hoisted(() => ({
  taro: {
    useRouter: vi.fn(),
    showToast: vi.fn(),
    showModal: vi.fn(),
  },
  campusApi: {
    getCourse: vi.fn(),
    listCourseRatings: vi.fn(),
    submitCourseRating: vi.fn(),
    deleteCourseRating: vi.fn(),
  },
  identityApi: {
    me: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/campus', () => campusApi)
vi.mock('../../services/api/identity', () => identityApi)

function rating(id: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id,
    courseId: 'course-1',
    authorId: 'acc-other',
    scoreX10: 40,
    comment: `评价 ${id}`,
    masked: false,
    createdAt: '2026-09-30T09:00:00Z',
    ...overrides,
  }
}

function courseDetail(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id: 'course-1',
    tenantId: '101',
    code: 'CS101',
    name: '数据结构',
    creditBps: 350,
    rating: { count: 2, average: '4.25', distribution: [0, 0, 0, 1, 1] },
    ...overrides,
  }
}

function page(items: Record<string, unknown>[]): Record<string, unknown> {
  return { items, nextCursor: null, hasMore: false }
}

function failure(code: string, message: string, httpStatus = 403): V2ApiError {
  return new V2ApiError({
    code, number: 40_300, httpStatus, message, traceId: 'tr-course', retryable: false, details: {}, envelope: true,
  })
}

async function mountPage(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

type CourseVm = {
  state: string
  course: Record<string, any> | null
  ratings: Record<string, unknown>[]
  scoreX10: number
  comment: string
  myRating: Record<string, unknown> | undefined
  averageText: string
  creditText: string
  pickScore: (value: number) => void
  submit: () => Promise<void>
  removeRating: (item: Record<string, unknown>) => Promise<void>
  removingRatingId: string
  ratingLabel: (item: Record<string, unknown>) => string
}

beforeEach(() => {
  vi.clearAllMocks()
  taro.useRouter.mockReturnValue({ params: { id: 'course-1' } })
  taro.showModal.mockResolvedValue({ confirm: true })
  identityApi.me.mockResolvedValue({ userId: 'acc-me' })
  campusApi.getCourse.mockResolvedValue(courseDetail())
  campusApi.listCourseRatings.mockResolvedValue(page([
    rating('r-1'), rating('r-2', { authorId: 'acc-me', scoreX10: 50, comment: undefined }), rating('r-3', { masked: true }),
  ]))
})

describe('课程详情 · 评课', () => {
  it('详情渲染：名称/编码/学分/平均分/条数；不可读评价占位、无正文占位', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as CourseVm
    expect(vm.state).toBe('success')
    expect(wrapper.text()).toContain('数据结构')
    expect(wrapper.text()).toContain('CS101')
    expect(wrapper.text()).toContain('学分 3.5')
    expect(vm.averageText).toBe('平均 4.25 分')
    expect(wrapper.text()).toContain('2 条评价')
    expect(wrapper.text()).toContain('（该评价正文不可见）')
    expect(wrapper.text()).toContain('（无文字评价）')
    expect(vm.ratingLabel({ scoreX10: 45 })).toBe('4.5')
    wrapper.unmount()
  })

  it('本人已有评课：不再展示提交表单，并提示改分要先删', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as CourseVm
    expect(vm.myRating?.id).toBe('r-2')
    expect(wrapper.text()).toContain('你已评过这门课')
    expect(wrapper.text()).not.toContain('提交评课')
    wrapper.unmount()
  })

  it('未评分不发请求；选分后提交 scoreX10 整数，成功后重拉聚合', async () => {
    campusApi.listCourseRatings.mockResolvedValue(page([rating('r-1')]))
    campusApi.submitCourseRating.mockResolvedValue(rating('r-new', { authorId: 'acc-me', scoreX10: 45 }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as CourseVm

    await vm.submit()
    expect(campusApi.submitCourseRating).not.toHaveBeenCalled()
    expect(taro.showToast).toHaveBeenCalledWith({ title: '请先选择评分', icon: 'none' })

    vm.pickScore(45)
    vm.comment = '  讲得很清楚  '
    await vm.submit()
    await flushPromises()

    expect(campusApi.submitCourseRating).toHaveBeenCalledWith('course-1', { scoreX10: 45, comment: '讲得很清楚' })
    expect(taro.showToast).toHaveBeenCalledWith({ title: '评课已提交', icon: 'none' })
    expect(campusApi.getCourse).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('删除自己的评课：确认后调 DELETE 并重拉聚合', async () => {
    campusApi.deleteCourseRating.mockResolvedValue(undefined)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as CourseVm
    const own = vm.ratings.find((row) => row.authorId === 'acc-me')!

    await vm.removeRating(own)
    await flushPromises()

    expect(campusApi.deleteCourseRating).toHaveBeenCalledWith('r-2')
    expect(vm.ratings.some((row) => row.id === 'r-2')).toBe(false)
    expect(taro.showToast).toHaveBeenCalledWith({ title: '评课已删除', icon: 'none' })
    wrapper.unmount()
  })

  it('删除评课在途闸：首请求未返回前重复触发只调一次，返回后释放 busyId', async () => {
    let resolveDelete: (value: unknown) => void = () => undefined
    campusApi.deleteCourseRating.mockImplementation(() => new Promise((resolve) => { resolveDelete = resolve }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as CourseVm
    const own = vm.ratings.find((row) => row.authorId === 'acc-me')!

    const first = vm.removeRating(own)
    await flushPromises()
    expect(vm.removingRatingId).toBe('r-2')
    await vm.removeRating(own)
    expect(campusApi.deleteCourseRating).toHaveBeenCalledTimes(1)

    resolveDelete(undefined)
    await first
    await flushPromises()
    expect(vm.removingRatingId).toBe('')
    wrapper.unmount()
  })

  it('跨校/不存在：403 如实进错误态，不渲染假课程', async () => {
    campusApi.getCourse.mockRejectedValue(failure('TENANT_MISMATCH', '课程不属于当前学校'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as CourseVm
    expect(vm.state).toBe('error')
    expect(wrapper.text()).toContain('课程不属于当前学校')
    wrapper.unmount()
  })
})
