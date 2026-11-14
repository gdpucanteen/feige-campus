<template>
  <div class="v2-access-policy">
    <el-card>
      <template #header>
        <div class="v2-access-policy__bar">
          <span class="v2-access-policy__title">{{ t('admin.v2.accessPolicy.title') }}</span>
          <el-input
            v-model="schoolId"
            class="v2-access-policy__school"
            :placeholder="t('admin.v2.accessPolicy.schoolPlaceholder')"
            clearable
            @keyup.enter="onLoad"
          />
          <el-button :loading="loading" :disabled="saving" @click="onLoad">{{ t('admin.v2.accessPolicy.loadButton') }}</el-button>
        </div>
      </template>

      <p class="v2-access-policy__note">{{ t('admin.v2.accessPolicy.loadHint') }}</p>
      <p v-if="defaultTenantId !== ''" class="v2-access-policy__note">
        {{ t('admin.v2.accessPolicy.defaultSchool') }} {{ defaultTenantName === '' ? defaultTenantId : `${defaultTenantName}（${defaultTenantId}）` }}
      </p>

      <div v-if="loading" class="v2-access-policy__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="loadError !== ''" class="v2-access-policy__phase v2-access-policy__phase--error">
        <p>{{ loadError }}</p>
        <el-button :disabled="schoolId.trim() === ''" @click="onLoad">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="policy === null" :description="t('admin.v2.accessPolicy.notLoaded')" />

      <template v-else>
        <el-descriptions :column="2" border class="v2-access-policy__meta">
          <el-descriptions-item :label="t('admin.v2.common.colTenant')">{{ policy.tenantId || t('admin.v2.common.notIssued') }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.accessPolicy.labelPolicyVersion')">{{ policy.policyVersion || t('admin.v2.common.notIssued') }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.accessPolicy.labelUpdatedAt')">{{ formatRfc3339(policy.updatedAt) || t('admin.v2.common.notIssued') }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.accessPolicy.labelUpdatedBy')">
            <span v-if="policy.updatedBy">{{ policy.updatedBy }}</span>
            <span v-else class="v2-access-policy__absent">{{ t('admin.v2.common.notIssued') }}</span>
          </el-descriptions-item>
        </el-descriptions>

        <el-form label-width="208px" class="v2-access-policy__form">
          <el-form-item :label="t('admin.v2.accessPolicy.labelMode')">
            <el-select v-model="form.mode" class="v2-access-policy__mode" :disabled="saving">
              <el-option
                v-for="mode in MODE_DOMAIN"
                :key="mode"
                :label="modeText(mode)"
                :value="mode"
              />
            </el-select>
          </el-form-item>
          <el-form-item :label="t('admin.v2.accessPolicy.labelVerificationGate')">
            <!-- 只读事实：studentVerificationEnabled 不在更新请求里（由 mode 推导），本页只展示服务端下发的值 -->
            <el-tag :type="policy.studentVerificationEnabled === true ? 'success' : 'info'">
              {{ policy.studentVerificationEnabled === undefined ? t('admin.v2.common.notIssued') : (policy.studentVerificationEnabled ? t('admin.v2.accessPolicy.gateOn') : t('admin.v2.accessPolicy.gateOff')) }}
            </el-tag>
          </el-form-item>
          <el-form-item :label="t('admin.v2.accessPolicy.labelReason')" required>
            <el-input v-model="reason" type="textarea" :rows="2" maxlength="512" show-word-limit
                      :disabled="saving" :placeholder="t('admin.v2.accessPolicy.reasonPlaceholder')" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.users.labelOtp')">
            <!-- 高风险动作走 AdminMfaService#requireSecondFactor：角色开了 MFA 缺码即 403 AUTH_MFA_REQUIRED。
                 客户端不强制填写（服务端才是裁决方），但要把这条前置说清楚。 -->
            <el-input v-model="otpCode" maxlength="16" :disabled="saving"
                      :placeholder="t('admin.v2.verification.otpPlaceholder')" />
          </el-form-item>
          <el-form-item>
            <el-button :disabled="saving" @click="resetForm">{{ t('admin.v2.accessPolicy.reloadButton') }}</el-button>
            <el-button type="primary" :loading="saving" @click="onSave">{{ t('admin.v2.accessPolicy.saveButton') }}</el-button>
          </el-form-item>
        </el-form>
      </template>
    </el-card>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：学校访问策略（GET/PUT /api/v2/admin/schools/{tenantId}/access-policy）。
 *
 * 契约要点：
 *  - `tenantId` 是路径参数（可视化范围内任一学校），越权读取/写入由服务端 403/404 裁决，
 *    本页把错误原文如实展示（describeLoadFailure / describeActionFailure），不猜测原因。
 *  - **本接口真正能改的只有 `mode`**（2026-10-12 核对）：`studentVerificationEnabled` 由 mode 推导
 *    （控制器写的是 `body.mode() != OFF`），`anonymousPublishAllowed` / `externalViewerAllowed`
 *    在身份域 `SchoolAccessPolicy` 记录里根本不存在——请求体收下后无人读取、响应侧也永不下发。
 *    因此本页**不再提供那两个开关**：给出一个"点得动、提交 200、什么都没变"的开关，比不给更糟。
 *    契约同步删掉了那 4 个幽灵属性（登记见 docs/operations/V2-OPERATIONS.md §1.7）。
 *  - `reason` **必填**：交付层是 `@NotBlank @Size(max=512)`，缺位直接 400（不是"可选进审计"）。
 *  - `otpCode` 条件必填：`changePolicy` 走 `AdminMfaService#requireSecondFactor(ACCESS_POLICY_CHANGE)`，
 *    角色开了 MFA 缺码即 403 AUTH_MFA_REQUIRED。客户端不强制填写，但把这条前置说清楚。
 *  - `expectedVersion` 照发（契约声明），但**它不是并发安全的依据**：`ChangePolicyCommand` 没有这一格，
 *    CAS 在库内按行版本自比对。409 仍可能由真并发写入触发，故冲突分支保留"重读最新版本"的处理。
 *  - 默认预填当前管理员的 tenantId（/auth/me）；拿不到就留空，不猜一个学校。
 */
import { onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { getAccessPolicy, updateAccessPolicy, type SchoolAccessPolicy } from '../../api/admin'
import { me } from '../../api/auth'
import { describeActionFailure, describeLoadFailure, presentError } from '../shared/errors'
import { formatRfc3339 } from '../shared/format'
import type { components } from '@api-schema'

type Schemas = components['schemas']
/** 契约 SchoolAccessPolicyMode：候选值直接取自生成类型，页面编不出服务端不收的模式。 */
type AccessPolicyMode = Schemas['SchoolAccessPolicy']['mode']

const { t } = useI18n()

const MODE_DOMAIN: readonly AccessPolicyMode[] = ['OFF', 'VERIFIED_ONLY', 'VERIFIED_SAME_SCHOOL']

const schoolId = ref('')
const loading = ref(false)
const saving = ref(false)
const loadError = ref('')
const policy = ref<SchoolAccessPolicy | null>(null)

/** 当前管理员的租户上下文（/auth/me）：仅用于默认预填，越权仍由服务端裁决。 */
const defaultTenantId = ref('')
const defaultTenantName = ref('')

/** 表单快照：只有 mode 一格是真输入；expectedVersion 永远来自**已加载行**，不接受手填。 */
const form = ref<{
  mode: AccessPolicyMode
}>({
  mode: 'OFF',
})

/** 审计理由（必填，≤512）与二次因子口令。两者都在每次变更后清空，不跨操作残留。 */
const reason = ref('')
const otpCode = ref('')

function modeText(mode: AccessPolicyMode): string {
  return t(`admin.v2.accessPolicy.mode_${mode}`)
}

function applyPolicy(loaded: SchoolAccessPolicy): void {
  policy.value = loaded
  form.value = { mode: loaded.mode }
}

function resetForm(): void {
  if (policy.value !== null) applyPolicy(policy.value)
  reason.value = ''
  otpCode.value = ''
}

async function load(): Promise<void> {
  const tenantId = schoolId.value.trim()
  if (tenantId === '') return
  loading.value = true
  loadError.value = ''
  try {
    applyPolicy(await getAccessPolicy(tenantId))
  } catch (cause) {
    policy.value = null
    loadError.value = describeLoadFailure(cause)
  } finally {
    loading.value = false
  }
}

function onLoad(): void {
  void load()
}

async function save(): Promise<void> {
  const tenantId = schoolId.value.trim()
  const loaded = policy.value
  if (tenantId === '' || loaded === null || saving.value) return
  const note = reason.value.trim()
  if (note === '') {
    // 服务端 @NotBlank：理由空就等于这次变更根本不成立，别把必然的 400 当"待办"发出去
    ElMessage.warning(t('admin.v2.accessPolicy.reasonRequired'))
    return
  }
  saving.value = true
  const otp = otpCode.value.trim()
  try {
    const body: Schemas['SchoolAccessPolicyUpdateRequest'] = {
      mode: form.value.mode,
      expectedVersion: loaded.policyVersion,
      reason: note.slice(0, 512),
      // 口令空就不带这一格：带上空串等于给服务端递一个"我提交了错误口令"的判定依据
      ...(otp === '' ? {} : { otpCode: otp }),
    }
    const saved = await updateAccessPolicy(tenantId, body)
    applyPolicy(saved)
    // 理由与口令都是一次性输入：成功后立刻清空，避免下一次变更把上一条理由当成本次动机记进审计
    reason.value = ''
    otpCode.value = ''
    ElMessage.success(t('admin.v2.accessPolicy.saveSuccess', { version: saved.policyVersion }))
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
    // 409（真并发写入）：本地这份版本已过期，重新读取让管理员基于最新事实改，而不是对着旧版本反复撞 409。
    if (presentError(cause).code === 'OPTIMISTIC_LOCK_CONFLICT') await load()
  } finally {
    saving.value = false
  }
}

function onSave(): void {
  void save()
}

defineExpose({
  schoolId, loading, saving, loadError, policy, form, reason, otpCode, defaultTenantId,
  load, save, resetForm, MODE_DOMAIN,
})

onMounted(() => {
  // 只拿租户上下文做默认预填；拿不到（会话异常/字段缺失）就保持空输入，按最小权限不猜学校。
  me({ skipCache: true }).then((user) => {
    if (user.tenantId === undefined) return
    defaultTenantId.value = user.tenantId
    defaultTenantName.value = user.tenantName ?? ''
    if (schoolId.value.trim() === '') {
      schoolId.value = user.tenantId
      void load()
    }
  }).catch(() => {
    defaultTenantId.value = ''
  })
})
</script>

<style scoped>
.v2-access-policy__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-access-policy__title {
  font-weight: 600;
}
.v2-access-policy__school {
  width: 260px;
}
.v2-access-policy__note {
  margin: 0 0 8px;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-access-policy__phase {
  padding: 48px 0;
  text-align: center;
  color: var(--feige-text-secondary);
}
.v2-access-policy__phase--error {
  color: var(--feige-danger-text);
}
.v2-access-policy__meta {
  margin-bottom: 16px;
}
.v2-access-policy__form {
  max-width: 820px;
}
.v2-access-policy__mode {
  width: 280px;
}
.v2-access-policy__absent {
  color: var(--feige-text-secondary);
  font-size: 12px;
}
</style>
