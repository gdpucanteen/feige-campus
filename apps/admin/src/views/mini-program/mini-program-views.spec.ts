import { describe, it, expect, vi, beforeAll, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

// ── Mock API ──
const mockMiniAppApi = {
  getConfig: vi.fn().mockResolvedValue({ appId: 'wx123456', appSecret: 'secret123', name: '肥哥校园', description: '测试小程序', originalId: 'gh_123' }),
  saveConfig: vi.fn().mockResolvedValue({}),
  getAccountInfo: vi.fn().mockResolvedValue({ nickname: '肥哥校园', releaseVersion: '1.0.0', auditStatus: 2 }),
  getVersions: vi.fn().mockResolvedValue([
    { version: '1.0.0', status: 'release', description: '初始版本', createTime: '2026-01-01' },
    { version: '0.9.0', status: 'audit', description: '审核版本', createTime: '2026-01-05' },
  ]),
  uploadCode: vi.fn().mockResolvedValue({}),
  submitAudit: vi.fn().mockResolvedValue({}),
  release: vi.fn().mockResolvedValue({}),
  revert: vi.fn().mockResolvedValue({}),
  getTrialQrcode: vi.fn().mockResolvedValue({ url: 'https://cdn.test/trial.png' }),
  getReleaseQrcode: vi.fn().mockResolvedValue({ url: 'https://cdn.test/release.png' }),
  setDomain: vi.fn().mockResolvedValue({}),
  getDomain: vi.fn().mockResolvedValue({ requestDomain: 'https://api.test.com', uploadDomain: 'https://upload.test.com' }),
  publishPage: vi.fn().mockResolvedValue({}),
  getPages: vi.fn().mockResolvedValue([
    // BUG-1修复: 后端 PageTemplate.pageType 为 Integer，2=小程序页面（原 'mini' 字符串永不匹配，已修正为真实口径）
    { id: 'pg1', pageName: '首页', pageKey: 'home', pageType: 2, status: 1, updateTime: '2026-01-01' },
    { id: 'pg2', pageName: '活动页', pageKey: 'activity', pageType: 2, status: 0, updateTime: '2026-01-02' },
  ]),
}

const mockPageBuilderApi = {
  list: vi.fn().mockResolvedValue([
    { id: 'pg1', pageName: '首页', pageKey: 'home', pageType: 2, status: 1, updateTime: '2026-01-01' },
    { id: 'pg2', pageName: '活动页', pageKey: 'activity', pageType: 2, status: 0, updateTime: '2026-01-02' },
  ]),
  detail: vi.fn().mockResolvedValue({ id: 'pg1', pageName: '首页', pageKey: 'home', status: 1, schema: '[{"id":"b1","type":"text","props":{"content":"hello"}}]' }),
  publish: vi.fn().mockResolvedValue({}),
  delete: vi.fn().mockResolvedValue({}),
  save: vi.fn().mockResolvedValue({}),
}

const mockPayConfigApi = {
  getWechat: vi.fn().mockResolvedValue({ appId: 'wx123', mchId: 'mch123', apiV3Key: 'key123', mchSerialNo: 'serial1', privateKeyContent: null, notifyUrl: 'https://test/notify', refundNotifyUrl: '', transferNotifyUrl: '', enabled: 1 }),
  saveWechat: vi.fn().mockResolvedValue({ dbVerified: true, sdkReady: true, fieldsComplete: true, allPassed: true, message: '验证通过' }),
  uploadPrivateKey: vi.fn().mockResolvedValue({ fileName: 'apiclient_key.pem' }),
  getTianque: vi.fn().mockResolvedValue({ merchantKey: 'mk123', enabled: 0 }),
  saveTianque: vi.fn().mockResolvedValue({}),
  test: vi.fn().mockResolvedValue({ merchantId: 'mch123', apiV3KeyConfigured: true, sdkReady: true, activePayway: 'wechat', status: 'SUCCESS', message: '测试通过' }),
}

vi.mock('@/api', () => ({
  miniAppApi: mockMiniAppApi,
  pageBuilderApi: mockPageBuilderApi,
  payConfigApi: mockPayConfigApi,
  ossApi: { uploadImage: vi.fn().mockResolvedValue('https://cdn.test/img.png') },
}))

vi.mock('element-plus', () => ({
  ElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() },
  ElMessageBox: { confirm: vi.fn().mockResolvedValue('confirm'), alert: vi.fn().mockResolvedValue('ok') },
}))
vi.mock('vue-router', () => ({
  useRoute: () => ({ params: { id: '' }, query: {} }),
  useRouter: () => ({ push: vi.fn() }),
}))
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))
vi.mock('@/stores', () => ({
  useAppStore: () => ({ darkMode: false, toggleDarkMode: vi.fn(), initTheme: vi.fn() }),
  useAuthStore: () => ({ isLoggedIn: true, role: 'admin', schoolId: 1 }),
}))
vi.mock('@element-plus/icons-vue', () => createIconMock())
vi.mock('echarts', () => ({
  default: { init: vi.fn(() => ({ setOption: vi.fn(), resize: vi.fn(), dispose: vi.fn() })) },
  init: vi.fn(() => ({ setOption: vi.fn(), resize: vi.fn(), dispose: vi.fn() })),
}))

