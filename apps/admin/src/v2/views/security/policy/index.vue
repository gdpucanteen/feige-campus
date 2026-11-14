<template>
  <div class="v2-security-policy">
    <el-skeleton v-if="loading" :rows="8" animated />

    <!--
      加载失败时**不渲染策略表单**：form 里的值只是前端默认值、不是服务端当前策略，
      渲染成可保存表单等于允许管理员用默认值静默覆盖线上安全策略（旧实现正是如此）。
    -->
    <div
      v-else-if="loadError !== ''"
      class="v2-security-policy__phase v2-security-policy__phase--error"
      data-test="policy-load-error"
    >
      <p>{{ loadError }}</p>
      <el-button @click="reloadAll">{{ t('admin.v2.common.retry') }}</el-button>
    </div>

    <template v-else>
      <!-- P1-07：登录/密码策略段只对 security.policy 可见；IP 白名单段独立按 security.ip-whitelist。 -->
      <template v-if="canPolicy">
      <!-- ── 登录安全 ─────────────────────────────────────────── -->
      <el-card class="v2-security-policy__card">
        <template #header>
          <span class="v2-security-policy__title">{{ t('admin.v2.security.policy.loginTitle') }}</span>
        </template>
        <el-form label-width="208px" class="v2-security-policy__form">
          <el-form-item :label="t('admin.v2.security.policy.maxFailedAttempts')">
            <el-input-number v-model="form.maxFailedAttempts" :min="3" :max="20" />
            <span class="v2-security-policy__hint">{{ t('admin.v2.security.policy.maxFailedAttemptsHint') }}</span>
          </el-form-item>
          <el-form-item :label="t('admin.v2.security.policy.lockoutMinutes')">
            <el-input-number v-model="form.lockoutMinutes" :min="1" :max="720" />
            <span class="v2-security-policy__hint">{{ t('admin.v2.security.policy.lockoutMinutesHint') }}</span>
          </el-form-item>
        </el-form>
      </el-card>

      <!-- ── 密码策略 ─────────────────────────────────────────── -->
      <el-card class="v2-security-policy__card">
        <template #header>
          <span class="v2-security-policy__title">{{ t('admin.v2.security.policy.passwordTitle') }}</span>
        </template>
        <el-form label-width="208px" class="v2-security-policy__form">
          <el-form-item :label="t('admin.v2.security.policy.minPasswordLength')">
            <el-input-number v-model="form.minPasswordLength" :min="10" :max="64" />
            <span class="v2-security-policy__hint">{{ t('admin.v2.security.policy.minPasswordLengthHint') }}</span>
          </el-form-item>
          <el-form-item :label="t('admin.v2.security.policy.requireUppercase')">
            <el-switch v-model="form.requireUppercase" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.security.policy.requireLowercase')">
            <el-switch v-model="form.requireLowercase" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.security.policy.requireDigit')">
            <el-switch v-model="form.requireDigit" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.security.policy.requireSpecialChar')">
            <el-switch v-model="form.requireSpecialChar" />
          </el-form-item>
        </el-form>
        <!-- 组成开关的真实作用面：注册 / 自助改密 / 管理员重置 / 密保重置都执行；
             存量口令与登录校验不受影响。改库后 ≤5s 生效（服务端 5s 短缓存）。 -->
        <p class="v2-security-policy__note">{{ t('admin.v2.security.policy.passwordCompositionHint') }}</p>
      </el-card>
      </template>

      <!-- ── IP 白名单（P1-07：独立键 security.ip-whitelist） ────────────── -->
      <el-card v-if="canIp" class="v2-security-policy__card">
        <template #header>
          <span class="v2-security-policy__title">{{ t('admin.v2.security.policy.ipWhitelistTitle') }}</span>
        </template>
        <p class="v2-security-policy__note">{{ t('admin.v2.security.policy.ipWhitelistNote') }}</p>

        <div class="v2-security-policy__add-row">
          <el-input
            v-model="newCidr"
            class="v2-security-policy__cidr-input"
            :placeholder="t('admin.v2.security.policy.cidrPlaceholder')"
            maxlength="64"
          />
          <el-input
            v-model="newNote"
            class="v2-security-policy__note-input"
            :placeholder="t('admin.v2.security.policy.notePlaceholder')"
            maxlength="256"
          />
          <el-button
            type="primary"
            :loading="addingIp"
            :disabled="newCidr.trim() === ''"
            @click="onAddIp"
          >
            {{ t('admin.v2.security.policy.addButton') }}
          </el-button>
        </div>

        <el-table v-loading="ipLoading" :data="ipRows" class="v2-security-policy__table">
          <el-table-column :label="t('admin.v2.security.policy.colCidr')" min-width="180">
            <template #default="{ row }">{{ asIp(row).cidr }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.security.policy.colNote')" min-width="180">
            <template #default="{ row }">{{ asIp(row).note || '—' }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.security.policy.colCreatedAt')" min-width="160">
            <template #default="{ row }">{{ formatRfc3339(asIp(row).createdAt) }}</template>
          </el-table-column>
          <el-table-column fixed="right" :label="t('admin.v2.common.colActions')" width="100">
            <template #default="{ row }">
              <el-button
                size="small"
                type="danger"
                :disabled="deletingIp === asIp(row).id"
                @click="onDeleteIp(asIp(row))"
              >
                {{ t('admin.v2.security.policy.deleteButton') }}
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-card>

      <!-- ── 登录告警（P1-07：属 security.policy 段） ────────────────── -->
      <template v-if="canPolicy">
      <el-card class="v2-security-policy__card">
        <template #header>
          <span class="v2-security-policy__title">{{ t('admin.v2.security.policy.alertTitle') }}</span>
        </template>
        <el-form label-width="208px" class="v2-security-policy__form">
          <el-form-item :label="t('admin.v2.security.policy.notifyNewDevice')">
            <el-switch v-model="form.notifyNewDevice" />
            <!-- 连续 N 次阈值（alert_new_device_threshold）后端键未开通：不提供可编辑控件，
                 否则界面像一个已生效的设置（改完保存成功、刷新回弹）。 -->
          </el-form-item>
          <el-form-item :label="t('admin.v2.security.policy.notifyNewIp')">
            <el-switch v-model="form.notifyNewIp" />
            <!-- 同上：alert_new_ip_threshold 未开通，阈值控件已移除 -->
          </el-form-item>
        </el-form>
      </el-card>

      <!-- ── 告警配置（业务阈值：异常订单/纠纷率） ── -->
      <el-card class="v2-security-policy__card">
        <template #header>
          <span class="v2-security-policy__title">{{ t('admin.v2.security.policy.alertConfigTitle') }}</span>
        </template>
        <p class="v2-security-policy__note">{{ t('admin.v2.security.policy.alertConfigNote') }}</p>
        <el-alert
          type="warning"
          :closable="false"
          show-icon
          class="v2-security-policy__alert"
          :title="t('admin.v2.security.policy.alertConfigNoConsumer')"
        />
        <el-form label-width="208px" class="v2-security-policy__form">
          <!-- 这两个阈值已落库、可回显，但当前版本没有任何消费方读取它们（无告警任务、
               指标与 Prometheus 规则也不读该值）。做成可编辑控件等于承诺"改完会告警"，
               因此显式 disabled，并把原因写在卡片里，直到接入告警消费方再开放。 -->
          <el-form-item :label="t('admin.v2.security.policy.abnormalOrderThreshold')">
            <el-input-number v-model="skeleton.abnormalOrderAlertThreshold" :min="1" :max="10000" disabled />
            <span class="v2-security-policy__hint">{{ t('admin.v2.security.policy.abnormalOrderThresholdHint') }}</span>
          </el-form-item>
          <el-form-item :label="t('admin.v2.security.policy.disputeRateThreshold')">
            <el-input-number v-model="skeleton.disputeRateAlertThreshold" :min="1" :max="100" :step="0.5" disabled />
            <span class="v2-security-policy__hint">{{ t('admin.v2.security.policy.disputeRateThresholdHint') }}</span>
          </el-form-item>
        </el-form>
      </el-card>

      <!-- ── 底部固定保存栏 ────────────────────────────────────── -->
      <div class="v2-security-policy__save-bar">
        <el-input v-model="mfaCode" class="v2-security-policy__mfa" maxlength="16"
                  :placeholder="t('admin.v2.users.otpPlaceholder')" />
        <el-button type="primary" :loading="saving" :disabled="!hasDirty || loading || loadError !== ''" @click="onSave">
          {{ t('admin.v2.security.policy.saveButton') }}
        </el-button>
      </div>
      </template>
    </template>
  </div>
