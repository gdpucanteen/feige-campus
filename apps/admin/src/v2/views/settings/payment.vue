<template>
  <div class="v2-payment-settings">
    <el-card>
      <template #header>
        <span class="v2-payment-settings__title">{{ t('admin.v2.paymentSettings.title') }}</span>
      </template>

      <!-- 密钥安全口径：页面只读，不提供在线填写与保存——变量只进部署环境 -->
      <el-alert
        type="warning"
        :closable="false"
        show-icon
        class="v2-payment-settings__alert"
        :title="t('admin.v2.paymentSettings.envAlertTitle')"
      />
      <el-alert
        type="info"
        :closable="false"
        show-icon
        class="v2-payment-settings__alert"
        :title="t('admin.v2.paymentSettings.failClosed')"
      />

      <div v-if="phase === 'loading'" class="v2-payment-settings__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="phase === 'error'" class="v2-payment-settings__phase v2-payment-settings__phase--error">
        <p>{{ errorText }}</p>
        <el-button @click="reload">{{ t('admin.v2.common.retry') }}</el-button>
      </div>

      <template v-else-if="view">
        <el-card
          v-for="channel in view.items"
          :key="channel.channel"
          class="v2-payment-settings__channel"
          shadow="never"
        >
          <template #header>
            <div class="v2-payment-settings__channel-head">
              <span class="v2-payment-settings__channel-label">{{ channel.label }}</span>
              <el-tag :type="channel.enabled ? 'success' : 'info'">
                {{ channel.enabled ? t('admin.v2.paymentSettings.enabled') : t('admin.v2.paymentSettings.disabled') }}
              </el-tag>
            </div>
          </template>

          <!-- 缺失清单是配置状态的"要办事项"：configured=false 的环境变量名，服务端原样下发 -->
          <el-alert
            v-if="channel.missingFields?.length"
            type="warning"
            :closable="false"
            show-icon
            class="v2-payment-settings__alert"
            :title="t('admin.v2.paymentSettings.missingTitle', { count: channel.missingFields.length, fields: listJoin(channel.missingFields) })"
            :description="t('admin.v2.paymentSettings.missingDesc')"
          />

          <el-table :data="channel.fields" class="v2-payment-settings__table">
            <el-table-column :label="t('admin.v2.paymentSettings.colEnv')" min-width="240">
              <template #default="{ row }">
                <code class="v2-payment-settings__code">{{ asField(row).envKey }}</code>
              </template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.paymentSettings.colDesc')" min-width="300">
              <template #default="{ row }">{{ asField(row).label }}</template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.paymentSettings.colConfigState')" width="110">
              <template #default="{ row }">
                <el-tag :type="asField(row).configured ? 'success' : 'danger'">
                  {{ asField(row).configured ? t('admin.v2.paymentSettings.configured') : t('admin.v2.paymentSettings.missing') }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.paymentSettings.colMasked')" min-width="140">
              <template #default="{ row }">
                <!-- maskedValue 只露尾缀且密钥类恒为 null：null 就如实显示「——」，绝不展示占位假值 -->
                <span v-if="asField(row).maskedValue" class="v2-payment-settings__masked">{{ asField(row).maskedValue }}</span>
                <span v-else class="v2-payment-settings__absent">——</span>
              </template>
            </el-table-column>
          </el-table>

          <template v-if="channel.callbacks?.length">
            <h3 class="v2-payment-settings__section">{{ t('admin.v2.paymentSettings.callbacksTitle') }}</h3>
            <el-descriptions :column="1" border>
              <el-descriptions-item
                v-for="callback in channel.callbacks"
                :key="callback.url"
                :label="callback.label"
              >
                <code class="v2-payment-settings__code">{{ callback.url }}</code>
              </el-descriptions-item>
            </el-descriptions>
          </template>

          <template v-if="channel.merchantRouting?.length">
            <h3 class="v2-payment-settings__section">{{ t('admin.v2.paymentSettings.merchantRoutingTitle') }}</h3>
            <el-descriptions :column="2" border>
              <el-descriptions-item
                v-for="route in channel.merchantRouting"
                :key="route.scope"
                :label="route.scope"
              >
                {{ route.valueMasked }}
              </el-descriptions-item>
            </el-descriptions>
          </template>

          <h3 class="v2-payment-settings__section">{{ t('admin.v2.paymentSettings.envSectionTitle') }}</h3>
          <el-collapse class="v2-payment-settings__collapse">
            <el-collapse-item :title="t('admin.v2.paymentSettings.envCollapseTitle')">
              <pre class="v2-payment-settings__env">{{ envSnippet(channel) }}</pre>
            </el-collapse-item>
          </el-collapse>
          <div class="v2-payment-settings__copy-bar">
            <el-button @click="copySnippet(channel)">{{ t('admin.v2.paymentSettings.copySnippet') }}</el-button>
            <span class="v2-payment-settings__copy-note">{{ t('admin.v2.paymentSettings.copyNote') }}</span>
          </div>
        </el-card>

        <el-alert
          type="info"
          :closable="false"
          show-icon
          class="v2-payment-settings__alert"
          :title="t('admin.v2.paymentSettings.whitelistTitle')"
        />

        <!-- V119 凭据保险柜：运行时状态 + 启停 + 上传保存（平台级权限；写操作 403 时如实提示） -->
        <h3 class="v2-payment-settings__section">{{ t('admin.v2.paymentVault.title') }}</h3>
        <el-alert
          type="info"
          :closable="false"
          show-icon
          class="v2-payment-settings__alert"
          :title="t('admin.v2.paymentVault.noteTitle')"
        />
        <el-alert
          v-if="!canManageVault"
          type="warning"
          :closable="false"
          show-icon
          class="v2-payment-settings__alert"
          data-test="vault-no-manage-permission"
          :title="t('admin.v2.paymentVault.noManagePermission')"
        />
        <div v-if="runtimePhase === 'loading'" class="v2-payment-settings__phase">{{ t('admin.v2.common.loading') }}</div>
        <!-- 拉取失败不再静默：给出失败原因 + 重试入口（写权限者可重试），否则管理区一片空白像没这功能 -->
        <div v-else-if="runtimePhase === 'error'" class="v2-payment-settings__phase v2-payment-settings__phase--error" data-test="vault-runtime-error">
          <p>{{ t('admin.v2.paymentVault.vaultRuntimeRetry') }}</p>
          <p>{{ runtimeError }}</p>
          <el-button v-if="canManageVault" @click="reloadRuntime">{{ t('admin.v2.common.retry') }}</el-button>
        </div>
        <el-card
          v-for="row in runtime.items"
          v-else-if="runtime"
          :key="row.channel"
          shadow="never"
          class="v2-payment-settings__channel"
        >
          <template #header>
            <div class="v2-payment-settings__channel-head">
              <span>{{ channelLabelOf(row.channel) }}</span>
              <el-tag :type="row.enabled ? 'success' : 'danger'">
                {{ row.enabled ? t('admin.v2.paymentVault.collecting') : t('admin.v2.paymentVault.stopped') }}
              </el-tag>
              <el-tag type="info" size="small">
                {{ row.source === 'DB' ? t('admin.v2.paymentVault.sourceVault') : t('admin.v2.paymentVault.sourceEnv') }}
              </el-tag>
            </div>
          </template>
          <el-alert
            v-if="row.decryptFailure"
            type="error"
            :closable="false"
            show-icon
            :title="row.decryptFailure"
            class="v2-payment-settings__alert"
          />
          <div v-if="canManageVault" class="v2-payment-settings__vault-bar">
            <el-button size="small" type="primary" @click="openUpload(row.channel)">
              {{ t('admin.v2.paymentVault.upload') }}
            </el-button>
            <el-button
              v-if="row.enabled"
              size="small"
              type="warning"
              :disabled="toggling"
              @click="toggle(row.channel, false)"
            >{{ t('admin.v2.paymentVault.disable') }}</el-button>
            <el-button
              v-else
              size="small"
              type="success"
              :disabled="toggling"
              @click="toggle(row.channel, true)"
            >{{ t('admin.v2.paymentVault.enable') }}</el-button>
          </div>
        </el-card>

        <h3 class="v2-payment-settings__section">{{ t('admin.v2.paymentSettings.stepsTitle') }}</h3>
        <ol class="v2-payment-settings__steps">
          <li>{{ t('admin.v2.paymentSettings.step1') }}</li>
          <li>{{ t('admin.v2.paymentSettings.step2') }}</li>
          <li>{{ t('admin.v2.paymentSettings.step3') }}</li>
          <li>{{ t('admin.v2.paymentSettings.step4') }}</li>
        </ol>

        <h3 class="v2-payment-settings__section">{{ t('admin.v2.paymentSettings.docsTitle') }}</h3>
        <ul class="v2-payment-settings__docs">
          <li><code>docs/operations/V2-RELEASE-CHECKLIST.md</code> — {{ t('admin.v2.paymentSettings.docsRelease') }}</li>
          <li><code>docs/operations/V2-OPERATIONS.md</code> — {{ t('admin.v2.paymentSettings.docsOps') }}</li>
        </ul>
      </template>
    </el-card>

    <!-- V119 上传/保存凭据对话框：机密字段只出不回（写入后表单清空，永不回显） -->
    <el-dialog
      v-model="uploadVisible"
      :title="t('admin.v2.paymentVault.dialogTitle', { channel: uploadChannelLabel })"
      width="720px"
      :close-on-click-modal="false"
    >
      <el-alert
        type="warning"
        :closable="false"
        show-icon
        class="v2-payment-settings__alert"
        :title="t('admin.v2.paymentVault.dialogNote')"
      />
      <el-form label-width="208px">
        <template v-if="uploadChannel === 'WECHAT'">
          <el-form-item label="AppID"><el-input v-model="uploadForm.appId" /></el-form-item>
          <el-form-item :label="t('admin.v2.paymentVault.f.merchantId')"><el-input v-model="uploadForm.merchantId" /></el-form-item>
          <el-form-item :label="t('admin.v2.paymentVault.f.serial')"><el-input v-model="uploadForm.certificateSerial" /></el-form-item>
          <el-form-item :label="t('admin.v2.paymentVault.f.apiV3Key')"><el-input v-model="uploadForm.apiV3Key" type="password" show-password /></el-form-item>
          <el-form-item :label="t('admin.v2.paymentVault.f.privatePem')">
            <el-input v-model="uploadForm.merchantPrivateKeyPem" type="textarea" :rows="4" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.paymentVault.f.platformCert')">
            <el-input v-model="uploadForm.platformCertificatePem" type="textarea" :rows="4" />
          </el-form-item>
        </template>
        <template v-else>
          <el-form-item :label="t('admin.v2.paymentVault.f.orgId')"><el-input v-model="uploadForm.orgId" /></el-form-item>
          <el-form-item :label="t('admin.v2.paymentVault.f.gatewayUrl')"><el-input v-model="uploadForm.gatewayUrl" placeholder="https://" /></el-form-item>
          <el-form-item label="AppID"><el-input v-model="uploadForm.appid" /></el-form-item>
          <el-form-item :label="t('admin.v2.paymentVault.f.privatePem')">
            <el-input v-model="uploadForm.merchantPrivateKeyPem" type="textarea" :rows="4" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.paymentVault.f.platformPub')">
            <el-input v-model="uploadForm.platformPublicKeyPem" type="textarea" :rows="4" />
          </el-form-item>
        </template>
        <el-form-item :label="t('admin.v2.paymentVault.f.reason')">
          <el-input v-model="uploadForm.reason" :placeholder="t('admin.v2.paymentVault.reasonPlaceholder')" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="uploadVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :loading="saving" @click="submitUpload">{{ t('admin.v2.paymentVault.save') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 支付渠道配置（实时状态页，不是表单）。
 *
 * 为什么没有"保存"按钮：支付密钥是生产凭据，按仓库安全约束只允许从服务器环境变量或
 * 密钥服务注入（docker-v2/.env.example 是唯一模板）；管理后台没有、也不该有把私钥
 * 提交进数据库/浏览器的通道。本页消费 GET /api/v2/admin/settings/payment-channels 的只读
 * 视图（configured/missingFields/maskedValue），服务端在未配置时按契约显式失败
 * （UnconfiguredPaymentGateway / CAPABILITY_NOT_CONFIGURED），不会伪装成功——
 * 页面把"缺哪些变量、填在哪、怎么验证"讲清楚，宁可少一个按钮也不给一个假按钮。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  getPaymentChannelRuntime,
  getPaymentChannelSettings,
  savePaymentChannelConfig,
  enablePaymentChannel,
  disablePaymentChannel,
  type PaymentChannelRuntimeStatus,
  type PaymentChannelsView,
} from '../../api/admin'
import { describeActionFailure, describeLoadFailure } from '../shared/errors'
import { listJoin } from '../shared/format'
import { usePermissions } from '../../shared/permissions'

