<template>
  <div>
    <div class="page-header">
      <h2>{{ t('系统配置') }}</h2>
    </div>
    <el-tabs
      v-model="activeTab"
      tab-position="left"
    >
      <el-tab-pane
        :label="t('基本配置')"
        name="basic"
      >
        <el-form
          label-width="160px"
          style="max-width: 600px"
        >
          <el-form-item :label="t('系统名称')">
            <el-input v-model="config.systemName" />
          </el-form-item>
<el-form-item :label="t('系统版本')">
          <el-input
            v-model="config.version"
            disabled
          />
        </el-form-item>
          <el-form-item :label="t('客服QQ')">
            <el-input v-model="config.qq" />
          </el-form-item>
          <el-form-item :label="t('客服微信')">
            <el-input v-model="config.wechat" />
          </el-form-item>
          <el-form-item :label="t('联系电话')">
            <el-input v-model="config.phone" />
          </el-form-item>
          <el-form-item :label="t('系统Logo')">
            <ImageUpload v-model="config.logo" />
          </el-form-item>
          <el-form-item>
            <el-button
              type="primary"
              :loading="saving"
              @click="handleSave"
            >{{ t('保存配置') }}</el-button>
          </el-form-item>
        </el-form>
      </el-tab-pane>
      <el-tab-pane
        :label="t('安全配置')"
        name="security"
      >
        <el-form
          label-width="160px"
          style="max-width: 600px"
        >
          <el-form-item :label="t('登录失败锁定')">
            <el-switch v-model="config.loginLock" />
          </el-form-item>
          <el-form-item :label="t('最大失败次数')">
            <el-input-number
              v-model="config.maxLoginFail"
              :min="3"
              :max="10"
            />
          </el-form-item>
          <el-form-item :label="t('Token有效期(分钟)')">
            <el-input-number
              v-model="config.tokenExpire"
              :min="30"
            />
          </el-form-item>
          <el-form-item :label="t('IP白名单')">
            <el-input
              v-model="config.ipWhitelist"
              type="textarea"
              :rows="3"
              :placeholder="t('每行一个IP')"
            />
          </el-form-item>
          <!-- V61: 密保问题自助设置 — 忘记密码免短信校验凭据 -->
          <el-divider content-position="left">{{ t('密保问题（用于忘记密码找回）') }}</el-divider>
          <el-form-item :label="t('密保问题1')">
            <el-input
              v-model="secForm.question1"
              :placeholder="t('例如：我的小学在哪里')"
              maxlength="100"
              show-word-limit
            />
          </el-form-item>
          <el-form-item :label="t('密保答案1')">
            <el-input
              v-model="secForm.answer1"
              type="password"
              :placeholder="secForm.question1 ? t('输入新答案') : t('尚未设置，输入即生效')"
              show-password
              autocomplete="off"
            />
          </el-form-item>
          <el-form-item :label="t('密保问题2')">
            <el-input
              v-model="secForm.question2"
              :placeholder="t('例如：我最好的朋友叫什么')"
              maxlength="100"
              show-word-limit
            />
          </el-form-item>
          <el-form-item :label="t('密保答案2')">
            <el-input
              v-model="secForm.answer2"
              type="password"
              :placeholder="secForm.question2 ? t('输入新答案') : t('尚未设置，输入即生效')"
              show-password
              autocomplete="off"
            />
          </el-form-item>
          <el-form-item :label="t('当前密码（确认身份）')">
            <el-input
              v-model="secCurrentPassword"
              type="password"
              :placeholder="t('修改密保需输入当前密码')"
              show-password
              autocomplete="current-password"
            />
          </el-form-item>
          <el-form-item>
            <el-button
              type="primary"
              :loading="secSaving"
              @click="handleSaveSecurityQuestions"
            >{{ t('保存密保问题') }}</el-button>
          </el-form-item>
          <el-form-item>
            <el-button
              type="primary"
              :loading="saving"
              @click="handleSave"
            >{{ t('保存配置') }}</el-button>
          </el-form-item>
        </el-form>
      </el-tab-pane>
      <el-tab-pane
        :label="t('AI配置')"
        name="ai"
      >
        <el-form
          label-width="160px"
          style="max-width: 600px"
        >
          <el-form-item :label="t('AI开关')">
            <el-switch v-model="config.aiEnabled" />
          </el-form-item>
          <el-form-item :label="t('模型')">
            <el-input v-model="config.aiModel" />
          </el-form-item>
          <el-form-item label="API Key">
            <el-input
              v-model="config.aiApiKey"
              type="password"
              show-password
              :placeholder="t('留空表示不修改当前Key')"
            />
            <el-text type="info" size="small">{{ t('已存 Key 不会回显；留空保存时保留服务器当前 Key，输入新值后经编码传输保存') }}</el-text>
          </el-form-item>
          <el-form-item :label="t('每日Token限制')">
            <el-input-number
              v-model="config.aiTokenLimit"
              :min="0"
            />
          </el-form-item>
          <el-form-item>
            <el-button
              type="primary"
              :loading="saving"
              @click="handleSave"
            >{{ t('保存配置') }}</el-button>
          </el-form-item>
        </el-form>
      </el-tab-pane>
      <el-tab-pane
        :label="t('系统监控')"
        name="monitor"
      >
        <el-alert
          v-if="configAlerts.overall === 'critical'"
          :title="t('严重告警：系统资源超过临界阈值！')"
          type="error"
          show-icon
          :closable="false"
          style="margin-bottom: 16px"
        />
        <el-alert
          v-else-if="configAlerts.overall === 'warning'"
          :title="t('警告：部分资源超过告警阈值')"
          type="warning"
          show-icon
          :closable="false"
          style="margin-bottom: 16px"
        />
        <el-row
          v-loading="monitorLoading"
          :gutter="16"
        >
          <el-col :span="6">
            <el-card shadow="hover">
              <el-statistic
                :title="t('CPU使用率')"
                :value="monitor.cpuUsage || 0"
                suffix="%"
                :value-style="{ color: getMonitorAlertColor(configAlerts.cpu) }"
              />
            </el-card>
          </el-col>
          <el-col :span="6">
            <el-card shadow="hover">
              <el-statistic
                :title="t('内存使用率')"
                :value="monitor.memUsage || monitor.memoryUsage || 0"
                suffix="%"
                :value-style="{ color: getMonitorAlertColor(configAlerts.memory) }"
              />
            </el-card>
          </el-col>
          <el-col :span="6">
            <el-card shadow="hover">
              <el-statistic
                :title="t('磁盘使用率')"
                :value="monitor.diskUsage || 0"
                suffix="%"
                :value-style="{ color: getMonitorAlertColor(configAlerts.disk) }"
              />
            </el-card>
          </el-col>
          <el-col :span="6">
            <el-card shadow="hover">
              <el-statistic
                :title="t('在线用户')"
                :value="monitor.onlineUsers || 0"
              />
            </el-card>
          </el-col>
        </el-row>
        <div style="margin-top: 16px">
          <el-button
            :icon="Refresh"
            :loading="monitorLoading"
            @click="loadMonitor"
          >{{ t('刷新') }}</el-button>
        </div>
      </el-tab-pane>
      <!-- 修复V5: BbsConfig 管理页面 -->
      <el-tab-pane
        :label="t('BBS配置')"
        name="bbsconfig"
      >
        <div style="margin-bottom: 16px">
          <el-input
            v-model="bbsConfigFilter.schoolId"
            :placeholder="t('学校ID (留空=全站默认)')"
            style="width: 200px; margin-right: 8px"
            clearable
          />
          <el-button
            type="primary"
            @click="loadBbsConfigs"
          >{{ t('查询配置') }}</el-button>
          <el-button
            type="success"
            @click="openAddBbsConfig"
          >{{ t('新增配置') }}</el-button>
        </div>
        <el-table
          v-loading="bbsConfigLoading"
          :data="bbsConfigList"
          border
          stripe
        >
          <el-table-column
            prop="configKey"
            :label="t('配置键')"
            width="200"
          />
          <el-table-column
            prop="configValue"
            :label="t('配置值')"
            show-overflow-tooltip
          />
          <el-table-column
            prop="schoolId"
            :label="t('学校ID')"
            width="100"
          />
          <el-table-column
            prop="description"
            :label="t('描述')"
            width="200"
            show-overflow-tooltip
          />
          <el-table-column
            :label="t('操作')"
            width="150"
            fixed="right"
          >
            <template #default="{ row }">
              <el-button
                size="small"
                @click="editBbsConfig(row)"
              >{{ t('编辑') }}</el-button>
              <el-button
                size="small"
                type="danger"
                @click="deleteBbsConfig(row)"
              >{{ t('删除') }}</el-button>
            </template>
          </el-table-column>
        </el-table>

        <!-- 新增/编辑对话框 -->
        <el-dialog
          v-model="showAddBbsConfig"
          :title="editingBbsConfig.id ? t('编辑配置') : t('新增配置')"
          width="600px"
        >
          <el-form label-width="100px">
            <el-form-item :label="t('配置键')">
              <el-input
                v-model="editingBbsConfig.configKey"
                :disabled="!!editingBbsConfig.id"
              />
            </el-form-item>
            <el-form-item :label="t('配置值')">
              <el-input
                v-model="editingBbsConfig.configValue"
                type="textarea"
                :rows="4"
              />
            </el-form-item>
            <el-form-item :label="t('学校ID')">
              <el-input
                v-model="editingBbsConfig.schoolId"
                :placeholder="t('0=全站默认')"
              />
            </el-form-item>
            <el-form-item :label="t('描述')">
              <el-input v-model="editingBbsConfig.description" />
            </el-form-item>
          </el-form>
          <template #footer>
            <el-button @click="showAddBbsConfig = false">{{ t('取消') }}</el-button>
            <el-button
              type="primary"
              :loading="bbsConfigSaving"
              @click="saveBbsConfig"
            >{{ t('保存') }}</el-button>
          </template>
        </el-dialog>
      </el-tab-pane>
    </el-tabs>
  </div>