</template>

<script setup lang="ts">
/**
 * 安全中心 · 安全策略设置（管理端）。
 *
 * 数据源（服务端 V2AdminSecurityController，V88）：
 *  - GET  /api/v2/admin/security/policy → `{ items: [{ key, value, description, updatedAt }] }`（全量 9 键，不翻页）
 *  - PUT  /api/v2/admin/security/policy  body `{ values: { key: value } }`（值以字符串承载，未知键 400）
 *  - GET/POST/DELETE /api/v2/admin/security/ip-whitelist（id 为 UUIDv7 字符串、note 可空）
 *
 * 键名照服务端白名单（下划线式，见 SecurityPolicyDefaults）：`login_max_failed_attempts` 等 9 枚。
 * 布尔值以 "true"/"false" 字符串往返。此前本地占位把响应写成 `{ key: {value,description} }` 映射、
 * 把更新写成扁平 `{ key: value }`、键名用点分式，均与真实接口不符——契约落地后全部对齐。
 *
 * 两条防御（2026-10-18 修复）：
 *  - 只有**成功读到服务端策略**才渲染表单；GET 失败渲染错误态并禁止保存——否则页面里的
 *    前端默认值会被误当成"当前策略"，一次保存就把线上安全策略静默覆盖成默认值。
 *  - 保存只提交与加载基线不同的键（dirty-only），不再整包 PUT 11 个键——两个管理员同时
 *    编辑不同分区时，后保存者不会再覆盖前者的修改。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  createSecurityIpWhitelistEntry,
  deleteSecurityIpWhitelistEntry,
  getSecurityPolicy,
  listSecurityIpWhitelist,
  updateSecurityPolicy,
  type SecurityIpWhitelistEntry,
} from '../../../api/admin'
import { describeActionFailure, describeLoadFailure } from '../../shared/errors'
import { formatRfc3339 } from '../../shared/format'
import { usePermissions } from '../../../shared/permissions'

const { t } = useI18n()
const permissions = usePermissions()
/** P1-07：本页两段独立权限——策略段与 IP 白名单段各自显隐，与服务端逐段接口键一致。 */
const canPolicy = computed(() => permissions.has('security.policy'))
const canIp = computed(() => permissions.has('security.ip-whitelist'))

