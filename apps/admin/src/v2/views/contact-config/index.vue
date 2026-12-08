<template>
  <div class="v2-contact-config">
    <el-card>
      <template #header>
        <div class="v2-contact-config__bar">
          <span class="v2-contact-config__title">{{ t('admin.v2.contactConfig.title') }}</span>
          <el-tag size="small">{{ t('admin.v2.contactConfig.version') }} {{ version }}</el-tag>
          <span v-if="loaded?.updatedAt" class="v2-contact-config__meta">
            {{ t('admin.v2.contactConfig.lastSaved') }}: {{ loaded.updatedBy || '-' }} · {{ formatRfc3339(loaded.updatedAt) }}
          </span>
          <el-button :disabled="loading" @click="load">{{ t('admin.v2.contactConfig.refresh') }}</el-button>
        </div>
      </template>

      <el-alert type="info" :closable="false" class="v2-contact-config__note"
                :title="t('admin.v2.contactConfig.note')" />

      <!-- 同 nav-config：加载失败要有可见错误块 + 重试，不能只留页头空壳 -->
      <div v-if="!ready && loadError" class="v2-contact-config__loadfail" data-test="contact-config-loadfail">
        <div>
          <strong>{{ t('admin.v2.contactConfig.loadFailTitle') }}</strong>
          <p class="v2-contact-config__hint">{{ t('admin.v2.contactConfig.loadFailHint') }}</p>
          <p class="v2-contact-config__hint">{{ loadError }}</p>
        </div>
        <el-button type="primary" plain :loading="loading" @click="load">
          {{ t('admin.v2.contactConfig.retry') }}
        </el-button>
      </div>
      <div v-if="ready" class="v2-contact-config__layout">
        <div class="v2-contact-config__section">
          <h4 class="v2-contact-config__group">{{ t('admin.v2.contactConfig.qrSection') }}</h4>
          <el-form label-width="128px" class="v2-contact-config__form">
            <el-form-item :label="t('admin.v2.contactConfig.qrLabel')">
              <div class="v2-contact-config__row">
                <el-image v-if="qrPreviewUrl" fit="contain" :src="qrPreviewUrl"
                          class="v2-contact-config__qr" :preview-src-list="[qrPreviewUrl]">
                  <template #error>
                    <div class="v2-contact-config__qr v2-contact-config__qr--empty">{{ t('admin.v2.contentReview.mediaLoadFailed') }}</div>
                  </template>
                </el-image>
                <div v-else class="v2-contact-config__qr v2-contact-config__qr--empty">
                  <span>{{ t('admin.v2.contactConfig.qrEmpty') }}</span>
                </div>
                <!-- 已配置但预览签名失败：配置仍在（C 端保存后正常显示），不能把"签不出 URL"
                     显示成"未配置"——那会诱导运营重新上传甚至误清配置。 -->
                <div v-if="draftServiceQrMediaId && !qrPreviewUrl"
                     class="v2-contact-config__qr-warn" data-test="contact-qr-sign-failed">
                  {{ t('admin.v2.contactConfig.qrSignFailed') }}
                </div>
                <div class="v2-contact-config__qr-actions">
                  <input ref="uploadInput" type="file" accept="image/png,image/jpeg,image/webp"
                         class="v2-contact-config__hidden" @change="onUploadFileChange" />
                  <el-button :disabled="uploading" @click="triggerUpload">
                    {{ uploading ? t('admin.v2.contactConfig.uploading') : t('admin.v2.contactConfig.upload') }}
                  </el-button>
                  <el-button v-if="draftServiceQrMediaId" :disabled="uploading || saving"
                             @click="clearQr">{{ t('admin.v2.contactConfig.clearQr') }}</el-button>
                </div>
              </div>
              <div class="v2-contact-config__hint">{{ t('admin.v2.contactConfig.qrHint') }}</div>
            </el-form-item>
            <el-form-item :label="t('admin.v2.contactConfig.announcementLabel')">
              <el-input v-model="draftAnnouncement" type="textarea" :rows="3"
                        maxlength="500" show-word-limit
                        :placeholder="t('admin.v2.contactConfig.announcementPlaceholder')" />
              <div class="v2-contact-config__hint">{{ t('admin.v2.contactConfig.announcementHint') }}</div>
            </el-form-item>
            <el-form-item :label="t('admin.v2.contactConfig.reasonLabel')">
              <el-input v-model="reason" type="textarea" :rows="2" maxlength="200"
                        :placeholder="t('admin.v2.contactConfig.reasonPlaceholder')" />
            </el-form-item>
          </el-form>
          <div v-if="summaryError" class="v2-contact-config__err">{{ summaryError }}</div>
        </div>

        <div class="v2-contact-config__section">
          <h4 class="v2-contact-config__group">{{ t('admin.v2.contactConfig.preview') }}</h4>
          <p class="v2-contact-config__hint">{{ t('admin.v2.contactConfig.previewHint') }}</p>
          <div class="v2-contact-config__phone">
            <div class="v2-contact-config__phone-title">{{ t('admin.v2.contactConfig.previewEntryTitle') }}</div>
            <div class="v2-contact-config__phone-card">
              <template v-if="draftServiceQrMediaId">
                <div class="v2-contact-config__phone-qr"
                     :style="qrPreviewUrl ? { backgroundImage: `url(${qrPreviewUrl})` } : {}"></div>
                <div class="v2-contact-config__phone-hint">{{ t('admin.v2.contactConfig.previewQrHint') }}</div>
              </template>
              <div v-else class="v2-contact-config__phone-off">{{ t('admin.v2.contactConfig.previewHidden') }}</div>
              <div v-if="draftAnnouncement" class="v2-contact-config__phone-announcement">{{ draftAnnouncement }}</div>
            </div>
          </div>
        </div>
      </div>

      <!-- 同 nav-config：加载失败时没有可保存内容，footer 不渲染 -->
      <template v-if="ready" #footer>
        <el-button :disabled="saving" @click="load">{{ t('admin.v2.contactConfig.cancel') }}</el-button>
        <!-- 上传在飞时按住保存：半程的 mediaId/旧二维码混存会被当成完整配置发出去 -->
        <el-button type="primary" :disabled="loading || saving || uploading" @click="save">
          {{ saving ? t('admin.v2.contactConfig.saving') : t('admin.v2.contactConfig.save') }}
        </el-button>
      </template>
    </el-card>
  </div>