type ChannelSettings = PaymentChannelsView['items'][number]
type ChannelField = ChannelSettings['fields'][number]

type Phase = 'loading' | 'error' | 'success'

const { t } = useI18n()
const { has: hasPermission } = usePermissions()
/** 凭据保存/启停是平台级写权限：校级管理员只保留状态查看，不渲染注定 403 的按钮。 */
const canManageVault = computed(() => hasPermission('settings.payment.manage'))

const phase = ref<Phase>('loading')
const errorText = ref('')
const view = ref<PaymentChannelsView | null>(null)

/** el-table 的插槽作用域把行标成 DefaultRow（Element Plus 不泛型化插槽），在这一处收窄。 */
function asField(row: unknown): ChannelField {
  return row as ChannelField
}

/**
 * 生成可直接粘贴的 .env 片段：每个变量一行 `KEY=`，值刻意留空，注释行取服务端下发的说明。
 * 只生成骨架，绝不回显任何已配置的值（maskedValue 也不进片段——那半截尾缀不是密钥，但没理由离开页面）。
 */
function envSnippet(channel: ChannelSettings): string {
  return channel.fields
    .map((field) => `# ${field.label}\n${field.envKey}=`)
    .join('\n\n')
}

/** 复制走浏览器剪贴板，值留空；粘贴目标在提示里钉死为部署环境，不引导回浏览器。 */
async function copySnippet(channel: ChannelSettings): Promise<void> {
  const text = envSnippet(channel)
  if (!navigator.clipboard) {
    ElMessage.error(t('admin.v2.paymentSettings.clipboardUnavailable'))
    return
  }
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success(t('admin.v2.paymentSettings.copied', { channel: channel.label }))
  } catch {
    ElMessage.error(t('admin.v2.paymentSettings.copyFailed'))
  }
}