</template>
<script setup lang="ts">
import { ref, reactive, onMounted } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { adminApi, authApi, configApi, bbsConfigApi } from '@/api'
import type { TableRecord } from '@/api'
import ImageUpload from '@/components/ImageUpload.vue'
import { useI18n } from 'vue-i18n'
import { version as appVersion } from '../../../package.json'
import { escapeHtml } from '@/utils/frontend-helpers'
import { useAuthStore } from '@/stores/auth'

const { t } = useI18n()
const authStore = useAuthStore()
const activeTab = ref('basic')
const saving = ref(false)
const config = reactive({
  systemName: t('肥哥校园'), version: appVersion, qq: '', wechat: '', phone: '', logo: '',
  loginLock: true, maxLoginFail: 5, tokenExpire: 120, ipWhitelist: '',
  aiEnabled: true, aiModel: 'gpt-4o', aiApiKey: '', aiTokenLimit: 100000,
})
const monitor = reactive<Record<string, number>>({})
const monitorLoading = ref(false)
// B10修复: 配置页监控告警状态
const configAlerts = reactive<Record<string, string>>({
  cpu: 'normal', memory: 'normal', disk: 'normal', overall: 'normal',
})
const getMonitorAlertColor = (level: string): string => {
  if (level === 'critical') return '#ef4444'
  if (level === 'warning') return '#f59e0b'
  return '#10b981'
}

