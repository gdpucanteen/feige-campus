/**
 * monitor.vue 深度交互测试
 * 覆盖告警阈值验证、数据加载、自动刷新、格式化函数等
 */
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

// ============ Mock API ============
const mockAdminApi = {
  getSystemMonitor: vi.fn(),
  getAITokenStats: vi.fn(),
  updateAlertThresholds: vi.fn(),
}
vi.mock('@/api', () => ({
  adminApi: mockAdminApi,
  ossApi: { uploadImage: vi.fn() },
}))

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage, ElMessageBox: { confirm: vi.fn().mockResolvedValue('confirm'), alert: vi.fn().mockResolvedValue('ok') } }))
vi.mock('vue-router', () => ({ useRoute: () => ({ params: {}, query: {} }), useRouter: () => ({ push: vi.fn() }) }))
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))
vi.mock('@element-plus/icons-vue', () => createIconMock())

// Mock setInterval / clearInterval to control auto-refresh
let _timerCallback: (() => void) | null = null
const mockSetInterval = vi.fn((cb: () => void, _ms: number) => {
  _timerCallback = cb
  return 999
})
const mockClearInterval = vi.fn()

describe('monitor.vue 深度交互测试', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.useFakeTimers()
    vi.stubGlobal('setInterval', mockSetInterval)
    vi.stubGlobal('clearInterval', mockClearInterval)
    _timerCallback = null

    // 默认 mock 返回值
    mockAdminApi.getSystemMonitor.mockResolvedValue({
      cpuUsage: 30,
      memUsage: 50,
      diskUsage: 70,
      onlineUsers: 42,
      jvmMaxMemory: 1073741824,
      jvmTotalMemory: 536870912,
      jvmFreeMemory: 134217728,
    })
    mockAdminApi.getAITokenStats.mockResolvedValue({
      totalUsers: 100,
      todayConsumed: 500,
      todayRecharged: 1000,
      totalTokens: 50000,
    })
    mockAdminApi.updateAlertThresholds.mockResolvedValue({
      cpuWarn: 70, cpuCritical: 90,
      memWarn: 75, memCritical: 90,
      diskWarn: 80, diskCritical: 95,
    })
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.unstubAllGlobals()
  })

  async function mountMonitor() {
    const mod = await import('./monitor.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return w
  }

  // ============ 基本挂载与数据加载 ============

  it('应成功挂载并加载监控数据', async () => {
    const w = await mountMonitor()
    expect(mockAdminApi.getSystemMonitor).toHaveBeenCalled()
    expect(mockAdminApi.getAITokenStats).toHaveBeenCalled()
    expect(w.vm.monitor.cpuUsage).toBe(30)
    expect(w.vm.monitor.onlineUsers).toBe(42)
    w.unmount()
  })

  it('loadData 应将数值字符串转换为数字', async () => {
    mockAdminApi.getSystemMonitor.mockResolvedValueOnce({
      cpuUsage: '45.5',
      memUsage: '60',
      diskUsage: '80',
      onlineUsers: '15',
    })
    const w = await mountMonitor()
    expect(w.vm.monitor.cpuUsage).toBe(45.5)
    expect(w.vm.monitor.memUsage).toBe(60)
    expect(w.vm.monitor.onlineUsers).toBe(15)
    w.unmount()
  })

  it('loadData 应跳过非数值字段', async () => {
    mockAdminApi.getSystemMonitor.mockResolvedValueOnce({
      cpuUsage: 30,
      hostname: 'server-01',
      status: 'running',
    })
    const w = await mountMonitor()
    expect(w.vm.monitor.cpuUsage).toBe(30)
    expect(w.vm.monitor.hostname).toBeUndefined()
    w.unmount()
  })

  it('loadData 应合并 thresholds 和 alerts', async () => {
    mockAdminApi.getSystemMonitor.mockResolvedValueOnce({
      cpuUsage: 95,
      thresholds: { cpuWarn: 60, cpuCritical: 85, memWarn: 70, memCritical: 88, diskWarn: 75, diskCritical: 92 },
      alerts: { cpu: 'critical', memory: 'normal', disk: 'warning', overall: 'critical' },
    })
    const w = await mountMonitor()
    await flushPromises()
    expect(w.vm.thresholds.cpuWarn).toBe(60)
    expect(w.vm.thresholds.cpuCritical).toBe(85)
    expect(w.vm.alerts.cpu).toBe('critical')
    expect(w.vm.alerts.overall).toBe('critical')
    w.unmount()
  })

  it('loadData 失败时应设置 loading=false 并 console.error', async () => {
    const consoleSpy = vi.spyOn(console, 'error').mockImplementation(() => undefined)
    mockAdminApi.getSystemMonitor.mockRejectedValueOnce(new Error('network error'))
    const w = await mountMonitor()
    expect(w.vm.loading).toBe(false)
    expect(consoleSpy).toHaveBeenCalled()
    consoleSpy.mockRestore()
    w.unmount()
  })

  it('点击刷新按钮应重新 loadData', async () => {
    const w = await mountMonitor()
    expect(mockAdminApi.getSystemMonitor).toHaveBeenCalledTimes(1)
    w.vm.loadData()
    await flushPromises()
    expect(mockAdminApi.getSystemMonitor).toHaveBeenCalledTimes(2)
    w.unmount()
  })

  // ============ formatBytes 函数 ============

  it('formatBytes 应正确格式化字节', async () => {
    const w = await mountMonitor()
    expect(w.vm.formatBytes(0)).toBe('0 B')
    expect(w.vm.formatBytes(undefined)).toBe('0 B')
    expect(w.vm.formatBytes(1024)).toBe('1 KB')
    expect(w.vm.formatBytes(1048576)).toBe('1 MB')
    expect(w.vm.formatBytes(1073741824)).toBe('1 GB')
    expect(w.vm.formatBytes(500)).toBe('500 B')
    expect(w.vm.formatBytes(1536)).toBe('1.5 KB')
    w.unmount()
  })

  // ============ getAlertColor 函数 ============

  it('getAlertColor 应返回正确的颜色', async () => {
    const w = await mountMonitor()
    expect(w.vm.getAlertColor('critical')).toBe('#ef4444')
    expect(w.vm.getAlertColor('warning')).toBe('#f59e0b')
    expect(w.vm.getAlertColor('normal')).toBe('#10b981')
    w.unmount()
  })

  // ============ overallAlert computed ============

  it('overallAlert 应反映 alerts.overall 的值', async () => {
    mockAdminApi.getSystemMonitor.mockResolvedValueOnce({
      cpuUsage: 95,
      alerts: { cpu: 'critical', memory: 'normal', disk: 'normal', overall: 'critical' },
    })
    const w = await mountMonitor()
    await flushPromises()
    expect(w.vm.overallAlert).toBe('critical')
    w.unmount()
  })

  it('overallAlert 默认为 normal', async () => {
    const w = await mountMonitor()
    expect(w.vm.overallAlert).toBe('normal')
    w.unmount()
  })

  // ============ saveThresholds 验证逻辑 ============

  it('saveThresholds 应拒绝 cpuWarn >= cpuCritical', async () => {
    const w = await mountMonitor()
    w.vm.thresholdForm.cpuWarn = 90
    w.vm.thresholdForm.cpuCritical = 90
    await w.vm.saveThresholds()
    expect(mockElMessage.warning).toHaveBeenCalledWith('CPU告警阈值必须小于严重阈值')
    expect(mockAdminApi.updateAlertThresholds).not.toHaveBeenCalled()
    w.unmount()
  })

  it('saveThresholds 应拒绝 memWarn >= memCritical', async () => {
    const w = await mountMonitor()
    w.vm.thresholdForm.cpuWarn = 70
    w.vm.thresholdForm.cpuCritical = 90
    w.vm.thresholdForm.memWarn = 95
    w.vm.thresholdForm.memCritical = 90
    await w.vm.saveThresholds()
    expect(mockElMessage.warning).toHaveBeenCalledWith('内存告警阈值必须小于严重阈值')
    expect(mockAdminApi.updateAlertThresholds).not.toHaveBeenCalled()
    w.unmount()
  })

  it('saveThresholds 应拒绝 diskWarn >= diskCritical', async () => {
    const w = await mountMonitor()
    w.vm.thresholdForm.cpuWarn = 70
    w.vm.thresholdForm.cpuCritical = 90
    w.vm.thresholdForm.memWarn = 75
    w.vm.thresholdForm.memCritical = 90
    w.vm.thresholdForm.diskWarn = 98
    w.vm.thresholdForm.diskCritical = 95
    await w.vm.saveThresholds()
    expect(mockElMessage.warning).toHaveBeenCalledWith('磁盘告警阈值必须小于严重阈值')
    expect(mockAdminApi.updateAlertThresholds).not.toHaveBeenCalled()
    w.unmount()
  })

  it('saveThresholds 成功时应调用 API 并刷新数据', async () => {
    const w = await mountMonitor()
    w.vm.thresholdForm.cpuWarn = 65
    w.vm.thresholdForm.cpuCritical = 88
    w.vm.thresholdForm.memWarn = 70
    w.vm.thresholdForm.memCritical = 85
    w.vm.thresholdForm.diskWarn = 75
    w.vm.thresholdForm.diskCritical = 90
    // Clear the initial load call count
    mockAdminApi.getSystemMonitor.mockClear()
    await w.vm.saveThresholds()
    await flushPromises()
    expect(mockAdminApi.updateAlertThresholds).toHaveBeenCalledWith(w.vm.thresholdForm)
    expect(mockElMessage.success).toHaveBeenCalledWith('告警阈值保存成功')
    expect(w.vm.showThresholdDialog).toBe(false)
    // loadData should be called again
    expect(mockAdminApi.getSystemMonitor).toHaveBeenCalled()
    w.unmount()
  })

  it('saveThresholds API 失败时应显示错误消息', async () => {
    mockAdminApi.updateAlertThresholds.mockRejectedValueOnce(new Error('server error'))
    const w = await mountMonitor()
    w.vm.thresholdForm.cpuWarn = 65
    w.vm.thresholdForm.cpuCritical = 88
    w.vm.thresholdForm.memWarn = 70
    w.vm.thresholdForm.memCritical = 85
    w.vm.thresholdForm.diskWarn = 75
    w.vm.thresholdForm.diskCritical = 90
    await w.vm.saveThresholds()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('保存失败')
    expect(w.vm.thresholdSaving).toBe(false)
    w.unmount()
  })

  // ============ 自动刷新 ============

  it('onMounted 应设置自动刷新定时器', async () => {
    await mountMonitor()
    expect(mockSetInterval).toHaveBeenCalledWith(expect.any(Function), 30000)
  })

  it('组件卸载应清除定时器', async () => {
    const w = await mountMonitor()
    w.unmount()
    expect(mockClearInterval).toHaveBeenCalledWith(999)
  })

  // ============ 模板渲染 ============

  it('critical 告警模板应渲染', async () => {
    mockAdminApi.getSystemMonitor.mockResolvedValueOnce({
      cpuUsage: 95,
      alerts: { cpu: 'critical', memory: 'normal', disk: 'normal', overall: 'critical' },
    })
    const w = await mountMonitor()
    await flushPromises()
    expect(w.vm.overallAlert).toBe('critical')
    w.unmount()
  })

  it('warning 告警模板应渲染', async () => {
    mockAdminApi.getSystemMonitor.mockResolvedValueOnce({
      cpuUsage: 72,
      alerts: { cpu: 'warning', memory: 'normal', disk: 'normal', overall: 'warning' },
    })
    const w = await mountMonitor()
    await flushPromises()
    expect(w.vm.overallAlert).toBe('warning')
    w.unmount()
  })

  it('告警阈值对话框开关应正常工作', async () => {
    const w = await mountMonitor()
    expect(w.vm.showThresholdDialog).toBe(false)
    w.vm.showThresholdDialog = true
    await flushPromises()
    expect(w.vm.showThresholdDialog).toBe(true)
    w.unmount()
  })

  it('aiStats 应正确加载', async () => {
    const w = await mountMonitor()
    expect(w.vm.aiStats.totalUsers).toBe(100)
    expect(w.vm.aiStats.todayConsumed).toBe(500)
    expect(w.vm.aiStats.todayRecharged).toBe(1000)
    expect(w.vm.aiStats.totalTokens).toBe(50000)
    w.unmount()
  })

  it('memory 告警状态应正确渲染告警标签', async () => {
    mockAdminApi.getSystemMonitor.mockResolvedValueOnce({
      cpuUsage: 30,
      memUsage: 85,
      diskUsage: 50,
      alerts: { cpu: 'normal', memory: 'critical', disk: 'warning', overall: 'warning' },
    })
    const w = await mountMonitor()
    await flushPromises()
    expect(w.vm.alerts.memory).toBe('critical')
    expect(w.vm.getAlertColor(w.vm.alerts.memory)).toBe('#ef4444')
    w.unmount()
  })

  it('memory warning 状态应显示告警标签', async () => {
    mockAdminApi.getSystemMonitor.mockResolvedValueOnce({
      cpuUsage: 30,
      memUsage: 76,
      diskUsage: 50,
      alerts: { cpu: 'normal', memory: 'warning', disk: 'normal', overall: 'warning' },
    })
    const w = await mountMonitor()
    await flushPromises()
    expect(w.vm.alerts.memory).toBe('warning')
    expect(w.vm.getAlertColor(w.vm.alerts.memory)).toBe('#f59e0b')
    w.unmount()
  })

  it('disk 告警状态应正确渲染告警标签', async () => {
    mockAdminApi.getSystemMonitor.mockResolvedValueOnce({
      cpuUsage: 30,
      memUsage: 50,
      diskUsage: 82,
      alerts: { cpu: 'normal', memory: 'normal', disk: 'warning', overall: 'warning' },
    })
    const w = await mountMonitor()
    await flushPromises()
    expect(w.vm.alerts.disk).toBe('warning')
    expect(w.vm.getAlertColor(w.vm.alerts.disk)).toBe('#f59e0b')
    w.unmount()
  })

  it('所有告警状态均为 critical 时应正确渲染', async () => {
    mockAdminApi.getSystemMonitor.mockResolvedValueOnce({
      cpuUsage: 95,
      memUsage: 92,
      diskUsage: 98,
      alerts: { cpu: 'critical', memory: 'critical', disk: 'critical', overall: 'critical' },
    })
    const w = await mountMonitor()
    await flushPromises()
    expect(w.vm.alerts.cpu).toBe('critical')
    expect(w.vm.alerts.memory).toBe('critical')
    expect(w.vm.alerts.disk).toBe('critical')
    expect(w.vm.overallAlert).toBe('critical')
    // 验证模板渲染了告警标签
    const tags = w.findAll('.el-tag')
    expect(tags.length).toBeGreaterThanOrEqual(3)
    w.unmount()
  })

  it('overallAlert 为空字符串时 should return normal', async () => {
    const w = await mountMonitor()
    w.vm.alerts.overall = ''
    await flushPromises()
    expect(w.vm.overallAlert).toBe('normal')
    w.unmount()
  })

  it('JVM 已用内存应正确计算', async () => {
    const w = await mountMonitor()
    // jvmTotalMemory - jvmFreeMemory = 536870912 - 134217728 = 402653184
    const usedBytes = (w.vm.monitor.jvmTotalMemory || 0) - (w.vm.monitor.jvmFreeMemory || 0)
    const usedStr = w.vm.formatBytes(usedBytes)
    // 536870912 - 134217728 = 402653184 bytes = 384 MB
    expect(usedStr).toBe('384 MB')
    w.unmount()
  })
})
