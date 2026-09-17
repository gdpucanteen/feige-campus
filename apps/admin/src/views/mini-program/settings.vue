<template>
  <div class="mp-settings">
    <div class="page-header">
      <h2>{{ t('小程序设置') }}</h2>
      <el-button type="primary" :loading="saving" @click="handleSave">{{ t('保存配置') }}</el-button>
    </div>

    <!-- 账户概览 -->
    <el-row :gutter="20" class="mb-20">
      <el-col :span="8">
        <el-card shadow="hover" class="stat-card">
          <div class="stat-card__inner">
            <div class="stat-card__icon" style="background: #e8f5e9">
              <el-icon :size="28" color="#4caf50"><Connection /></el-icon>
            </div>
            <div class="stat-card__info">
              <div class="stat-card__value">{{ accountInfo.nickname || t('未连接') }}</div>
              <div class="stat-card__label">{{ t('小程序名称') }}</div>
            </div>
          </div>
        </el-card>
      </el-col>
      <el-col :span="8">
        <el-card shadow="hover" class="stat-card">
          <div class="stat-card__inner">
            <div class="stat-card__icon" style="background: #e3f2fd">
              <el-icon :size="28" color="#2196f3"><Upload /></el-icon>
            </div>
            <div class="stat-card__info">
              <div class="stat-card__value">{{ currentVersion || '—' }}</div>
              <div class="stat-card__label">{{ t('当前线上版本') }}</div>
            </div>
          </div>
        </el-card>
      </el-col>
      <el-col :span="8">
        <el-card shadow="hover" class="stat-card">
          <div class="stat-card__inner">
            <div class="stat-card__icon" style="background: #fff3e0">
              <el-icon :size="28" color="#ff9800"><Monitor /></el-icon>
            </div>
            <div class="stat-card__info">
              <div class="stat-card__value">
                <el-tag :type="statusType" size="small">{{ statusText }}</el-tag>
              </div>
              <div class="stat-card__label">{{ t('审核状态') }}</div>
            </div>
          </div>
        </el-card>
      </el-col>
    </el-row>

    <el-row :gutter="20">
      <!-- 左侧: 配置表单 -->
      <el-col :span="14">
        <el-card>
          <template #header>
            <div class="card-header">
              <span>{{ t('基础配置') }}</span>
              <el-tag v-if="connected" type="success" size="small">{{ t('已对接微信公众平台') }}</el-tag>
              <el-tag v-else type="danger" size="small">{{ t('未连接') }}</el-tag>
            </div>
          </template>
          <el-form :model="form" label-width="120px" label-position="right">
            <el-form-item label="AppID">
              <el-input v-model="form.appId" placeholder="wx..." clearable>
                <template #prefix><el-icon><Key /></el-icon></template>
              </el-input>
            </el-form-item>
            <el-form-item label="AppSecret">
              <el-input v-model="form.appSecret" type="password" show-password :placeholder="t('请输入 AppSecret')" clearable />
            </el-form-item>
            <el-form-item :label="t('小程序名称')">
              <el-input v-model="form.name" :placeholder="t('肥哥校园')" clearable />
            </el-form-item>
            <el-form-item :label="t('小程序简介')">
              <el-input v-model="form.description" type="textarea" :rows="3" :placeholder="t('一句话描述你的小程序')" />
            </el-form-item>
            <el-form-item :label="t('原始ID')">
              <el-input v-model="form.originalId" placeholder="gh_xxxx" clearable />
            </el-form-item>
            <el-divider content-position="left">{{ t('服务器域名') }}</el-divider>
            <el-form-item :label="t('request 域名')">
              <el-input v-model="form.requestDomain" placeholder="https://api.feige.com" clearable />
            </el-form-item>
            <el-form-item :label="t('uploadFile 域名')">
              <el-input v-model="form.uploadDomain" placeholder="https://upload.feige.com" clearable />
            </el-form-item>
            <el-form-item :label="t('downloadFile 域名')">
              <el-input v-model="form.downloadDomain" placeholder="https://cdn.feige.com" clearable />
            </el-form-item>
            <el-form-item :label="t('WebSocket 域名')">
              <el-input v-model="form.wsDomain" :placeholder="t('wss://ws.feige.com（选填）')" clearable />
            </el-form-item>
          </el-form>
        </el-card>
      </el-col>

      <!-- 右侧: 版本管理 + 二维码 -->
      <el-col :span="10">
        <!-- 版本管理 -->
        <el-card class="mb-20">
          <template #header>
            <div class="card-header">
              <span>{{ t('版本管理') }}</span>
              <el-button size="small" :icon="Refresh" circle @click="loadVersions" />
            </div>
          </template>
          <div class="version-actions">
            <el-button type="primary" :loading="uploading" @click="showUploadDialog = true">
              <el-icon><Upload /></el-icon>{{ t('上传代码') }}</el-button>
            <el-button type="warning" :loading="auditing" @click="handleSubmitAudit">
              <el-icon><Stamp /></el-icon>{{ t('提交审核') }}</el-button>
            <el-button type="success" :loading="releasing" @click="handleRelease">
              <el-icon><Promotion /></el-icon>{{ t('发布上线') }}</el-button>
            <el-button :loading="reverting" @click="handleRevert">
              <el-icon><RefreshLeft /></el-icon>{{ t('版本回退') }}</el-button>
          </div>

          <el-timeline class="version-timeline">
            <el-timeline-item
              v-for="(ver, i) in versions"
              :key="i"
              :timestamp="ver.createTime"
              :type="i === 0 ? 'primary' : 'info'"
              placement="top"
            >
              <div class="version-item">
                <span class="version-tag">v{{ ver.version }}</span>
                <el-tag :type="ver.statusType" size="small">{{ ver.statusText }}</el-tag>
                <span class="version-desc">{{ ver.description }}</span>
              </div>
            </el-timeline-item>
          </el-timeline>
          <el-empty v-if="versions.length === 0" :description="t('暂无版本记录')" :image-size="60" />
        </el-card>

        <!-- 二维码预览 -->
        <el-card>
          <template #header><span>{{ t('小程序码') }}</span></template>
          <div class="qrcode-section">
            <div class="qrcode-item">
              <div class="qrcode-box">
                <el-image v-if="trialQrcode" :src="trialQrcode" fit="contain" style="width: 120px; height: 120px" />
                <div v-else class="qrcode-placeholder" @click="loadTrialQrcode">
                  <el-icon :size="32"><Refresh /></el-icon>
                  <span>{{ t('点击加载') }}</span>
                </div>
              </div>
              <span class="qrcode-label">{{ t('体验版') }}</span>
            </div>
            <div class="qrcode-item">
              <div class="qrcode-box">
                <el-image v-if="releaseQrcode" :src="releaseQrcode" fit="contain" style="width: 120px; height: 120px" />
                <div v-else class="qrcode-placeholder" @click="loadReleaseQrcode">
                  <el-icon :size="32"><Refresh /></el-icon>
                  <span>{{ t('点击加载') }}</span>
                </div>
              </div>
              <span class="qrcode-label">{{ t('线上版') }}</span>
            </div>
          </div>
        </el-card>
      </el-col>
    </el-row>

    <!-- 上传代码弹窗 -->
    <el-dialog v-model="showUploadDialog" :title="t('上传代码')" width="420px">
      <el-form label-width="80px">
        <el-form-item :label="t('版本号')">
          <el-input v-model="uploadForm.version" :placeholder="t('如 1.2.0')" />
        </el-form-item>
        <el-form-item :label="t('描述')">
          <el-input v-model="uploadForm.description" type="textarea" :rows="3" :placeholder="t('本次更新内容')" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="showUploadDialog = false">{{ t('取消') }}</el-button>
        <el-button type="primary" :loading="uploading" @click="handleUpload">{{ t('确认上传') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh, Upload, Stamp, Promotion, RefreshLeft, Key, Connection, Monitor } from '@element-plus/icons-vue'
import { miniAppApi } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()

interface VersionItem {
  createTime?: string
  version?: string
  status?: string
  description?: string
  statusType?: 'primary' | 'success' | 'warning' | 'info' | 'danger'
  statusText?: string
}

// 表单数据
const form = reactive({
  appId: '',
  appSecret: '',
  name: '',
  description: '',
  originalId: '',
  requestDomain: '',
  uploadDomain: '',
  downloadDomain: '',
  wsDomain: '',
})

const saving = ref(false)
const connected = ref(false)
const accountInfo = ref<Record<string, unknown>>({})
const currentVersion = ref('')
const auditStatus = ref(0) // 0=无 1=审核中 2=审核通过 3=审核驳回

const statusType = computed<'primary' | 'success' | 'warning' | 'danger' | 'info'>(() => {
  const map: Record<number, 'primary' | 'success' | 'warning' | 'danger' | 'info'> = { 0: 'info', 1: 'warning', 2: 'success', 3: 'danger' }
  return map[auditStatus.value] || 'info'
})
const statusText = computed(() => {
  const map: Record<number, string> = { 0: t('暂无提审'), 1: t('审核中'), 2: t('审核通过'), 3: t('审核驳回') }
  return map[auditStatus.value] || t('未知')
})

// 版本管理
const versions = ref<VersionItem[]>([])
const uploading = ref(false)
const auditing = ref(false)
const releasing = ref(false)
const reverting = ref(false)
const showUploadDialog = ref(false)
const uploadForm = reactive({ version: '', description: '' })

// 二维码
const trialQrcode = ref('')
const releaseQrcode = ref('')

onMounted(() => {
  loadConfig()
  loadVersions()
  loadAccountInfo()
})

const loadConfig = async () => {
  try {
    const res = await miniAppApi.getConfig()
    Object.assign(form, res)
    connected.value = !!(res.appId && res.appSecret)
  } catch { /* 首次无配置 */ }
  // 域名配置独立加载（后端分开存储）
  try {
    const domain = await miniAppApi.getDomain()
    if (domain.requestDomain) form.requestDomain = domain.requestDomain as string
    if (domain.uploadDomain) form.uploadDomain = domain.uploadDomain as string
    if (domain.downloadDomain) form.downloadDomain = domain.downloadDomain as string
    if (domain.wsDomain) form.wsDomain = domain.wsDomain as string
  } catch { /* 域名配置可能未设置 */ }
}

const loadAccountInfo = async () => {
  try {
    const res = await miniAppApi.getAccountInfo()
    accountInfo.value = res
    currentVersion.value = (res.releaseVersion as string) || ''
    auditStatus.value = (res.auditStatus as number) || 0
    connected.value = true
  } catch { connected.value = false }
}

const loadVersions = async () => {
  try {
    const res = await miniAppApi.getVersions()
    versions.value = (res || []).map((v: unknown) => {
      const item = v as Record<string, unknown>
      return {
        ...item,
        statusType: item.status === 'release' ? 'success' : item.status === 'audit' ? 'warning' : 'info',
        statusText: item.status === 'release' ? t('已上线') : item.status === 'audit' ? t('审核中') : item.status === 'trial' ? t('体验版') : t('开发版'),
      } as VersionItem
    })
  } catch { versions.value = [] }
}

const handleSave = async () => {
  saving.value = true
  try {
    // 基础配置与域名配置分开保存（后端分两个接口）
    await miniAppApi.saveConfig({
      appId: form.appId,
      appSecret: form.appSecret,
      name: form.name,
      description: form.description,
      originalId: form.originalId,
    })
    await miniAppApi.setDomain({
      requestDomain: form.requestDomain,
      uploadDomain: form.uploadDomain,
      downloadDomain: form.downloadDomain,
      wsDomain: form.wsDomain,
    })
    ElMessage.success(t('配置已保存'))
    connected.value = !!(form.appId && form.appSecret)
  } catch { ElMessage.error(t('保存失败')) } finally { saving.value = false }
}

const handleUpload = async () => {
  if (!uploadForm.version) { ElMessage.warning(t('请输入版本号')); return }
  uploading.value = true
  try {
    await miniAppApi.uploadCode({ ...uploadForm })
    ElMessage.success(t('代码上传成功，已生成体验版'))
    showUploadDialog.value = false
    loadVersions()
  } catch { ElMessage.error(t('上传失败')) } finally { uploading.value = false }
}

const handleSubmitAudit = async () => {
  // BUG-6修复: 用户取消时 confirm 以 'cancel' reject，捕获避免未处理的 Promise 拒绝
  try {
    await ElMessageBox.confirm(t('确认提交审核？提交后代码将由微信团队审核。'), t('提交审核'), { type: 'info' })
  } catch { return }
  auditing.value = true
  try {
    await miniAppApi.submitAudit()
    ElMessage.success(t('已提交审核'))
    auditStatus.value = 1
    loadVersions()
  } catch { ElMessage.error(t('提交失败')) } finally { auditing.value = false }
}

const handleRelease = async () => {
  try {
    await ElMessageBox.confirm(t('确认发布上线？发布后所有用户将使用新版本。'), t('发布上线'), { type: 'warning' })
  } catch { return }
  releasing.value = true
  try {
    await miniAppApi.release()
    ElMessage.success(t('发布成功！'))
    loadAccountInfo()
    loadVersions()
  } catch { ElMessage.error(t('发布失败')) } finally { releasing.value = false }
}

const handleRevert = async () => {
  try {
    await ElMessageBox.confirm(t('确认回退到上一个线上版本？'), t('版本回退'), { type: 'warning' })
  } catch { return }
  reverting.value = true
  try {
    await miniAppApi.revert()
    ElMessage.success(t('已回退'))
    loadAccountInfo()
    loadVersions()
  } catch { ElMessage.error(t('回退失败')) } finally { reverting.value = false }
}

const loadTrialQrcode = async () => {
  try {
    const res = await miniAppApi.getTrialQrcode()
    trialQrcode.value = res.url
  } catch { ElMessage.warning(t('暂无体验版')) }
}

const loadReleaseQrcode = async () => {
  try {
    const res = await miniAppApi.getReleaseQrcode()
    releaseQrcode.value = res.url
  } catch { ElMessage.warning(t('暂无线上版')) }
}
</script>

<style scoped lang="scss">
.mp-settings {
  .mb-20 { margin-bottom: 20px; }
  .page-header {
    display: flex; justify-content: space-between; align-items: center;
    margin-bottom: 20px;
    h2 { margin: 0; font-size: 20px; }
  }
  .card-header { display: flex; align-items: center; gap: 12px; }
}

.stat-card {
  &__inner { display: flex; align-items: center; gap: 16px; }
  &__icon {
    width: 56px; height: 56px; border-radius: 12px;
    display: flex; align-items: center; justify-content: center;
  }
  &__value { font-size: 18px; font-weight: 600; color: #303133; }
  &__label { font-size: 13px; color: #909399; margin-top: 4px; }
}

.version-actions {
  display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 20px;
}

.version-timeline {
  max-height: 300px; overflow-y: auto; padding-top: 8px;
  .version-item {
    display: flex; align-items: center; gap: 8px;
    .version-tag { font-weight: 600; font-size: 14px; }
    .version-desc { font-size: 12px; color: #909399; }
  }
}

.qrcode-section {
  display: flex; justify-content: center; gap: 40px; padding: 16px 0;
  .qrcode-item { display: flex; flex-direction: column; align-items: center; gap: 8px; }
  .qrcode-box {
    width: 120px; height: 120px; border: 1px dashed #dcdfe6; border-radius: 8px;
    display: flex; align-items: center; justify-content: center; overflow: hidden;
  }
  .qrcode-placeholder {
    display: flex; flex-direction: column; align-items: center; gap: 4px;
    color: #c0c4cc; cursor: pointer; font-size: 12px;
    &:hover { color: #409eff; }
  }
  .qrcode-label { font-size: 13px; color: #606266; }
}
</style>
