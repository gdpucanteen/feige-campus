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
          <el-descriptions-item :label="t('admin.v2.common.colTenant')">{{ policy.tenantId }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.accessPolicy.labelPolicyVersion')">{{ policy.policyVersion }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.accessPolicy.labelUpdatedAt')">{{ formatRfc3339(policy.updatedAt) }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.accessPolicy.labelUpdatedBy')">
            <span v-if="policy.updatedBy">{{ policy.updatedBy }}</span>
            <span v-else class="v2-access-policy__absent">{{ t('admin.v2.common.notIssued') }}</span>
          </el-descriptions-item>
        </el-descriptions>

        <el-form label-width="220px" class="v2-access-policy__form">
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
          <el-form-item :label="t('admin.v2.accessPolicy.labelAnonymousPublish')">
            <el-switch v-model="form.anonymousPublishAllowed" :disabled="saving" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.accessPolicy.labelExternalViewer')">
            <el-switch v-model="form.externalViewerAllowed" :disabled="saving" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.accessPolicy.labelVerificationGate')">
            <!-- 只读事实：studentVerificationEnabled 不在更新请求里（开关归属认证模块），本页只展示服务端下发的值 -->
            <el-tag :type="policy.studentVerificationEnabled === true ? 'success' : 'info'">
              {{ policy.studentVerificationEnabled === undefined ? t('admin.v2.common.notIssued') : (policy.studentVerificationEnabled ? t('admin.v2.accessPolicy.gateOn') : t('admin.v2.accessPolicy.gateOff')) }}
            </el-tag>
          </el-form-item>
          <el-form-item>
            <el-button :disabled="saving" @click="resetForm">{{ t('admin.v2.accessPolicy.reloadButton') }}</el-button>
            <el-button type="primary" :loading="saving" @click="onSave">{{ t('admin.v2.accessPolicy.saveButton') }}</el-button>
          </el-form-item>
        </el-form>
        <p class="v2-access-policy__note">{{ t('admin.v2.accessPolicy.optimisticNote') }}</p>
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
 *  - 更新走乐观锁：`expectedVersion` 用**已加载的 policyVersion** 回填，不一致服务端回
 *    409 OPTIMISTIC_LOCK_CONFLICT —— 此时自动重新读取最新版本，并明确告诉管理员"刚才那次没生效"。
 *  - `studentVerificationEnabled` 是策略**读接口**下发的只读事实（更新请求体没有这一格），
 *    页面只展示，不提供开关——提供就等于让管理员以为填了会保存。
 *  - 默认预填当前管理员的 tenantId（/auth/me）；拿不到就留空，不猜一个学校。
 */
import { onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { getAccessPolicy, updateAccessPolicy, type SchoolAccessPolicy } from '../../api/admin'
import { me } from '../../api/auth'
import { describeActionFailure, describeLoadFailure, presentError } from '../shared/errors'
import { formatRfc3339 } from '../shared/format'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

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

/** 表单快照：mode + 两个可选布尔。expectedVersion 永远来自**已加载行**，不接受手填。 */
const form = ref<{
  mode: AccessPolicyMode
  anonymousPublishAllowed: boolean
  externalViewerAllowed: boolean
}>({
  mode: 'OFF',
  anonymousPublishAllowed: false,
  externalViewerAllowed: false,
})

function modeText(mode: AccessPolicyMode): string {
  return t(`admin.v2.accessPolicy.mode_${mode}`)
}

function applyPolicy(loaded: SchoolAccessPolicy): void {
  policy.value = loaded
  form.value = {
    mode: loaded.mode,
    anonymousPublishAllowed: loaded.anonymousPublishAllowed ?? false,
    externalViewerAllowed: loaded.externalViewerAllowed ?? false,
  }
}

function resetForm(): void {
  if (policy.value !== null) applyPolicy(policy.value)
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
  saving.value = true
  try {
    const body: Schemas['SchoolAccessPolicyUpdateRequest'] = {
      mode: form.value.mode,
      anonymousPublishAllowed: form.value.anonymousPublishAllowed,
      externalViewerAllowed: form.value.externalViewerAllowed,
      expectedVersion: loaded.policyVersion,
    }
    const saved = await updateAccessPolicy(tenantId, body)
    applyPolicy(saved)
    ElMessage.success(t('admin.v2.accessPolicy.saveSuccess', { version: saved.policyVersion }))
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
    // 乐观锁冲突：本地这份版本已过期，重新读取让管理员基于最新事实改，而不是对着旧版本反复撞 409。
    if (presentError(cause).code === 'OPTIMISTIC_LOCK_CONFLICT') await load()
  } finally {
    saving.value = false
  }
}

function onSave(): void {
  void save()
}

defineExpose({
  schoolId, loading, saving, loadError, policy, form, defaultTenantId,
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
  color: #646a73;
  font-size: 12px;
}
.v2-access-policy__phase {
  padding: 48px 0;
  text-align: center;
  color: #646a73;
}
.v2-access-policy__phase--error {
  color: #d03050;
}
.v2-access-policy__meta {
  margin-bottom: 16px;
}
.v2-access-policy__form {
  max-width: 560px;
}
.v2-access-policy__mode {
  width: 280px;
}
.v2-access-policy__absent {
  color: #a8abb2;
  font-size: 12px;
}
</style>