// A20修复: 从后端加载配置时，敏感字段为空不覆盖本地默认值
// P1-5修复: 统一配置接口后，后端返回 { configKey, configValue, ... } 格式
// BUG-5修复: aiApiKey 不回填表单（占位符契约"留空=不修改"），仅记录服务端当前值用于保存合并
const storedApiKey = ref('')
const loadConfig = async () => {
  try {
    const data = await configApi.get()
    if (data) {
      const parsed = typeof data.configValue === 'string' ? JSON.parse(data.configValue) : data
      Object.keys(parsed).forEach(key => {
        if (key === 'aiApiKey') {
          // BUG-5修复: 不把已存 Key 回填进表单，避免明文展示与并发保存回滚他人轮换的 Key
          storedApiKey.value = String(parsed[key] ?? '')
          return
        }
        if (key in config) {
          ;(config as TableRecord)[key] = parsed[key]
        }
      })
    }
  } catch (e) { console.warn('配置首次加载（可能尚未创建）', e) }
}

const loadMonitor = async () => {
  monitorLoading.value = true
  try {
    const data = await adminApi.getSystemMonitor()
    // B10修复: 提取告警状态
    if (data.alerts) {
      Object.assign(configAlerts, data.alerts)
    }
    const { alerts: _a, thresholds: _t, ...metrics } = data
    Object.assign(monitor, metrics)
  } catch (e) { console.warn('系统监控数据加载失败', e) } finally { monitorLoading.value = false }
}

