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
            :title="t('admin.v2.paymentSettings.missingTitle', { count: channel.missingFields.length, fields: channel.missingFields.join('、') })"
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
import { onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { getPaymentChannelSettings, type PaymentChannelsView } from '../../api/admin'
import { describeLoadFailure } from '../shared/errors'

type ChannelSettings = PaymentChannelsView['items'][number]
type ChannelField = ChannelSettings['fields'][number]

type Phase = 'loading' | 'error' | 'success'

const { t } = useI18n()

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

defineExpose({ phase, errorText, view, reload, envSnippet, copySnippet })

onMounted(() => {
  void reload()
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
  color: var(--feige-text-secondary, #646a73);
}

.v2-payment-settings__phase--error {
  color: var(--el-color-danger, #d03050);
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
  background: var(--feige-primary-5, rgba(79, 70, 229, 0.05));
  border-radius: 4px;
  padding: 2px 6px;
  word-break: break-all;
}

.v2-payment-settings__masked {
  font-family: var(--el-font-family-mono, 'SFMono-Regular', Consolas, monospace);
  font-size: 12px;
}

.v2-payment-settings__absent {
  color: var(--feige-text-secondary, #a8abb2);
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
  background: var(--feige-primary-5, rgba(79, 70, 229, 0.05));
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
