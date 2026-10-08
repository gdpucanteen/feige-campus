<template>
  <div class="v2-payment-settings">
    <el-card>
      <template #header>
        <span class="v2-payment-settings__title">{{ t('admin.v2.paymentSettings.title') }}</span>
      </template>

      <el-alert
        type="warning"
        :closable="false"
        show-icon
        class="v2-payment-settings__alert"
        :title="t('admin.v2.paymentSettings.intro')"
      />
      <el-alert
        type="info"
        :closable="false"
        show-icon
        class="v2-payment-settings__alert"
        :title="t('admin.v2.paymentSettings.failClosed')"
      />

      <!-- 环境变量清单：只展示变量名与用途，值永远只存在于服务器环境里 -->
      <h3 class="v2-payment-settings__section">{{ t('admin.v2.paymentSettings.envTitle') }}</h3>
      <el-table
        :data="ENV_ITEMS"
        class="v2-payment-settings__table"
      >
        <el-table-column
          prop="name"
          :label="t('admin.v2.paymentSettings.colEnvVar')"
          min-width="240"
        >
          <template #default="{ row }">
            <code class="v2-payment-settings__code">{{ (row as EnvItem).name }}</code>
          </template>
        </el-table-column>
        <el-table-column
          prop="desc"
          :label="t('admin.v2.paymentSettings.colEnvDesc')"
          min-width="320"
        >
          <template #default="{ row }">{{ (row as EnvItem).desc }}</template>
        </el-table-column>
      </el-table>

      <h3 class="v2-payment-settings__section">{{ t('admin.v2.paymentSettings.callbackTitle') }}</h3>
      <el-table
        :data="CALLBACK_ITEMS"
        class="v2-payment-settings__table"
      >
        <el-table-column
          prop="env"
          :label="t('admin.v2.paymentSettings.colEnvVar')"
          min-width="280"
        >
          <template #default="{ row }">
            <code class="v2-payment-settings__code">{{ (row as CallbackItem).env }}</code>
          </template>
        </el-table-column>
        <el-table-column
          prop="path"
          :label="t('admin.v2.paymentSettings.colCallbackPath')"
          min-width="300"
        >
          <template #default="{ row }">
            <code class="v2-payment-settings__code">{{ (row as CallbackItem).path }}</code>
          </template>
        </el-table-column>
      </el-table>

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
    </el-card>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 支付渠道配置（说明页，不是表单）。
 *
 * 为什么没有"保存"按钮：支付密钥是生产凭据，按仓库安全约束只允许从服务器环境变量或
 * 密钥服务注入（docker-v2/.env.example 是唯一模板）；管理后台没有、也不该有把私钥
 * 提交进数据库/浏览器的通道。服务端在未配置时按契约显式失败
 * （UnconfiguredPaymentGateway / CAPABILITY_NOT_CONFIGURED），不会伪装成功——
 * 本页把该配什么、配在哪、怎么验证讲清楚，宁可少一个按钮也不给一个假按钮。
 */
import { useI18n } from 'vue-i18n'

const { t } = useI18n()

/** 缺译回退：键没有对应译文（t 返回键名本身）时退回中文 fallback，绝不把键名裸奔到界面。 */
function tr(tFn: (k: string) => string, key: string, fallback: string): string {
  const label = tFn(`admin.v2.paymentSettings.${key}`)
  return label === `admin.v2.paymentSettings.${key}` ? fallback : label
}

interface EnvItem {
  name: string
  desc: string
}

interface CallbackItem {
  env: string
  path: string
}

/**
 * 变量名照 docker-v2/.env.example 原文；描述走 envDesc_* i18n 键，
 * 缺译时回退中文（与侧边栏菜单同一套回退口径）。
 */
const ENV_ITEMS: EnvItem[] = [
  { name: 'WECHAT_APP_ID', desc: tr(t, 'envDesc_WECHAT_APP_ID', '微信 AppID（小程序/公众号主体）') },
  { name: 'WECHAT_APP_SECRET', desc: tr(t, 'envDesc_WECHAT_APP_SECRET', '微信 AppSecret（登录会话用）') },
  { name: 'WECHAT_MCH_ID', desc: tr(t, 'envDesc_WECHAT_MCH_ID', '微信支付商户号') },
  { name: 'WECHAT_API_V3_KEY', desc: tr(t, 'envDesc_WECHAT_API_V3_KEY', '微信支付 APIv3 密钥（32 字节）') },
  { name: 'WECHAT_MCH_SERIAL_NO', desc: tr(t, 'envDesc_WECHAT_MCH_SERIAL_NO', '商户 API 证书序列号') },
  { name: 'WECHAT_CERT_PATH', desc: tr(t, 'envDesc_WECHAT_CERT_PATH', '微信平台证书路径（容器内挂载路径，如 /run/secrets/wechat_cert.pem）') },
  { name: 'WECHAT_PRIVATE_KEY_PATH', desc: tr(t, 'envDesc_WECHAT_PRIVATE_KEY_PATH', '商户 API 私钥路径（容器内挂载路径，如 /run/secrets/wechat_key.pem）') },
  { name: 'TIANQUE_MERCHANT_KEY', desc: tr(t, 'envDesc_TIANQUE_MERCHANT_KEY', '天阙备用渠道商户密钥') },
  { name: 'PAYMENT_CALLBACK_IP_WHITELIST', desc: tr(t, 'envDesc_WHITELIST', '回调出口白名单（可选；留空 = 不启用白名单校验）') },
]

const CALLBACK_ITEMS: CallbackItem[] = [
  { env: 'PAYMENT_CALLBACK_URL', path: '/api/v2/callbacks/wechat/pay' },
  { env: 'PAYMENT_CALLBACK_REFUND_URL', path: '/api/v2/callbacks/wechat/refund' },
  { env: 'PAYMENT_CALLBACK_TRANSFER_URL', path: '/api/v2/callbacks/wechat/transfer' },
]

defineExpose({ ENV_ITEMS, CALLBACK_ITEMS })
</script>

<style scoped>
.v2-payment-settings__title {
  font-weight: 600;
}

.v2-payment-settings__alert {
  margin-bottom: 12px;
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