// A20修复: 保存时过滤空字符串的敏感字段，防止清空后端已有的值
// ADMIN-CONFIG-01修复: API Key 加密传输，使用 Base64 编码避免明文在请求体中可见
const encodeApiKey = (key: string): string => {
  if (!key) return ''
  try {
    // 使用 btoa 进行 Base64 编码，添加 enc: 前缀标识已编码
    // BUG-C修复: 替换已废弃的 unescape(encodeURIComponent()) 为 TextEncoder
    const bytes = new TextEncoder().encode(key)
    let binary = ''
    bytes.forEach(b => { binary += String.fromCharCode(b) })
    return 'enc:' + btoa(binary)
  } catch {
    return key
  }
}

const handleSave = async () => {
  saving.value = true
  try {
    const submitData: TableRecord = { ...config }
    // BUG-5修复: 后端 bbsConfig 保存是"整体替换 configValue"语义（BbsConfigServiceImpl.saveOrUpdateConfig），
    // 缺失的键会直接落库缺失。因此 aiApiKey 留空时必须把服务端当前原值合并回载荷（=不修改），
    // 而不是 delete 掉（原实现会静默清除已存密钥）；仅当服务端本来就没有 Key 时不发送该键。
    if (String(submitData.aiApiKey ?? '').trim()) {
      // API Key 加密传输（后端 decodeEncryptedFields 解码后明文落库）
      submitData.aiApiKey = encodeApiKey(String(submitData.aiApiKey))
    } else if (storedApiKey.value) {
      submitData.aiApiKey = storedApiKey.value
    } else {
      delete submitData.aiApiKey
    }
    if (!submitData.ipWhitelist) delete submitData.ipWhitelist
    await configApi.save(submitData)
    // BUG-5修复: 保存成功后以提交值作为服务端最新值，避免下次保存把旧值带回
    storedApiKey.value = typeof submitData.aiApiKey === 'string' ? submitData.aiApiKey : ''
    ElMessage.success(t('配置保存成功'))
  } catch { ElMessage.error(t('保存失败')) } finally { saving.value = false }
}

onMounted(() => { loadConfig(); loadMonitor(); loadSecurityQuestions() })

// ─── V61: 密保问题自助设置（忘记密码免短信校验凭据） ───
const secSaving = ref(false)
const secForm = reactive({ question1: '', answer1: '', question2: '', answer2: '' })
const secCurrentPassword = ref('')

const loadSecurityQuestions = async () => {
  try {
    const res = await authApi.getSecurityQuestions()
    secForm.question1 = res.question1 || ''
    secForm.question2 = res.question2 || ''
    // 答案哈希不回填 — 输入新值即覆盖
  } catch (e) {
    console.error('加载密保问题失败:', e)
  }
}

const handleSaveSecurityQuestions = async () => {
  if (!secForm.question1.trim() || !secForm.question2.trim()) {
    ElMessage.warning(t('两个密保问题都要填写'))
    return
  }
  if (!secForm.answer1.trim() || !secForm.answer2.trim()) {
    ElMessage.warning(t('两个密保答案都要填写'))
    return
  }
  if (!secCurrentPassword.value) {
    ElMessage.warning(t('请输入当前密码以确认是本人在设置密保'))
    return
  }
  secSaving.value = true
  try {
    // 公钥可能还没拉过（本页不是登录页），先确保有；加密口径与登录/重置一致
    if (!authStore.publicKey) await authStore.loadPublicKey()
    const { JSEncrypt } = await import('jsencrypt')
    const encrypt = new JSEncrypt()
    encrypt.setPublicKey(authStore.publicKey)
    const encryptedCurrentPassword = encrypt.encrypt(secCurrentPassword.value)
    if (!encryptedCurrentPassword) throw new Error('密码加密失败')
    await authApi.updateSecurityQuestions({
      question1: secForm.question1.trim(),
      answer1: secForm.answer1.trim(),
      question2: secForm.question2.trim(),
      answer2: secForm.answer2.trim(),
      encryptedCurrentPassword,
    })
    ElMessage.success(t('密保问题已保存，忘记密码时可凭答案找回'))
    secForm.answer1 = ''
    secForm.answer2 = ''
    secCurrentPassword.value = ''
  } catch (e) {
    ElMessage.error((e as Error).message || t('保存失败'))
  } finally {
    secSaving.value = false
  }
}