async function reload(): Promise<void> {
  phase.value = 'loading'
  errorText.value = ''
  try {
    view.value = await getPaymentChannelSettings()
    phase.value = 'success'
  } catch (cause) {
    view.value = null
    errorText.value = describeLoadFailure(cause)
    phase.value = 'error'
  }
}

// ---------------------------------------------------------------- V119 凭据保险柜

const runtimePhase = ref<'loading' | 'ready' | 'error'>('loading')
const runtime = ref<PaymentChannelRuntimeStatus | null>(null)
/** 拉取失败的原因（describeLoadFailure 原话）：错误分支要显示它，不能只留一个裸"错误"相位。 */
const runtimeError = ref('')
const toggling = ref(false)
const saving = ref(false)
const uploadVisible = ref(false)
const uploadChannel = ref<'WECHAT' | 'TIANQUE'>('WECHAT')

const emptyUpload = {
  appId: '', merchantId: '', certificateSerial: '', apiV3Key: '',
  merchantPrivateKeyPem: '', platformCertificatePem: '',
  orgId: '', gatewayUrl: '', appid: '', platformPublicKeyPem: '', reason: '',
}
const uploadForm = reactive({ ...emptyUpload })

const uploadChannelLabel = computed(() => channelLabelOf(uploadChannel.value))