// ── 策略表单 ─────────────────────────────────────────────────
interface PolicyForm {
  maxFailedAttempts: number
  lockoutMinutes: number
  minPasswordLength: number
  requireUppercase: boolean
  requireLowercase: boolean
  requireDigit: boolean
  requireSpecialChar: boolean
  notifyNewDevice: boolean
  notifyNewIp: boolean
}

/** 表单字段 → 服务端策略键（下划线式，与 SecurityPolicyDefaults 一一对应）。 */
const FORM_KEY_MAP: Record<keyof PolicyForm, string> = {
  maxFailedAttempts: 'login_max_failed_attempts',
  lockoutMinutes: 'login_lock_duration_minutes',
  minPasswordLength: 'password_min_length',
  requireUppercase: 'password_require_uppercase',
  requireLowercase: 'password_require_lowercase',
  requireDigit: 'password_require_digit',
  requireSpecialChar: 'password_require_special_char',
  notifyNewDevice: 'alert_on_new_device',
  notifyNewIp: 'alert_on_new_ip',
}

const loading = ref(false)
const saving = ref(false)
/** 安全策略/白名单属高风险动作：MFA 码走 X-MFA-Code 头。 */
const mfaCode = ref('')
/** 策略加载失败原因：非空时整页进入错误态，保存按钮不可用。 */
const loadError = ref('')
// 初值对齐服务端默认（SecurityPolicyDefaults.defaults()）：只在成功加载前占位，GET 失败时不会渲染成表单。
const form = reactive<PolicyForm>({
  maxFailedAttempts: 5,
  lockoutMinutes: 15,
  minPasswordLength: 10,
  requireUppercase: true,
  requireLowercase: true,
  requireDigit: true,
  requireSpecialChar: false,
  notifyNewDevice: true,
  notifyNewIp: true,
})

/**
 * 告警阈值与服务端策略键的映射。
 *  - abnormalOrderAlertThreshold → alert_abnormal_order_threshold（V91 已落库，可读写）
 *  - disputeRateAlertThreshold   → alert_dispute_rate_threshold（V91 已落库，可读写）
 *
 * 事实校正（2026-11-07）：这两条值**没有任何后端消费方**——`SecurityPolicyDefaults`
 * 里解析它们的方法没有调用点，既没有告警任务，指标与 Prometheus 规则也不读该值。
 * 落库 + 回显都在，但"改完会告警"不成立，所以控件显式 disabled 并在卡片上写明原因；
 * 等接入告警消费方（需要先定义"异常订单数/纠纷率"的口径）再放开编辑。
 *
 * 新设备/新 IP 的两个连续 N 次阈值（alert_new_device_threshold / alert_new_ip_threshold）
 * 后端策略键尚未开通：页面不提供控件（伪设置已移除），也不进本映射。
 */