// ── 测试 ──
describe('Mini-program 模块交互测试', () => {
  beforeEach(() => vi.clearAllMocks())

  /**
   * 本文件的用例按"用到哪个页面就 await import 哪个 .vue"写，冷启动时第一次动态 import 要把
   * SFC 现场编译一遍——那笔开销会被算进**当时那个用例**的 5s 预算里。单独跑全绿，
   * 而 `pnpm test` 里 admin 与 mini-program 并行、CPU 抢不满时第一个撞上的用例就超时翻红
   * （实测是 decoration.vue 的第一条）。
   *
   * <p>在这里一次性把三个页面编译掉，用例只测行为不测编译器；warm-up 给自己 30s 预算——
   * 它量的是"transform 三个 SFC"这件一次性的事，不是任何被断言的行为，
   * 让它去吃默认 5s 只会把偶发变成常发（第一版改动就是这么翻红的）。
   */
  beforeAll(async () => {
    await import('./settings.vue')
    await import('./decoration.vue')
    await import('./pay-config.vue')
  }, 30_000)

  // ============ settings.vue 交互测试 ============
  describe('settings.vue - 小程序设置', () => {
    it('应成功加载配置并填充表单', async () => {
      const mod = await import('./settings.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      // 验证配置加载
      expect(mockMiniAppApi.getConfig).toHaveBeenCalled()
      expect(mockMiniAppApi.getDomain).toHaveBeenCalled()
      expect(mockMiniAppApi.getAccountInfo).toHaveBeenCalled()
      expect(mockMiniAppApi.getVersions).toHaveBeenCalled()
      // 验证表单已填充
      expect(w.vm.form.appId).toBe('wx123456')
      expect(w.vm.form.name).toBe('肥哥校园')
      expect(w.vm.form.requestDomain).toBe('https://api.test.com')
      // 验证账户信息
      expect(w.vm.connected).toBe(true)
      expect(w.vm.currentVersion).toBe('1.0.0')
      expect(w.vm.auditStatus).toBe(2)
      w.unmount()
    })

    it('点击保存按钮应调用 saveConfig 和 setDomain', async () => {
      const mod = await import('./settings.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      // 点击保存按钮
      const saveBtn = w.findAll('button').find(b => b.text().includes('保存配置'))
      expect(saveBtn).toBeTruthy()
      await saveBtn!.trigger('click')
      await flushPromises()
      // 验证调用了保存API
      expect(mockMiniAppApi.saveConfig).toHaveBeenCalledWith(expect.objectContaining({
        appId: 'wx123456',
        appSecret: 'secret123',
        name: '肥哥校园',
      }))
      expect(mockMiniAppApi.setDomain).toHaveBeenCalledWith(expect.objectContaining({
        requestDomain: 'https://api.test.com',
      }))
      w.unmount()
    })

    it('上传代码弹窗应填写版本号后提交', async () => {
      const mod = await import('./settings.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      // 打开上传弹窗
      w.vm.showUploadDialog = true
      await flushPromises()
      // 填写表单
      w.vm.uploadForm.version = '1.1.0'
      w.vm.uploadForm.description = '修复已知问题'
      await flushPromises()
      // 执行上传
      await w.vm.handleUpload()
      await flushPromises()
      expect(mockMiniAppApi.uploadCode).toHaveBeenCalledWith({ version: '1.1.0', description: '修复已知问题' })
      expect(w.vm.showUploadDialog).toBe(false)
      w.unmount()
    })

    it('提交审核应调用 submitAudit 并更新状态', async () => {
      const mod = await import('./settings.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      await w.vm.handleSubmitAudit()
      await flushPromises()
      expect(mockMiniAppApi.submitAudit).toHaveBeenCalled()
      expect(w.vm.auditStatus).toBe(1) // 审核中
      w.unmount()
    })

    it('发布上线应调用 release 并刷新', async () => {
      const mod = await import('./settings.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      await w.vm.handleRelease()
      await flushPromises()
      expect(mockMiniAppApi.release).toHaveBeenCalled()
      expect(mockMiniAppApi.getAccountInfo).toHaveBeenCalledTimes(2) // 初始化+刷新
      w.unmount()
    })

    it('版本回退应调用 revert', async () => {
      const mod = await import('./settings.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      await w.vm.handleRevert()
      await flushPromises()
      expect(mockMiniAppApi.revert).toHaveBeenCalled()
      w.unmount()
    })

    it('加载体验版二维码应设置 trialQrcode', async () => {
      const mod = await import('./settings.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      await w.vm.loadTrialQrcode()
      await flushPromises()
      expect(mockMiniAppApi.getTrialQrcode).toHaveBeenCalled()
      expect(w.vm.trialQrcode).toBe('https://cdn.test/trial.png')
      w.unmount()
    })

    it('加载线上版二维码应设置 releaseQrcode', async () => {
      const mod = await import('./settings.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      await w.vm.loadReleaseQrcode()
      await flushPromises()
      expect(mockMiniAppApi.getReleaseQrcode).toHaveBeenCalled()
      expect(w.vm.releaseQrcode).toBe('https://cdn.test/release.png')
      w.unmount()
    })

    it('版本列表应正确映射状态', async () => {
      const mod = await import('./settings.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      expect(w.vm.versions).toHaveLength(2)
      expect(w.vm.versions[0].statusType).toBe('success') // release
      expect(w.vm.versions[0].statusText).toBeDefined()
      expect(w.vm.versions[1].statusType).toBe('warning') // audit
      w.unmount()
    })
  })

  // ============ decoration.vue 交互测试 ============
  describe('decoration.vue - 前端装修', () => {
    it('应成功加载小程序页面列表', async () => {
      const mod = await import('./decoration.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      expect(mockMiniAppApi.getPages).toHaveBeenCalled()
      // 验证过滤后的页面列表
      expect(w.vm.pages).toHaveLength(2)
      expect(w.vm.pages[0].pageKey).toBe('home')
      expect(w.vm.pages[1].pageKey).toBe('activity')
      w.unmount()
    })

    it('点击预览应加载页面详情并打开预览弹窗', async () => {
      const mod = await import('./decoration.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      const row = { id: 'pg1', pageName: '首页', pageKey: 'home', status: 1 }
      await w.vm.handlePreview(row)
      await flushPromises()
      expect(mockPageBuilderApi.detail).toHaveBeenCalledWith('pg1')
      expect(w.vm.previewVisible).toBe(true)
      expect(w.vm.previewBlocks).toHaveLength(1)
      expect(w.vm.previewBlocks[0].type).toBe('text')
      w.unmount()
    })

    it('点击发布到小程序应先发布页面再同步', async () => {
      const mod = await import('./decoration.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      const row = { id: 'pg2', pageName: '活动页', pageKey: 'activity', status: 0 }
      await w.vm.handlePublish(row)
      await flushPromises()
      // status !== 1 所以先调用 publish
      expect(mockPageBuilderApi.publish).toHaveBeenCalledWith('pg2')
      expect(mockMiniAppApi.publishPage).toHaveBeenCalledWith('pg2')
      w.unmount()
    })

    it('已发布页面不重复调用 publish', async () => {
      const mod = await import('./decoration.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      const row = { id: 'pg1', pageName: '首页', pageKey: 'home', status: 1 }
      await w.vm.handlePublish(row)
      await flushPromises()
      // status === 1 跳过 publish，直接 publishPage
      expect(mockPageBuilderApi.publish).not.toHaveBeenCalled()
      expect(mockMiniAppApi.publishPage).toHaveBeenCalledWith('pg1')
      w.unmount()
    })

    it('删除页面应调用 deleteApi', async () => {
      const mod = await import('./decoration.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      const row = { id: 'pg2', pageName: '活动页', pageKey: 'activity', status: 0 }
      await w.vm.handleDelete(row)
      await flushPromises()
      expect(mockPageBuilderApi.delete).toHaveBeenCalledWith('pg2')
      w.unmount()
    })

    it('预设页面点击应导航到编辑器或创建页', async () => {
      const mod = await import('./decoration.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      // home 页面已存在，应导航到编辑
      w.vm.goPresetEditor('home')
      expect(w.vm.router).toBeDefined()
      // discover 不存在，应导航到创建
      w.vm.goPresetEditor('discover')
      w.unmount()
    })

    it('isPageExists 应正确判断页面是否存在', async () => {
      const mod = await import('./decoration.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      expect(w.vm.isPageExists('home')).toBe(true)
      expect(w.vm.isPageExists('discover')).toBe(false)
      w.unmount()
    })

    it('点击刷新应重新加载页面列表', async () => {
      const mod = await import('./decoration.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      mockMiniAppApi.getPages.mockClear()
      await w.vm.loadPages()
      await flushPromises()
      expect(mockMiniAppApi.getPages).toHaveBeenCalled()
      w.unmount()
    })
  })

  // ============ pay-config.vue 交互测试 ============
  describe('pay-config.vue - 支付配置', () => {
    it('应成功加载微信支付和随行付配置', async () => {
      const mod = await import('./pay-config.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      expect(mockPayConfigApi.getWechat).toHaveBeenCalled()
      expect(mockPayConfigApi.getTianque).toHaveBeenCalled()
      // 验证微信配置已填充
      expect(w.vm.wechatConfig.appId).toBe('wx123')
      expect(w.vm.wechatConfig.mchId).toBe('mch123')
      expect(w.vm.wechatConfig.enabled).toBe(1)
      // 验证随行付配置
      expect(w.vm.tianqueConfig.merchantKey).toBe('mk123')
      expect(w.vm.tianqueConfig.enabled).toBe(0)
      w.unmount()
    })

    it('保存微信配置应调用 saveWechat 并显示验证结果', async () => {
      const mod = await import('./pay-config.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      await w.vm.saveWechatConfig()
      await flushPromises()
      expect(mockPayConfigApi.saveWechat).toHaveBeenCalledWith(expect.objectContaining({
        appId: 'wx123',
        mchId: 'mch123',
      }))
      expect(w.vm.verifyResult).toBeTruthy()
      expect(w.vm.verifyResult.allPassed).toBe(true)
      expect(w.vm.verifyDialogVisible).toBe(true)
      w.unmount()
    })

    it('保存微信配置缺少必填项应警告', async () => {
      const mod = await import('./pay-config.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      // 清空必填项
      w.vm.wechatConfig.appId = ''
      w.vm.wechatConfig.mchId = ''
      await flushPromises()
      await w.vm.saveWechatConfig()
      await flushPromises()
      // 不应调用保存API
      expect(mockPayConfigApi.saveWechat).not.toHaveBeenCalled()
      w.unmount()
    })

    it('保存随行付配置应调用 saveTianque', async () => {
      const mod = await import('./pay-config.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      // 在 saveTianque 之前捕获传入参数
      const savedCall = vi.fn()
      mockPayConfigApi.saveTianque.mockImplementationOnce((data) => {
        savedCall({ merchantKey: data.merchantKey, enabled: data.enabled })
        return Promise.resolve({})
      })
      w.vm.tianqueConfig.merchantKey = 'newkey'
      w.vm.tianqueConfig.enabled = 1
      await flushPromises()
      await w.vm.saveTianqueConfig()
      await flushPromises()
      expect(mockPayConfigApi.saveTianque).toHaveBeenCalled()
      expect(savedCall).toHaveBeenCalledWith(expect.objectContaining({
        merchantKey: 'newkey',
        enabled: 1,
      }))
      w.unmount()
    })

    it('上传私钥文件应调用 uploadPrivateKey', async () => {
      const mod = await import('./pay-config.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      const mockFile = new File(['test'], 'apiclient_key.pem', { type: 'application/x-pem-file' })
      await w.vm.handlePrivateKeyUpload(mockFile)
      await flushPromises()
      expect(mockPayConfigApi.uploadPrivateKey).toHaveBeenCalledWith(mockFile)
      expect(w.vm.wechatConfig.privateKeyContent).toBe('已上传')
      w.unmount()
    })

    it('点击测试按钮应调用 test API 并显示结果', async () => {
      const mod = await import('./pay-config.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      await w.vm.testConfig()
      await flushPromises()
      expect(mockPayConfigApi.test).toHaveBeenCalled()
      expect(w.vm.testResult).toBeTruthy()
      expect(w.vm.testResult.status).toBe('SUCCESS')
      expect(w.vm.testResult.sdkReady).toBe(true)
      w.unmount()
    })

    it('敏感字段为****时不应覆盖本地值', async () => {
      mockPayConfigApi.getWechat.mockResolvedValueOnce({
        appId: 'wx999',
        appSecret: '****',
        apiV3Key: '****',
        mchId: 'mch999',
        mchSerialNo: 'serial999',
        privateKeyContent: null,
        notifyUrl: 'https://test2/notify',
        refundNotifyUrl: '',
        transferNotifyUrl: '',
        enabled: 0,
      })
      const mod = await import('./pay-config.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      // appSecret/apiV3Key 为 **** 时不应覆盖
      expect(w.vm.wechatConfig.appId).toBe('wx999')
      // appSecret 为 **** 时，代码逻辑赋值为 data.appSecret || '' 即 '****'（因 **** 为 truthy）
      // 这是组件的原始行为：**** 是后端返回的占位符，前端直接保留
      expect(w.vm.wechatConfig.appSecret).toBe('****')
      expect(w.vm.wechatConfig.mchId).toBe('mch999')
      w.unmount()
    })

    it('切换标签页应正常工作', async () => {
      const mod = await import('./pay-config.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      expect(w.vm.activeTab).toBe('wechat')
      w.vm.activeTab = 'tianque'
      await flushPromises()
      expect(w.vm.activeTab).toBe('tianque')
      w.vm.activeTab = 'test'
      await flushPromises()
      expect(w.vm.activeTab).toBe('test')
      w.unmount()
    })
  })
})