function channelLabelOf(channel: string): string {
  return channel === 'WECHAT' ? t('admin.v2.paymentVault.channelWechat') : t('admin.v2.paymentVault.channelTianque')
}

async function reloadRuntime(): Promise<void> {
  runtimePhase.value = 'loading'
  try {
    runtime.value = await getPaymentChannelRuntime()
    runtimePhase.value = 'ready'
    runtimeError.value = ''
  } catch (cause) {
    // 运行时状态拉不到（旧权限/旧版本）：不再静默降级——错误相位渲染失败原因与重试入口，
    // 否则管理区一片空白，管理员会把"没权限/没加载出来"读成"没这个功能"。
    runtime.value = null
    runtimeError.value = describeLoadFailure(cause)
    runtimePhase.value = 'error'
  }
}

function openUpload(channel: string): void {
  uploadChannel.value = channel === 'WECHAT' ? 'WECHAT' : 'TIANQUE'
  Object.assign(uploadForm, emptyUpload)
  uploadVisible.value = true
}

/** 提交保存：材料只进不出——无论成败，表单立即清空（不回显、不留浏览器内存）。 */
async function submitUpload(): Promise<void> {
  if (saving.value) return
  if (!uploadForm.reason || uploadForm.reason.trim().length < 2) {
    ElMessage.warning(t('admin.v2.paymentVault.reasonRequired'))
    return
  }
  saving.value = true
  try {
    const receipt = await savePaymentChannelConfig(uploadChannel.value, {
      ...uploadForm,
      reason: uploadForm.reason.trim(),
    })
    ElMessage.success(t('admin.v2.paymentVault.saved', {
      channel: channelLabelOf(receipt.channel), version: receipt.version,
    }))
    uploadVisible.value = false
    await reloadRuntime()
  } catch (cause) {
    // 403=非平台管理员；400=材料校验失败——服务端原话透出，材料绝不在错误里回显。
    ElMessage.error(describeActionFailure(cause))
  } finally {
    Object.assign(uploadForm, emptyUpload)
    saving.value = false
  }
}