</template>

<script setup lang="ts">
/**
 * V137 平台客服联系方式管控页。
 *
 * 服务端事实：GET/PUT /api/v2/admin/contact-config（GLOBAL 单行，乐观锁 expectedVersion +
 * 理由必填；理由随 CONTACT_CONFIG_UPDATE 动作落 operation_audit，配置表不存 reason 列）。
 * serviceQrMediaId / announcement 全量替换，均可空——清空二维码即下线 C 端「微信客服」入口。
 *
 * 二维码上传（与 nav-config 图标上传同一套媒体三步）：隐藏 file input → SHA-256 →
 * createMedia(CONTENT_IMAGE) → PUT 直传 → completeMediaUpload；**AVAILABLE 才收 mediaId**——
 * 未过审（SCANNING/REJECTED）一律不写进配置，C 端 fail-closed，绝不把没过审的图发给用户。
 * 配置里只存媒体 UUID，预览用 getAdminMediaDownloadUrl 现签短时效 URL，不落 storage。
 */
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  completeMediaUpload,
  createMedia,
  getAdminMediaDownloadUrl,
  getContactConfig,
  updateContactConfig,
  type AdminContactConfig,
} from '../../api/admin'
import { formatRfc3339 } from '../shared/format'
import { describeActionFailure } from '../shared/errors'

const { t } = useI18n()

const loading = ref(false)
const saving = ref(false)
const uploading = ref(false)
const ready = ref(false)
/** 加载失败原因（可见错误块用；空串 = 无错误）。失败时不进 ready，避免在空草稿上误保存。 */
const loadError = ref('')
const version = ref(0)
const loaded = ref<AdminContactConfig | null>(null)
const draftServiceQrMediaId = ref<string | null>(null)
const draftAnnouncement = ref('')
const qrPreviewUrl = ref('')
const reason = ref('')

const uploadInput = ref<HTMLInputElement | null>(null)

/** 未过审媒体一律拒收的提示（AVAILABLE 才收，见类注）。 */
const summaryError = computed(() => {
  if (draftAnnouncement.value.length > 500) return t('admin.v2.contactConfig.announcementTooLong')
  return ''
})

async function load(): Promise<void> {
  loading.value = true
  loadError.value = ''
  try {
    const cfg = await getContactConfig()
    applyConfig(cfg)
    ready.value = true
  } catch (error) {
    const rec = error as { httpStatus?: number; code?: string; message?: string }
    loadError.value = rec.httpStatus
      ? `HTTP ${rec.httpStatus}${rec.code ? ' · ' + rec.code : ''}`
      : (rec.code || rec.message || 'network error')
    ElMessage.error(t('admin.v2.contactConfig.loadFailed'))
  } finally {
    loading.value = false
  }
}