const SKELETON_KEY_MAP = {
  abnormalOrderAlertThreshold: 'alert_abnormal_order_threshold',
  disputeRateAlertThreshold: 'alert_dispute_rate_threshold',
} as const

const skeleton = reactive({
  abnormalOrderAlertThreshold: 50,
  disputeRateAlertThreshold: 5,
})

/** 成功加载后的策略快照：保存只提交与它不同的键。用 ref 以让 hasDirty 跟踪"基线建立"这一事件。 */
const baselinePolicy = ref<Record<keyof PolicyForm, string> | null>(null)

function snapshotPolicy(): Record<keyof PolicyForm, string> {
  const snapshot = {} as Record<keyof PolicyForm, string>
  for (const key of Object.keys(FORM_KEY_MAP) as (keyof PolicyForm)[]) snapshot[key] = String(form[key])
  return snapshot
}

/**
 * 与加载基线的差异（服务端键名 → 字符串值）；未成功加载过则为空集合。
 *
 * <p>两个告警阈值不进本函数：它们没有消费方，控件已 disabled，提交它们只会让
 * "保存成功"看起来像"阈值已生效"。等接入告警消费方后再恢复编辑与提交。
 */
function dirtyValues(): Record<string, string> {
  const baseline = baselinePolicy.value
  if (!baseline) return {}
  const values: Record<string, string> = {}
  const currentPolicy = snapshotPolicy()
  for (const key of Object.keys(FORM_KEY_MAP) as (keyof PolicyForm)[]) {
    if (currentPolicy[key] !== baseline[key]) values[FORM_KEY_MAP[key]] = currentPolicy[key]
  }
  return values
}

/** 有改动才允许保存：整包提交会把"没打开过的分区"也当作新值写回。 */
const hasDirty = computed(() => loadError.value === '' && Object.keys(dirtyValues()).length > 0)

function toBool(v: unknown, fallback: boolean): boolean {
  if (typeof v === 'boolean') return v
  if (typeof v === 'string') return v.trim().toLowerCase() === 'true' || v === '1'
  if (typeof v === 'number') return v !== 0
  return fallback
}

function toNum(v: unknown, fallback: number): number {
  const n = Number(v)
  return Number.isFinite(n) ? n : fallback
}

async function loadPolicy(): Promise<void> {
  loading.value = true
  loadError.value = ''
  try {
    const { items } = await getSecurityPolicy()
    const byKey = new Map(items.map((item) => [item.key, item.value]))
    const read = (field: keyof PolicyForm): string | undefined => byKey.get(FORM_KEY_MAP[field])
    form.maxFailedAttempts = toNum(read('maxFailedAttempts'), form.maxFailedAttempts)
    form.lockoutMinutes = toNum(read('lockoutMinutes'), form.lockoutMinutes)
    form.minPasswordLength = toNum(read('minPasswordLength'), form.minPasswordLength)
    form.requireUppercase = toBool(read('requireUppercase'), form.requireUppercase)
    form.requireLowercase = toBool(read('requireLowercase'), form.requireLowercase)
    form.requireDigit = toBool(read('requireDigit'), form.requireDigit)
    form.requireSpecialChar = toBool(read('requireSpecialChar'), form.requireSpecialChar)
    form.notifyNewDevice = toBool(read('notifyNewDevice'), form.notifyNewDevice)
    form.notifyNewIp = toBool(read('notifyNewIp'), form.notifyNewIp)
    // V91 两条业务阈值：只做只读回显（无消费方，控件 disabled，不参与保存）
    skeleton.abnormalOrderAlertThreshold = toNum(
      byKey.get(SKELETON_KEY_MAP.abnormalOrderAlertThreshold), skeleton.abnormalOrderAlertThreshold)
    skeleton.disputeRateAlertThreshold = toNum(
      byKey.get(SKELETON_KEY_MAP.disputeRateAlertThreshold), skeleton.disputeRateAlertThreshold)
    // 只有这一次成功读取才建立"可保存"基线；此后的保存只发差异键。
    baselinePolicy.value = snapshotPolicy()
  } catch (cause) {
    // 关键：记错误态并把基线清空。渲染层据此整块替换掉表单，保存入口不可达。
    loadError.value = describeLoadFailure(cause)
    baselinePolicy.value = null
  } finally {
    loading.value = false
  }
}

