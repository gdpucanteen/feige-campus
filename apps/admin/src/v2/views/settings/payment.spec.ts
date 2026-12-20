/**
 * 支付渠道配置页（V2）测试。
 *
 * 这页的验收标准是"诚实 + 只写不读"：
 *  - 环境变量区（GET payment-channels）：只读，缺什么摆什么；.env 片段值全部留空。
 *  - V119 凭据保险柜区（GET runtime + PUT config + enable/disable）：平台管理员可上传
 *    凭据并启停收款，但材料只进不出——提交后表单清空、任何响应/页面不回显材料本体。
 */
import { describe, expect, it, vi, beforeEach } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'


const ElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
const confirmMock = vi.fn()
const promptMock = vi.fn()
const permissionState = vi.hoisted(() => ({ canManageVault: true }))
vi.mock('element-plus', () => ({
  ElMessage,
  ElMessageBox: {
    confirm: (...args: unknown[]) => confirmMock(...args),
    prompt: (...args: unknown[]) => promptMock(...args),
  },
}))
vi.mock('../../shared/permissions', () => ({
  usePermissions: () => ({ has: (key: string) => key !== 'settings.payment.manage' || permissionState.canManageVault }),
}))

const getPaymentChannelSettings = vi.fn()
const getPaymentChannelRuntime = vi.fn()
const savePaymentChannelConfig = vi.fn()
const enablePaymentChannel = vi.fn()
const disablePaymentChannel = vi.fn()
vi.mock('../../api/admin', () => ({
  getPaymentChannelSettings,
  getPaymentChannelRuntime,
  savePaymentChannelConfig,
  enablePaymentChannel,
  disablePaymentChannel,
}))

/** V119 运行时状态抄本：WECHAT 走保险柜收款中；TIANQUE 环境装配已停用。 */
const RUNTIME = {
  items: [
    {
      channel: 'WECHAT',
      enabled: true,
      source: 'DB',
      dbConfigured: true,
      decryptFailure: undefined,
      maskedFields: { appId: '****xpid', merchantId: '****chid', merchantPrivateKeyPem: null },
    },
    {
      channel: 'TIANQUE',
      enabled: false,
      source: 'ENV',
      dbConfigured: false,
      decryptFailure: undefined,
      maskedFields: {},
    },
  ],
}

/** 服务端只读视图的形状抄本：两渠道、字段含已配置/缺失/密钥（maskedValue 恒 null）三类。 */
const VIEW = {
  items: [
    {
      channel: 'WECHAT',
      label: '微信支付',
      enabled: true,
      fields: [
        { envKey: 'WECHAT_MCH_ID', label: '微信支付商户号', configured: true, maskedValue: '****1908' },
        { envKey: 'WECHAT_API_V3_KEY', label: '微信支付 APIv3 密钥（32 字节）', configured: false, maskedValue: null },
      ],
      missingFields: ['WECHAT_API_V3_KEY'],
      merchantRouting: [{ scope: 'tenant=101', valueMasked: 'merchant=****1a2b' }],
      callbacks: [{ label: '支付回调', url: '/api/v2/callbacks/wechat/pay' }],
    },
    {
      channel: 'TIANQUE',
      label: '随行付（天阙）',
      enabled: false,
      fields: [
        { envKey: 'TIANQUE_MERCHANT_KEY', label: '天阙备用渠道商户密钥', configured: false, maskedValue: null },
      ],
      missingFields: ['TIANQUE_MERCHANT_KEY'],
    },
  ],
}

async function mountPage() {
  const mod = await import('./payment.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  permissionState.canManageVault = true
  getPaymentChannelSettings.mockReset()
  getPaymentChannelSettings.mockResolvedValue(VIEW)
  getPaymentChannelRuntime.mockReset()
  getPaymentChannelRuntime.mockResolvedValue(RUNTIME)
  savePaymentChannelConfig.mockReset()
  enablePaymentChannel.mockReset()
  disablePaymentChannel.mockReset()
  confirmMock.mockReset()
  promptMock.mockReset()
  for (const fn of Object.values(ElMessage)) fn.mockClear()
})

