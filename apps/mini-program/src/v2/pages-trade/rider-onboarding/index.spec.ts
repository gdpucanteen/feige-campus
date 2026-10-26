/**
 * V2 骑手入驻页用例：未入驻表单（材料真实直传 + 必需材料 + 协议版本）、
 * 已入驻档案展示与编辑、资格状态如实展示。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'

const { taro, trade, mediaApi } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    showModal: vi.fn(),
    navigateTo: vi.fn(),
    navigateBack: vi.fn(),
    chooseMedia: vi.fn(),
  },
  trade: {
    TRADE_PATHS: {
      riderProfile: '/api/v2/errand/riders/me',
      riderEligibility: '/api/v2/errand/riders/me/eligibility',
    },
    getMyRiderEligibility: vi.fn(),
    getMyRiderProfile: vi.fn(),
    submitMyRiderEligibility: vi.fn(),
    submitMyRiderTrainingExam: vi.fn(),
    updateMyRiderProfile: vi.fn(),
    // 收益看板（P1 尽力而为旁路）：页面 onMounted 会调一次，失败静默隐藏该卡
    getMyRiderEarnings: vi.fn().mockRejectedValue(new Error('earnings-not-configured')),
  },
  mediaApi: {
    uploadMediaFile: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/trade', () => trade)
vi.mock('../../services/api/media', () => mediaApi)

function apiError(code: string, message: string, httpStatus = 400): V2ApiError {
  return new V2ApiError({
    code,
    number: 10_001,
    httpStatus,
    message,
    traceId: 'trace-rider-1',
    retryable: false,
    details: {},
    envelope: true,
  })
}

function notFound(): V2ApiError {
  return apiError('RESOURCE_NOT_FOUND', '资源不存在', 404)
}

function eligibility(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    eligible: false,
    requiredDocuments: ['STUDENT_CARD', 'ID_CARD'],
    riderTermsVersion: 'rider-terms-v2',
    evaluatedAt: '2026-09-19T08:00:00Z',
    ...overrides,
  }
}

function riderProfile(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    userId: 'u-1',
    state: 'ACTIVE',
    online: true,
    serviceAreas: ['东区', '西区'],
    vehicleType: 'ELECTRIC',
    completedCount: 12,
    positiveRateBps: 9850,
    updatedAt: '2026-09-20T08:00:00Z',
    ...overrides,
  }
}

async function mountPage(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, {
    global: { config: { warnHandler: () => undefined } },
  })
  await flushPromises()
  return wrapper
}

type RiderVm = {
  phase: string
  errorText: string
  profile: Record<string, unknown> | null
  eligibility: Record<string, unknown> | null
  eligibilityError: string
  docMediaIds: Record<string, string>
  acceptedTerms: boolean
  submitting: boolean
  serverErrorLines: string[]
  submitFeedback: string
  submitOk: boolean
  serviceAreasText: string
  vehicleType: string
  online: boolean
  savingProfile: boolean
  profileFeedback: string
  riderTermsVersion: string
  bpsText: (bps: number) => string
  load: () => Promise<void>
  pickDoc: (type: string) => void
  uploadDoc: (type: string, filePath: string) => Promise<void>
  submitEligibility: () => Promise<void>
  saveProfile: () => Promise<void>
  trainingPassed: boolean
  examAnswers: Record<number, number>
  examPassed: boolean
  examSubmitting: boolean
  examError: string
  submitExam: () => Promise<void>
}

beforeEach(() => {
  vi.clearAllMocks()
  taro.getCurrentInstance.mockReturnValue({ router: { params: {} } })
  taro.getStorageSync.mockReturnValue('')
  // 默认未入驻：档案 404 + 无资格记录
  trade.getMyRiderProfile.mockRejectedValue(notFound())
  trade.getMyRiderEligibility.mockRejectedValue(notFound())
})

describe('v2 骑手入驻页 · 未入驻', () => {
  it('档案 404 → 展示入驻表单；资格查询失败单独如实提示，不阻断表单', async () => {
    trade.getMyRiderEligibility.mockRejectedValue(apiError('INTERNAL_ERROR', '服务异常', 500))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as RiderVm
    expect(vm.phase).toBe('success')
    expect(vm.profile).toBeNull()
    expect(vm.eligibility).toBeNull()
    expect(vm.eligibilityError).toBe('服务异常')
    wrapper.unmount()
  })

  it('材料必须真实直传（VERIFICATION_PROOF）；至少一份材料 + 协议勾选才可提交', async () => {
    trade.getMyRiderEligibility.mockResolvedValue(eligibility({ requiredDocuments: [] }))
    // 已通过培训考试（本地缓存标记）：本用例只覆盖材料/协议前置，考试流程本身另有专测
    taro.getStorageSync.mockReturnValue('1')
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as RiderVm

    await vm.submitEligibility()
    expect(trade.submitMyRiderEligibility).not.toHaveBeenCalled()
    expect(vm.serverErrorLines).toEqual(['请至少上传一份材料'])

    mediaApi.uploadMediaFile.mockResolvedValue({ id: 'md-sc-1' })
    await vm.uploadDoc('STUDENT_CARD', 'tmp://student.jpg')
    expect(mediaApi.uploadMediaFile).toHaveBeenCalledWith({ filePath: 'tmp://student.jpg', purpose: 'VERIFICATION_PROOF' })
    expect(vm.docMediaIds.STUDENT_CARD).toBe('md-sc-1')

    await vm.submitEligibility()
    expect(trade.submitMyRiderEligibility).not.toHaveBeenCalled()
    expect(vm.serverErrorLines[0]).toBe('请先阅读并同意骑手服务协议')

    vm.acceptedTerms = true
    trade.submitMyRiderEligibility.mockResolvedValue(eligibility({ eligible: false, submittedDocuments: ['STUDENT_CARD'] }))
    await vm.submitEligibility()
    await flushPromises()
    expect(trade.submitMyRiderEligibility).toHaveBeenCalledWith(expect.objectContaining({
      documents: [{ type: 'STUDENT_CARD', mediaId: 'md-sc-1' }],
      acceptedTermsVersion: vm.riderTermsVersion,
    }))
    expect(vm.riderTermsVersion).toBe('rider-terms-v2')
    expect(vm.submitOk).toBe(true)
    wrapper.unmount()
  })

  it('服务端未下发 riderTermsVersion → 提交被禁用并如实提示，不猜版本号', async () => {
    trade.getMyRiderEligibility.mockResolvedValue(eligibility({ requiredDocuments: [], riderTermsVersion: undefined }))
    mediaApi.uploadMediaFile.mockResolvedValue({ id: 'md-sc-9' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as RiderVm
    await vm.uploadDoc('STUDENT_CARD', 'tmp://student.jpg')
    vm.acceptedTerms = true

    await vm.submitEligibility()
    await flushPromises()
    expect(vm.riderTermsVersion).toBe('')
    expect(trade.submitMyRiderEligibility).not.toHaveBeenCalled()
    expect(vm.serverErrorLines).toEqual(['服务端未下发条款版本，暂不能提交入驻申请'])
    // 页面展示"服务端未下发条款版本"且提交按钮禁用
    expect(wrapper.text()).toContain('服务端未下发条款版本')
    const primary = wrapper.find('.v2-rider__primary')
    expect(primary.attributes('disabled')).toBeDefined()
    wrapper.unmount()
  })

  it('资格响应带 riderTermsVersion → 页面展示当前条款版本号', async () => {
    trade.getMyRiderEligibility.mockResolvedValue(eligibility({ requiredDocuments: [] }))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('平台条款版本：rider-terms-v2')
    expect(wrapper.text()).toContain('（rider-terms-v2）')
    wrapper.unmount()
  })

  it('必需材料缺失（按服务端 requiredDocuments）→ 拦截并指明缺哪份', async () => {
    trade.getMyRiderEligibility.mockResolvedValue(eligibility({ requiredDocuments: ['STUDENT_CARD', 'ID_CARD'] }))
    mediaApi.uploadMediaFile.mockResolvedValue({ id: 'md-sc-1' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as RiderVm
    await vm.uploadDoc('STUDENT_CARD', 'tmp://student.jpg')

    vm.acceptedTerms = true
    await vm.submitEligibility()
    expect(trade.submitMyRiderEligibility).not.toHaveBeenCalled()
    expect(vm.serverErrorLines[0]).toBe('平台要求必需材料：身份证')
    wrapper.unmount()
  })

  it('提交材料失败（服务端 400）→ 不伪装成功，信封错误展示', async () => {
    trade.getMyRiderEligibility.mockResolvedValue(eligibility({ requiredDocuments: [] }))
    trade.submitMyRiderEligibility.mockRejectedValue(apiError('VALIDATION_FAILED', '材料图片不清晰'))
    taro.getStorageSync.mockReturnValue('1')
    mediaApi.uploadMediaFile.mockResolvedValue({ id: 'md-sc-1' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as RiderVm
    await vm.uploadDoc('STUDENT_CARD', 'tmp://student.jpg')
    vm.acceptedTerms = true

    await vm.submitEligibility()
    await flushPromises()
    expect(vm.submitOk).toBe(false)
    expect(vm.serverErrorLines).toContain('材料图片不清晰')
    wrapper.unmount()
  })
})

describe('v2 骑手入驻页 · 已入驻', () => {
  it('档案存在 → 展示档案（状态/好评率万分比）与资格状态；编辑保存走 updateMyRiderProfile', async () => {
    trade.getMyRiderProfile.mockResolvedValue(riderProfile())
    trade.getMyRiderEligibility.mockResolvedValue(eligibility({ eligible: true }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as RiderVm
    expect(vm.phase).toBe('success')
    expect(vm.profile?.state).toBe('ACTIVE')
    expect(vm.bpsText(9850)).toBe('98.50%')
    expect(vm.serviceAreasText).toBe('东区,西区')

    vm.serviceAreasText = '北区，南区'
    vm.vehicleType = 'BICYCLE'
    vm.online = false
    trade.updateMyRiderProfile.mockResolvedValue(riderProfile({ serviceAreas: ['北区', '南区'], vehicleType: 'BICYCLE', online: false }))
    await vm.saveProfile()
    await flushPromises()
    expect(trade.updateMyRiderProfile).toHaveBeenCalledWith({
      serviceAreas: ['北区', '南区'],
      vehicleType: 'BICYCLE',
      online: false,
    })
    expect(vm.profileFeedback).toBe('档案已更新')
    wrapper.unmount()
  })

  it('档案加载非 404 失败 → error 态可重试', async () => {
    trade.getMyRiderProfile.mockRejectedValue(apiError('INTERNAL_ERROR', '服务异常', 500))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as RiderVm
    expect(vm.phase).toBe('error')
    expect(vm.errorText).toBe('服务异常')

    trade.getMyRiderProfile.mockResolvedValue(riderProfile())
    await vm.load()
    await flushPromises()
    expect(vm.phase).toBe('success')
    wrapper.unmount()
  })
})

describe('v2 骑手入驻页 · 已驳回（P0-1 驳回→补件重提闭环）', () => {
  it('被驳回骑手：资格卡展示驳回原因与重提提示，隐藏档案卡，展示补件重提表单', async () => {
    trade.getMyRiderProfile.mockResolvedValue(riderProfile({ state: 'DENIED' }))
    trade.getMyRiderEligibility.mockResolvedValue(eligibility({
      eligible: false,
      deniedReason: '证件缺失，不予通过',
      requiredDocuments: ['STUDENT_CARD', 'ID_CARD'],
      riderTermsVersion: 'rider-terms-v2',
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as RiderVm
    expect(vm.phase).toBe('success')
    // 资格卡：驳回态文案 + 原因
    expect(wrapper.text()).toContain('入驻申请已被驳回')
    expect(wrapper.text()).toContain('驳回原因：证件缺失，不予通过')
    // 档案卡被隐藏（已入驻但驳回态不展示"我的骑手档案/编辑档案"）
    expect(wrapper.text()).not.toContain('我的骑手档案')
    expect(wrapper.text()).not.toContain('编辑档案')
    // 补件重提表单展示，按钮文案明确为"重新提交"
    expect(wrapper.text()).toContain('入驻材料')
    expect(wrapper.text()).toContain('重新提交入驻申请')
    wrapper.unmount()
  })
  it('驳回态重提：提交走 submitMyRiderEligibility，成功后按服务端最新事实刷新（deniedReason 清除→回到审核中）', async () => {
    trade.getMyRiderProfile.mockResolvedValue(riderProfile({ state: 'DENIED' }))
    trade.getMyRiderEligibility.mockResolvedValue(eligibility({
      eligible: false, deniedReason: '证件缺失，不予通过', requiredDocuments: [], riderTermsVersion: 'rider-terms-v2',
    }))
    mediaApi.uploadMediaFile.mockResolvedValue({ id: 'md-sc-1' })
    taro.getStorageSync.mockReturnValue('1')
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as RiderVm
    await vm.uploadDoc('STUDENT_CARD', 'tmp://student.jpg')
    vm.acceptedTerms = true

    // 提交后服务端清除驳回：档案回到 PENDING、资格不再带 deniedReason
    trade.getMyRiderProfile.mockResolvedValue(riderProfile({ state: 'PENDING' }))
    trade.getMyRiderEligibility.mockResolvedValue(eligibility({ eligible: false, requiredDocuments: [], riderTermsVersion: 'rider-terms-v2' }))
    trade.submitMyRiderEligibility.mockResolvedValue(eligibility({ eligible: false, submittedDocuments: ['STUDENT_CARD'], riderTermsVersion: 'rider-terms-v2' }))

    await vm.submitEligibility()
    await flushPromises()
    expect(trade.submitMyRiderEligibility).toHaveBeenCalledWith(expect.objectContaining({
      documents: [{ type: 'STUDENT_CARD', mediaId: 'md-sc-1' }],
      acceptedTermsVersion: 'rider-terms-v2',
    }))
    expect(vm.submitOk).toBe(true)
    // 刷新后不再展示驳回态，档案卡恢复
    expect(wrapper.text()).not.toContain('入驻申请已被驳回')
    expect(wrapper.text()).toContain('我的骑手档案')
    wrapper.unmount()
  })
})

describe('v2 骑手入驻页 · 规则培训考试（V91 服务端记账）', () => {
  /** 与页面 EXAM_QUESTIONS 的 answer 逐题同序（20 题）。题库变更需同步本表——这是有意的：
   *  两边不同步时本组用例会红，而不是让"本地判分与服务端判分各说各话"悄悄上线。 */
  const EXAM_ANSWER_KEY = [1, 1, 1, 1, 2, 1, 2, 1, 2, 2, 1, 1, 1, 2, 2, 1, 1, 2, 1, 1]

  function answerAllCorrect(): Record<number, number> {
    return Object.fromEntries(EXAM_ANSWER_KEY.map((answer, i) => [i, answer]))
  }

  it('本地未达线 → 不调服务端记账，结果展示未通过', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as RiderVm
    vm.examAnswers = { 0: 3, 1: 3 } // 全错：本地判分即不及格
    await vm.submitExam()
    await flushPromises()
    expect(trade.submitMyRiderTrainingExam).not.toHaveBeenCalled()
    expect(vm.examPassed).toBe(false)
    expect(vm.trainingPassed).toBe(false)
    expect(wrapper.text()).toContain('未通过')
    wrapper.unmount()
  })

  it('本地及格 → 成绩回传服务端记账；记上后才置通过标记并写本地 storage', async () => {
    trade.submitMyRiderTrainingExam.mockResolvedValue({ passed: true, passedAt: '2026-10-17T08:00:00Z' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as RiderVm
    vm.examAnswers = answerAllCorrect()
    await vm.submitExam()
    await flushPromises()
    expect(trade.submitMyRiderTrainingExam).toHaveBeenCalledWith({ score: 100 })
    expect(vm.trainingPassed).toBe(true)
    expect(taro.setStorageSync).toHaveBeenCalledWith('v2_rider_training_passed', '1')
    expect(vm.examError).toBe('')
    wrapper.unmount()
  })

  it('本地及格但服务端记账失败 → 不置通过标记、不写 storage、如实报错可重试', async () => {
    trade.submitMyRiderTrainingExam.mockRejectedValue(
      apiError('VALIDATION_FAILED', '培训考试未通过（需 80 分及以上），当前 79 分'),
    )
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as RiderVm
    vm.examAnswers = answerAllCorrect()
    await vm.submitExam()
    await flushPromises()
    expect(trade.submitMyRiderTrainingExam).toHaveBeenCalled()
    expect(vm.trainingPassed).toBe(false)
    expect(taro.setStorageSync).not.toHaveBeenCalled()
    expect(vm.examError).toContain('未通过')
    expect(wrapper.text()).toContain('成绩已通过，但服务端未记上')
    wrapper.unmount()
  })

  it('培训未通过（本地缓存也没有）→ submitEligibility 被门禁拦截，不调后端', async () => {
    trade.getMyRiderEligibility.mockResolvedValue(eligibility({ requiredDocuments: [] }))
    mediaApi.uploadMediaFile.mockResolvedValue({ id: 'md-sc-1' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as RiderVm
    await vm.uploadDoc('STUDENT_CARD', 'tmp://student.jpg')
    vm.acceptedTerms = true

    await vm.submitEligibility()
    expect(trade.submitMyRiderEligibility).not.toHaveBeenCalled()
    expect(vm.serverErrorLines[0]).toBe('请先完成骑手规则培训并通过考试（80分及格，可重考）')
    wrapper.unmount()
  })
})