async function toggle(channel: string, enabled: boolean): Promise<void> {
  if (toggling.value) return
  const label = channelLabelOf(channel)
  try {
    await ElMessageBox.confirm(
      enabled ? t('admin.v2.paymentVault.enableConfirm', { channel: label })
        : t('admin.v2.paymentVault.disableConfirm', { channel: label }),
      t('admin.v2.paymentVault.toggleTitle'),
      { type: 'warning', confirmButtonText: t('admin.v2.common.confirm'), cancelButtonText: t('admin.v2.common.cancel') },
    )
  } catch {
    return
  }
  let reason: string
  try {
    const answer = await ElMessageBox.prompt(
      t('admin.v2.paymentVault.reasonPrompt'),
      t('admin.v2.paymentVault.toggleTitle', { action: '' }),
      {
        inputPlaceholder: t('admin.v2.paymentVault.reasonPlaceholder'),
        inputPattern: /^[\s\S]{2,200}$/,
        inputErrorMessage: t('admin.v2.paymentVault.reasonLengthError'),
      },
    )
    reason = (answer.value ?? '').trim()
  } catch {
    return
  }
  toggling.value = true
  try {
    const receipt = enabled
      ? await enablePaymentChannel(channel as 'WECHAT' | 'TIANQUE', reason)
      : await disablePaymentChannel(channel as 'WECHAT' | 'TIANQUE', reason)
    ElMessage.success(receipt.enabled
      ? t('admin.v2.paymentVault.enabledMsg', { channel: label })
      : t('admin.v2.paymentVault.disabledMsg', { channel: label }))
    await reloadRuntime()
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    toggling.value = false
  }
}

defineExpose({ phase, errorText, view, reload, envSnippet, copySnippet })

onMounted(() => {
  void reload()
  void reloadRuntime()
})
</script>

<style scoped>
.v2-payment-settings {
  display: flex;
  flex-direction: column;
  gap: var(--feige-space-6);
}

.v2-payment-settings__title {
  font-weight: 600;
}

.v2-payment-settings__alert {
  margin-bottom: 12px;
}

.v2-payment-settings__phase {
  padding: 48px 0;
  text-align: center;
  color: var(--feige-text-secondary, #5a6e8a);
}

.v2-payment-settings__phase--error {
  color: var(--el-color-danger, #c2413b);
}

.v2-payment-settings__channel {
  margin-bottom: 16px;
}

.v2-payment-settings__channel-head {
  display: flex;
  align-items: center;
  gap: 12px;
}

.v2-payment-settings__channel-label {
  font-weight: 600;
}

.v2-payment-settings__section {
  margin: 20px 0 12px;
  font-size: 15px;
  color: var(--feige-text-primary);
}

.v2-payment-settings__table {
  width: 100%;
}

.v2-payment-settings__code {
  font-family: var(--el-font-family-mono, 'SFMono-Regular', Consolas, monospace);
  font-size: 12px;
  background: var(--feige-surface);
  border: 1px solid var(--feige-border-color);
  border-radius: 4px;
  padding: 2px 6px;
  word-break: break-all;
}

.v2-payment-settings__masked {
  font-family: var(--el-font-family-mono, 'SFMono-Regular', Consolas, monospace);
  font-size: 12px;
}

.v2-payment-settings__absent {
  color: var(--feige-text-secondary, #5a6e8a);
}

.v2-payment-settings__collapse {
  margin-bottom: 12px;
}

.v2-payment-settings__env {
  margin: 0;
  padding: 12px;
  font-family: var(--el-font-family-mono, 'SFMono-Regular', Consolas, monospace);
  font-size: 12px;
  line-height: 1.7;
  background: var(--feige-surface);
  border: 1px solid var(--feige-border-color);
  border-radius: 6px;
  white-space: pre-wrap;
  word-break: break-all;
}

.v2-payment-settings__copy-bar {
  display: flex;
  align-items: center;
  gap: 12px;
}

.v2-payment-settings__copy-note {
  font-size: 12px;
  color: var(--feige-text-secondary);
}

.v2-payment-settings__steps {
  margin: 0;
  padding-left: 20px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  font-size: 13px;
  color: var(--feige-text-regular);
  line-height: 1.6;
}

.v2-payment-settings__docs {
  margin: 0;
  padding-left: 20px;
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: 13px;
  color: var(--feige-text-regular);
}
</style>