describe('支付渠道配置页（V2）', () => {
  it('挂载即拉取只读视图，每个渠道一张卡片：label + 启用状态', async () => {
    const wrapper = await mountPage()
    expect(getPaymentChannelSettings).toHaveBeenCalledTimes(1)
    const text = wrapper.text()
    expect(text).toContain('微信支付')
    expect(text).toContain('随行付（天阙）')
    expect(text).toContain('已启用')
    expect(text).toContain('未启用')
    expect(wrapper.vm.view).toEqual(VIEW)
    wrapper.unmount()
  })

  it('拉取失败进错误态并给出可重试文案，不渲染半份状态', async () => {
    getPaymentChannelSettings.mockRejectedValue(new Error('boom'))
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.vm.phase).toBe('error')
    expect(wrapper.vm.errorText).toContain('boom')
    expect(wrapper.vm.view).toBeNull()
    wrapper.unmount()
  })

  it('.env 片段逐字生成：注释行取字段说明，变量行值留空', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.envSnippet(VIEW.items[0])).toBe(
      '# 微信支付商户号\nWECHAT_MCH_ID=\n\n# 微信支付 APIv3 密钥（32 字节）\nWECHAT_API_V3_KEY=',
    )
    // 密钥类 maskedValue=null 也照常给出 KEY= 骨架：骨架不携带任何已配置的值
    expect(wrapper.vm.envSnippet(VIEW.items[1])).toBe('# 天阙备用渠道商户密钥\nTIANQUE_MERCHANT_KEY=')
    wrapper.unmount()
  })

  it('复制只写剪贴板，不回传服务端', async () => {
    const writeText = vi.fn(async () => undefined)
    Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true })
    const wrapper = await mountPage()
    const snippets = wrapper.vm.view.items.map((channel: never) => wrapper.vm.envSnippet(channel))
    const copyButton = wrapper.findAll('button').find((button) => button.text().includes('复制 .env 片段'))
    expect(copyButton, '页面上应有每个渠道的复制按钮').toBeDefined()
    // 测试桩件把 onClick 透传又 $emit 一遍（同一次点击可能触发两次处理器）：
    // 只断言"每一次写进剪贴板的都是某渠道的留空骨架"，次数不作为判据
    await copyButton!.trigger('click')
    await flushPromises()
    expect(writeText).toHaveBeenCalled()
    for (const call of writeText.mock.calls) {
      expect(snippets).toContain(call[0])
    }
    // 复制动作本身不产生任何 API 调用：页面只读，剪贴板是唯一的出口
    expect(getPaymentChannelSettings).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('环境变量口径说明原样在场（保险柜之外，部署环境仍是第一等配置面）', async () => {
    const wrapper = await mountPage()
    const html = wrapper.html()
    expect(html).toContain('环境变量状态区只读；凭据也可由平台管理员在下方「凭据保险柜」上传/更新，保存后立即生效且不回显明文。未使用保险柜时仍从部署环境读取变量。')
    wrapper.unmount()
  })

  it('无凭据管理权限的校管看到平台管理员提示，不渲染上传/启停按钮', async () => {
    permissionState.canManageVault = false
    const wrapper = await mountPage()
    const html = wrapper.html()
    expect(html).toContain('data-test="vault-no-manage-permission"')
    expect(html).toContain('当前账号没有凭据保险柜写权限')
    expect(wrapper.text()).not.toContain('上传/更新凭据')
    expect(wrapper.findAll('button').map(button => button.text())).not.toContain('启用收款')
    wrapper.unmount()
  })

  it('V119 运行时区：来源/启停/解密障碍如实渲染，密钥字段恒不回显', async () => {
    const wrapper = await mountPage()
    const text = wrapper.text()
    expect(text).toContain('收款中')            // WECHAT enabled
    expect(text).toContain('已停用')            // TIANQUE disabled
    expect(text).toContain('后台保险柜')        // source=DB
    expect(text).toContain('部署环境')          // source=ENV
    // 机密字段掩码恒 null：渲染为"已配置不展示"，绝不出现在页面文本
    expect(text).not.toContain('merchantPrivateKeyPem')
    wrapper.unmount()
  })

  it('上传对话框只写不读：提交走保存 API，成功后表单清空且刷新运行时状态', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      uploadForm: Record<string, string>
      openUpload: (channel: string) => void
      submitUpload: () => Promise<void>
    }
    vm.openUpload('WECHAT')
    vm.uploadForm.appId = 'wx-app-1'
    vm.uploadForm.reason = '更换商户号'
    savePaymentChannelConfig.mockResolvedValue({
      channel: 'WECHAT', enabled: true, source: 'DB', version: 2,
    })
    await vm.submitUpload()
    await flushPromises()

    expect(savePaymentChannelConfig).toHaveBeenCalledWith('WECHAT',
      expect.objectContaining({ appId: 'wx-app-1', reason: '更换商户号' }))
    // 只写不读：提交后表单立即清空（成功失败都清），已存材料不回显
    expect(vm.uploadForm.appId).toBe('')
    expect(vm.uploadForm.reason).toBe('')
    expect(getPaymentChannelRuntime).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('缺变更说明不提交：材料不离开浏览器（服务端审计要求 reason 2-200）', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      uploadForm: Record<string, string>
      openUpload: (channel: string) => void
      submitUpload: () => Promise<void>
    }
    vm.openUpload('TIANQUE')
    vm.uploadForm.orgId = '6047'
    await vm.submitUpload()
    expect(savePaymentChannelConfig).not.toHaveBeenCalled()
    expect(ElMessage.warning).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('停用走 disable API（两段确认 + 审计说明）；启用走 enable API', async () => {
    const wrapper = await mountPage()
    confirmMock.mockResolvedValue(undefined)
    promptMock.mockResolvedValue({ value: '渠道年检暂停' })
    disablePaymentChannel.mockResolvedValue({
      channel: 'WECHAT', enabled: false, source: 'DB', version: 3,
    })

    const vm = wrapper.vm as unknown as { toggle: (c: string, e: boolean) => Promise<void> }
    await vm.toggle('WECHAT', false)
    await flushPromises()
    expect(disablePaymentChannel).toHaveBeenCalledWith('WECHAT', '渠道年检暂停')
    expect(getPaymentChannelRuntime).toHaveBeenCalled()

    enablePaymentChannel.mockResolvedValue({
      channel: 'TIANQUE', enabled: true, source: 'ENV', version: 1,
    })
    promptMock.mockResolvedValue({ value: '恢复收款' })
    await vm.toggle('TIANQUE', true)
    await flushPromises()
    expect(enablePaymentChannel).toHaveBeenCalledWith('TIANQUE', '恢复收款')
    wrapper.unmount()
  })

  it('回调路由照服务端原文展示，不本地再编一份', async () => {
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('/api/v2/callbacks/wechat/pay')
    // 天阙渠道没有 callbacks：不渲染空壳小节
    const callbackLabels = VIEW.items[0].callbacks.map((callback) => callback.url)
    expect(wrapper.vm.view.items[0].callbacks.map((callback: { url: string }) => callback.url)).toEqual(callbackLabels)
    expect(wrapper.vm.view.items[1].callbacks).toBeUndefined()
    wrapper.unmount()
  })

  it('运行时区块拉取失败不再静默：错误相位渲染失败原因与重试按钮，重试成功后恢复', async () => {
    getPaymentChannelRuntime.mockRejectedValue(new Error('保险柜不可读'))
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.vm.runtimePhase).toBe('error')
    expect(wrapper.vm.runtimeError).toContain('保险柜不可读')
    const errorBlock = wrapper.find('[data-test="vault-runtime-error"]')
    expect(errorBlock.exists()).toBe(true)
    expect(errorBlock.text()).toContain('保险柜不可读')

    // 重试成功：回到 ready，错误块消失
    getPaymentChannelRuntime.mockResolvedValue(RUNTIME)
    const retryButton = errorBlock.findAll('button').find((b) => b.text().includes('重试'))
    expect(retryButton, '写权限者应能看到重试入口').toBeDefined()
    await retryButton!.trigger('click')
    await flushPromises()
    expect(wrapper.vm.runtimePhase).toBe('ready')
    expect(wrapper.vm.runtimeError).toBe('')
    expect(wrapper.find('[data-test="vault-runtime-error"]').exists()).toBe(false)
    wrapper.unmount()
  })
})