async function onSave(): Promise<void> {
  if (saving.value || loading.value || loadError.value !== '') return
  const values = dirtyValues()
  if (Object.keys(values).length === 0) return
  saving.value = true
  try {
    await updateSecurityPolicy({ values }, mfaCode.value)
    baselinePolicy.value = snapshotPolicy()
    ElMessage.success(t('admin.v2.security.policy.saveSuccess'))
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    saving.value = false
  }
}

// ── IP 白名单 ─────────────────────────────────────────────────
const ipRows = ref<SecurityIpWhitelistEntry[]>([])
const ipLoading = ref(false)
const newCidr = ref('')
const newNote = ref('')
const addingIp = ref(false)
const deletingIp = ref<string | null>(null)

function asIp(row: unknown): SecurityIpWhitelistEntry {
  return row as SecurityIpWhitelistEntry
}

async function loadIpWhitelist(): Promise<void> {
  ipLoading.value = true
  try {
    const { items } = await listSecurityIpWhitelist()
    ipRows.value = items
  } catch (cause) {
    ElMessage.error(describeLoadFailure(cause))
  } finally {
    ipLoading.value = false
  }
}

async function onAddIp(): Promise<void> {
  if (addingIp.value) return
  const cidr = newCidr.value.trim()
  if (cidr === '') return
  addingIp.value = true
  try {
    await createSecurityIpWhitelistEntry({ cidr, note: newNote.value.trim() }, mfaCode.value)
    ElMessage.success(t('admin.v2.security.policy.addSuccess'))
    newCidr.value = ''
    newNote.value = ''
    await loadIpWhitelist()
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    addingIp.value = false
  }
}

async function onDeleteIp(row: SecurityIpWhitelistEntry): Promise<void> {
  try {
    await ElMessageBox.confirm(
      t('admin.v2.security.policy.deleteConfirm', { cidr: row.cidr }),
      t('admin.v2.security.policy.deleteConfirmTitle'),
      { type: 'warning', confirmButtonText: t('admin.v2.security.policy.deleteButton'), cancelButtonText: t('admin.v2.common.cancel') },
    )
  } catch {
    return
  }
  if (deletingIp.value !== null) return
  deletingIp.value = row.id
  try {
    await deleteSecurityIpWhitelistEntry(row.id, mfaCode.value)
    ElMessage.success(t('admin.v2.security.policy.deleteSuccess'))
    await loadIpWhitelist()
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    deletingIp.value = null
  }
}

function reloadAll(): void {
  // P1-07：只加载有权访问的段；无权段不请求（避免整页被一个 403 拖进错误态）。
  if (canPolicy.value) void loadPolicy()
  if (canIp.value) void loadIpWhitelist()
}

defineExpose({
  form, skeleton, ipRows, loading, saving, loadError, hasDirty,
  loadPolicy, loadIpWhitelist, reloadAll, onSave, canPolicy, canIp,
})

onMounted(async () => {
  // 先等权限键落地再决定加载哪几段：权限未知时 has() 是 fail-open，会把无权段也请求一遍。
  await permissions.reloadPermissions()
  reloadAll()
})
</script>

<style scoped>
.v2-security-policy__card {
  margin-bottom: 16px;
}
.v2-security-policy__alert {
  margin-bottom: 12px;
}
.v2-security-policy__phase {
  padding: 64px 0;
  text-align: center;
  color: var(--feige-text-secondary);
}
.v2-security-policy__phase--error {
  color: var(--feige-danger-text);
}
.v2-security-policy__title {
  font-weight: 600;
}
.v2-security-policy__note {
  margin: 0 0 12px;
  color: var(--feige-text-secondary);
  font-size: 12px;
  line-height: 1.6;
}
.v2-security-policy__form {
  max-width: 640px;
}
.v2-security-policy__hint {
  margin-left: 12px;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-security-policy__add-row {
  display: flex;
  gap: 8px;
  margin-bottom: 16px;
}
.v2-security-policy__cidr-input {
  flex: 0 0 260px;
}
.v2-security-policy__note-input {
  flex: 1;
}
.v2-security-policy__table {
  width: 100%;
}
.v2-security-policy__save-bar {
  position: sticky;
  bottom: 0;
  padding: 16px 0 8px;
  background: var(--feige-surface);
  border-top: 1px solid var(--feige-border-color);
  text-align: center;
}
</style>