function applyConfig(cfg: AdminContactConfig): void {
  loaded.value = cfg
  version.value = cfg.version
  draftServiceQrMediaId.value = cfg.serviceQrMediaId ?? null
  draftAnnouncement.value = cfg.announcement ?? ''
  reason.value = ''
  if (draftServiceQrMediaId.value) void ensureQrPreview(draftServiceQrMediaId.value)
  else qrPreviewUrl.value = ''
}

/** 现签短时效预览 URL：配置里只有媒体 UUID，签名 URL 不落任何状态层。 */
async function ensureQrPreview(mediaId: string): Promise<void> {
  try {
    const res = await getAdminMediaDownloadUrl(mediaId)
    qrPreviewUrl.value = res.url
  } catch {
    // 签名失败（媒体被清理/对象存储未配置）：预览空置但保留 mediaId，保存能力不受影响——
    // 如实显示占位，不假装二维码还在。
    qrPreviewUrl.value = ''
  }
}

function triggerUpload(): void {
  uploadInput.value?.click()
}

function clearQr(): void {
  draftServiceQrMediaId.value = null
  qrPreviewUrl.value = ''
}

// ---------- 上传：createMedia → MinIO 直传 PUT → complete；AVAILABLE 才收 mediaId ----------
async function onUploadFileChange(event: Event): Promise<void> {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  if (!file) return
  uploading.value = true
  try {
    const buffer = await (file.arrayBuffer
      ? file.arrayBuffer.call(file)
      : new Promise<ArrayBuffer>((resolve, reject) => {
        const reader = new FileReader()
        reader.onload = () => resolve(reader.result as ArrayBuffer)
        reader.onerror = () => reject(new Error('file read failed'))
        reader.readAsArrayBuffer(file)
      }))
    const digest = await crypto.subtle.digest('SHA-256', buffer)
    const sha256Hex = Array.from(new Uint8Array(digest)).map((b) => b.toString(16).padStart(2, '0')).join('')
    const media = await createMedia({
      fileName: file.name,
      mimeType: file.type || 'application/octet-stream',
      sizeBytes: file.size,
      checksumSha256: sha256Hex,
      purpose: 'CONTENT_IMAGE',
    })
    if (!media.uploadUrl) throw new Error('no upload url')
    const put = await fetch(media.uploadUrl, { method: 'PUT', body: file })
    if (!put.ok) throw new Error(`PUT ${put.status}`)
    const completed = await completeMediaUpload(media.id)
    // fail-closed：只有 AVAILABLE 的媒体才能成为客服二维码——复核中/驳回的图不进配置，
    // 提示运营稍后重试或先走媒体审核台，绝不"先存着等过审"。
    if (completed.state !== 'AVAILABLE') {
      ElMessage.warning(t('admin.v2.contactConfig.notAvailable', { state: completed.state }))
      return
    }
    draftServiceQrMediaId.value = String(completed.id)
    await ensureQrPreview(String(completed.id))
    ElMessage.success(t('admin.v2.contactConfig.uploaded'))
  } catch {
    ElMessage.error(t('admin.v2.contactConfig.uploadFailed'))
  } finally {
    uploading.value = false
    input.value = ''
  }
}

async function save(): Promise<void> {
  if (uploading.value) return // 上传在飞：按住保存，避免半程状态被当完整配置发出
  if (reason.value.trim().length < 2) {
    ElMessage.warning(t('admin.v2.contactConfig.reasonRequired'))
    return
  }
  if (summaryError.value) {
    ElMessage.warning(summaryError.value)
    return
  }
  // 清空确认：二维码是 C 端唯一客服引导，清空即隐藏入口——不要让运营手滑下线。
  if (loaded.value?.serviceQrMediaId && !draftServiceQrMediaId.value) {
    try {
      await ElMessageBox.confirm(t('admin.v2.contactConfig.clearConfirmBody'),
        t('admin.v2.contactConfig.clearConfirmTitle'), { type: 'warning' })
    } catch {
      return
    }
  }
  saving.value = true
  try {
    const cfg = await updateContactConfig({
      expectedVersion: version.value,
      reason: reason.value.trim(),
      // 空值不下发该键：JSON 序列化丢弃 undefined，服务端按"清空该项"解释缺席
      ...(draftServiceQrMediaId.value ? { serviceQrMediaId: draftServiceQrMediaId.value } : {}),
      ...(draftAnnouncement.value.trim() ? { announcement: draftAnnouncement.value.trim() } : {}),
    })
    applyConfig(cfg)
    ElMessage.success(t('admin.v2.contactConfig.saved'))
  } catch (error) {
    const record = error as { httpStatus?: number; code?: string }
    if (record.httpStatus === 409) {
      ElMessage.warning(t('admin.v2.contactConfig.conflict'))
      await load()
    } else {
      // 失败原话透出（media 不存在/校验/权限各有各的成因），不再折叠成一句"保存失败"；
      // nav-config / page-release 同款 describeActionFailure。
      ElMessage.error(describeActionFailure(error))
    }
  } finally {
    saving.value = false
  }
}

