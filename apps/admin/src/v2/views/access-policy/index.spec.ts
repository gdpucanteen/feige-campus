import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'

const mockAdminApi = {
  getSchoolPolicyWorkspace: vi.fn(),
  previewSchoolPolicy: vi.fn(),
  schoolPolicyCommand: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockAuthApi = { me: vi.fn() }
vi.mock('../../api/auth', () => mockAuthApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage }))

const TENANT = '101'

const proposal = {mode:'VERIFIED_ONLY',studentVerificationEnabled:true,actions:{}}
const view = (tenantId = TENANT, version = 3) => ({
  tenantId,policyVersion:version,actions:[],history:[],
  current:{version,proposal,source:'EXISTING_SCHOOL',at:'2026-10-01T08:00:00Z'},
})
async function mountPage() {
  const Page = (await import('./index.vue')).default
  const config = createGlobalConfig()
  const wrapper = mount(Page,{...config,global:{...config.global,stubs:{...config.global?.stubs,ElTable:true,ElTableColumn:true}}})
  await flushPromises()
  return wrapper
}
beforeEach(() => {
  vi.resetAllMocks()
  mockAuthApi.me.mockResolvedValue({tenantId:TENANT})
  mockAdminApi.getSchoolPolicyWorkspace.mockResolvedValue(view())
})
describe('学校策略工作区', () => {
  it('预览逐项展示服务端判定，受限身份只显示禁止', async () => {
    const wrapper = await mountPage()
    mockAdminApi.previewSchoolPolicy.mockResolvedValue({
      actions: [{
        key: 'im.send', label: '发送消息',
        unverified: { baseline: 'ELIGIBLE', outcome: 'DENIED' },
        verified: { baseline: 'ELIGIBLE', outcome: 'CONTINUE' },
      }],
    })
    await wrapper.vm.preview()
    await flushPromises()
    const row = await vi.waitFor(() => {
      const found = wrapper.findAll('section p').find(element => element.text().includes('发送消息'))
      expect(found).toBeDefined()
      return found!
    }, { timeout: 3000, interval: 50 })
    expect(row.text()).toBe('发送消息 · 未认证 禁止 · 已认证 进入业务校验')
    wrapper.unmount()
  })
  it('成长激励动作标签使用当前语言的任务、邀请和积分兑换说明', async () => {
    const wrapper = await mountPage()
    mockAdminApi.previewSchoolPolicy.mockResolvedValue({
      actions: [{
        key: 'growth.incentive.join', label: '参加激励',
        unverified: { baseline: 'CONDITIONAL', outcome: 'DENIED' },
        verified: { baseline: 'CONDITIONAL', outcome: 'CONTINUE' },
      }],
    })
    await wrapper.vm.preview()
    await flushPromises()
    const row = await vi.waitFor(() => {
      const found = wrapper.findAll('section p').find(element => element.text().includes('未认证 禁止'))
      expect(found).toBeDefined()
      return found!
    }, { timeout: 3000, interval: 50 })
    expect(row.text()).toContain('成长激励：任务领取、邀请、积分兑换')
    wrapper.unmount()
  })
  it('只保存已加载的学校与版本，空理由不发请求', async () => {
    const wrapper = await mountPage()
    await wrapper.vm.save()
    expect(mockAdminApi.schoolPolicyCommand).not.toHaveBeenCalled()
    wrapper.vm.reason = ' 收紧学校准入 '
    mockAdminApi.schoolPolicyCommand.mockResolvedValue({policyVersion:3,draftVersion:1})
    await wrapper.vm.save()
    expect(mockAdminApi.schoolPolicyCommand).toHaveBeenCalledWith(TENANT,{
      operation:'SAVE',expectedVersion:3,expectedDraftVersion:0,reason:'收紧学校准入',...proposal
    },expect.objectContaining({assertCurrent:expect.any(Function)}))
    expect(wrapper.vm.reason).toBe('')
    expect(wrapper.vm.otpCode).toBe('')
    wrapper.unmount()
  })
  it('更换输入学校但未读取时不能提交原学校表单', async () => {
    const wrapper = await mountPage()
    wrapper.vm.reason='保存'
    wrapper.vm.schoolId='202'
    await wrapper.vm.save()
    expect(mockAdminApi.schoolPolicyCommand).not.toHaveBeenCalled()
    expect(wrapper.vm.policy).toBeNull()
    wrapper.unmount()
  })
  it('迟到的旧校 GET 不覆盖新学校', async () => {
    let done!: (row: ReturnType<typeof view>) => void
    mockAdminApi.getSchoolPolicyWorkspace.mockReturnValueOnce(new Promise(resolve => {done=resolve}))
    const wrapper = await mountPage()
    wrapper.vm.schoolId='202'
    mockAdminApi.getSchoolPolicyWorkspace.mockResolvedValueOnce(view('202',8))
    await wrapper.vm.load()
    done(view())
    await flushPromises()
    expect(wrapper.vm.policy?.tenantId).toBe('202')
    expect(wrapper.vm.policy?.policyVersion).toBe(8)
    wrapper.unmount()
  })
  it('冲突保留理由、开关和草稿版本，最新事实单独展示', async () => {
    const wrapper = await mountPage()
    wrapper.vm.reason='维护申请通道'
    wrapper.vm.form.studentVerificationEnabled=false
    mockAdminApi.schoolPolicyCommand.mockRejectedValue(new V2ApiError({
      code:'OPTIMISTIC_LOCK_CONFLICT',number:409,httpStatus:409,message:'版本已变化',
      traceId:'test',retryable:false,details:{},envelope:true,retryAfterSeconds:null,
    }))
    mockAdminApi.getSchoolPolicyWorkspace.mockResolvedValue(view(TENANT,4))
    await wrapper.vm.save()
    expect(wrapper.vm.comparison?.policyVersion).toBe(4)
    expect(wrapper.vm.policy?.policyVersion).toBe(3)
    expect(wrapper.vm.form.studentVerificationEnabled).toBe(false)
    expect(wrapper.vm.reason).toBe('维护申请通道')
    wrapper.unmount()
  })
})