// ============ 修复V5: BbsConfig 管理 ============
const bbsConfigList = ref<TableRecord[]>([])
const bbsConfigLoading = ref(false)
const bbsConfigSaving = ref(false)
const showAddBbsConfig = ref(false)
const bbsConfigFilter = reactive({ schoolId: '' })
interface BbsConfigForm {
  id?: string
  configKey?: string
  configValue?: string
  schoolId?: number | string
  description?: string
  [key: string]: string | number | undefined | void
}
const editingBbsConfig = reactive<BbsConfigForm>({})

const loadBbsConfigs = async () => {
  bbsConfigLoading.value = true
  try {
    const params = bbsConfigFilter.schoolId ? { schoolId: Number(bbsConfigFilter.schoolId) } : undefined
    const res = await bbsConfigApi.list(params)
    bbsConfigList.value = (res as TableRecord[]) || []
  } catch { ElMessage.error(t('加载配置失败')) } finally { bbsConfigLoading.value = false }
}

const editBbsConfig = (row: TableRecord) => {
  Object.keys(editingBbsConfig).forEach(key => delete editingBbsConfig[key])
  // Bug fix: 只赋值需要的字段，防止 Object.assign 注入额外字段
  if (row.id !== null && row.id !== undefined) editingBbsConfig.id = String(row.id)
  editingBbsConfig.configKey = String(row.configKey ?? '')
  editingBbsConfig.configValue = String(row.configValue ?? '')
  editingBbsConfig.schoolId = row.schoolId !== null && row.schoolId !== undefined ? Number(row.schoolId) : undefined
  editingBbsConfig.description = String(row.description ?? '')
  showAddBbsConfig.value = true
}

const openAddBbsConfig = () => {
  Object.keys(editingBbsConfig).forEach(key => delete editingBbsConfig[key])
  showAddBbsConfig.value = true
}

const saveBbsConfig = async () => {
  if (!editingBbsConfig.configKey) { ElMessage.warning(t('请输入配置键')); return }
  bbsConfigSaving.value = true
  try {
    await bbsConfigApi.save({
      configKey: String(editingBbsConfig.configKey ?? ''),
      configValue: String(editingBbsConfig.configValue ?? ''),
      schoolId: editingBbsConfig.schoolId ? Number(editingBbsConfig.schoolId) : undefined,
      description: editingBbsConfig.description ? String(editingBbsConfig.description) : undefined,
    })
    ElMessage.success(t('保存成功'))
    showAddBbsConfig.value = false
    loadBbsConfigs()
  } catch { ElMessage.error(t('保存失败')) } finally { bbsConfigSaving.value = false }
}

const deleteBbsConfig = async (row: TableRecord) => {
  try {
    // ADMIN-CONFIG-03修复: 确认框文案走 i18n 而非模板字符串拼接
    await ElMessageBox.confirm(t('确认删除配置 {key}?', { key: escapeHtml(String(row.configKey ?? '')) }), t('提示'), { type: 'warning' })
    await bbsConfigApi.delete(String(row.configKey ?? ''), row.schoolId ? { schoolId: Number(row.schoolId) } : undefined)
    ElMessage.success(t('删除成功'))
    loadBbsConfigs()
  } catch (e) {
    // BUG-15修复: 区分用户取消与接口真实失败，删除失败必须暴露错误
    if (e !== 'cancel' && e !== 'close') ElMessage.error(t('删除失败'))
  }
}
</script>
<style scoped>.page-header { margin-bottom: 16px; } .page-header h2 { font-size: 24px; font-weight: 700; letter-spacing: -0.5px; }</style>