// 测试挂点：只读暴露 draft 与 loaded 原值（与 nav-config 页同范式）。
// uploading 一并暴露：在飞态测试通过 vm 置位驱动按钮禁用（未暴露时赋值落在
// 非响应式代理属性上，ref 本体不变，测试钉不住禁用态）。
defineExpose({
  version,
  reason,
  draftServiceQrMediaId,
  draftAnnouncement,
  qrPreviewUrl,
  loaded,
  uploading,
  load,
  save,
  clearQr,
  onUploadFileChange,
})

onMounted(() => {
  void load()
})
</script>

<style scoped>
.v2-contact-config__bar {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.v2-contact-config__title {
  font-weight: 600;
  font-size: 15px;
}
.v2-contact-config__meta {
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-contact-config__note {
  margin-bottom: 12px;
}
.v2-contact-config__layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 300px;
  gap: 16px;
}
@media (max-width: 1000px) {
  .v2-contact-config__layout {
    grid-template-columns: 1fr;
  }
}
.v2-contact-config__group {
  font-size: 14px;
  margin: 12px 0 10px;
  color: var(--feige-text-primary);
  border-left: 3px solid var(--feige-primary);
  padding-left: 8px;
}
.v2-contact-config__form {
  max-width: 560px;
}
.v2-contact-config__row {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
.v2-contact-config__qr {
  width: 140px;
  height: 140px;
  border-radius: 8px;
  background: var(--el-fill-color-light);
}
.v2-contact-config__qr--empty {
  display: flex;
  align-items: center;
  justify-content: center;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-contact-config__qr-warn {
  width: 100%;
  color: var(--feige-warning-text, #b7791f);
  font-size: 12px;
  line-height: 1.6;
}
.v2-contact-config__qr-actions {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.v2-contact-config__hidden {
  display: none;
}
.v2-contact-config__hint {
  color: var(--feige-text-secondary);
  font-size: 12px;
  margin-top: 6px;
}
.v2-contact-config__err {
  color: var(--feige-danger-text);
  font-size: 12px;
}
.v2-contact-config__phone {
  border: 1px solid var(--feige-border-color-strong, #b9cde6);
  border-radius: 12px;
  padding: 14px;
  background: var(--feige-surface-2);
}
.v2-contact-config__phone-title {
  font-size: 13px;
  font-weight: 600;
  margin-bottom: 10px;
}
.v2-contact-config__phone-card {
  background: var(--feige-surface);
  border-radius: 8px;
  padding: 14px;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
}
.v2-contact-config__phone-qr {
  width: 150px;
  height: 150px;
  background-size: contain;
  background-repeat: no-repeat;
  background-position: center;
  background-color: var(--feige-surface-sunken);
  border-radius: 6px;
}
.v2-contact-config__phone-hint,
.v2-contact-config__phone-announcement {
  font-size: 12px;
  color: var(--feige-text-secondary);
  text-align: center;
  line-height: 1.5;
}
.v2-contact-config__phone-off {
  font-size: 12px;
  color: var(--feige-text-secondary);
  padding: 20px 0;
}
.v2-contact-config__loadfail {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 10px;
  padding: 20px 18px;
  border: 1px dashed var(--feige-danger);
  border-radius: 10px;
  background: var(--feige-danger-bg, #fdecea);
  margin-bottom: 14px;
}
.v2-contact-config__loadfail strong {
  font-size: 14px;
  color: var(--feige-danger-text);
}
.v2-contact-config__loadfail p {
  margin: 6px 0 0;
}
</style>
