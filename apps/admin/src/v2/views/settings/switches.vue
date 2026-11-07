<template>
  <div class="v2-switches">
    <el-card>
      <template #header>
        <div class="v2-switches__bar">
          <span class="v2-switches__title">{{ t('admin.v2.switches.title') }}</span>
          <el-tag size="small">{{ t('admin.v2.switches.versionLabel') }} {{ version }}</el-tag>
          <el-button :disabled="loading" @click="load">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
      </template>

      <el-alert
        type="info"
        :closable="false"
        show-icon
        :title="t('admin.v2.switches.alertTitle')"
        :description="t('admin.v2.switches.alertBody')"
      />

      <el-form v-if="values" label-width="180px" class="v2-switches__form">
        <div v-for="group in groups" :key="group.title" class="v2-switches__group">
          <div class="v2-switches__group-title">{{ group.title }}</div>
          <el-form-item v-for="item in group.items" :key="item.key" :label="item.label">
            <el-switch v-model="draft[item.key]" :active-value="1" :inactive-value="0" />
            <span class="v2-switches__hint">{{ item.hint }}</span>
          </el-form-item>
          <el-form-item v-for="n in group.numbers ?? []" :key="n.key" :label="n.label">
            <el-input-number v-model="draft[n.key]" :min="n.min" :max="n.max" :step="n.step" :controls="false" class="v2-switches__num" />
            <span class="v2-switches__hint">{{ n.hint }}</span>
          </el-form-item>
        </div>

        <el-form-item :label="t('admin.v2.switches.reasonLabel')">
          <el-input v-model="reason" type="textarea" :rows="2" maxlength="200"
                    :placeholder="t('admin.v2.switches.reasonPlaceholder')" />
        </el-form-item>

        <el-form-item>
          <el-button type="primary" :disabled="loading || saving || !dirty" @click="save">
            {{ saving ? t('admin.v2.switches.saving') : t('admin.v2.switches.save') }}
          </el-button>
        </el-form-item>
      </el-form>
    </el-card>
  </div>
</template>

<script setup lang="ts">
/**
 * 功能开关总览（2026-10-28 backlog 补齐）。
 *
 * 后端事实：
 *  - 复用通用设置端点 GET/PUT /api/v2/admin/forum/settings（不改 openapi）；
 *  - 每个开关为 forum_setting 键（int 0=关 / 1=开，默认 1）；
 *  - 保存走 expectedVersion 乐观锁 + reason 必填（落 forum_setting.reason 行内审计）；
 *  - 各域应用服务每次请求经装配 Supplier 热读，关闭即在命令路径落库前如实拒绝。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { useI18n } from 'vue-i18n'
import { getForumSettings, updateForumSettings } from '../../api/admin'
import type { AdminForumSettings } from '../../api/admin'
import { describeActionFailure } from '../shared/errors'

const { t } = useI18n()

interface SwitchItem {
  key: string
  label: string
  hint: string
}

/** 数值型设置项：el-input-number 直编 forum_setting 的 int 键（与开关同一 draft/values/dirty/save 流）。 */
interface NumberItem {
  key: string
  label: string
  hint: string
  min: number
  max: number
  def: number
  step: number
}

const groups = computed<Array<{ title: string; items: SwitchItem[]; numbers?: NumberItem[] }>>(() => [
  {
    title: t('admin.v2.switches.groupAccount'),
    items: [
      {
        key: 'identity.registrationEnabled',
        label: t('admin.v2.switches.registration'),
        hint: t('admin.v2.switches.registrationHint'),
      },
      {
        key: 'identity.loginEnabled',
        label: t('admin.v2.switches.login'),
        hint: t('admin.v2.switches.loginHint'),
      },
    ],
  },
  {
    title: t('admin.v2.switches.groupContent'),
    items: [
      { key: 'content.postingEnabled', label: t('admin.v2.switches.posting'), hint: t('admin.v2.switches.postingHint') },
      { key: 'social.commentingEnabled', label: t('admin.v2.switches.commenting'), hint: t('admin.v2.switches.commentingHint') },
      { key: 'social.dmEnabled', label: t('admin.v2.switches.dm'), hint: t('admin.v2.switches.dmHint') },
    ],
    numbers: [
      { key: 'content.reviewSlaHours', label: t('admin.v2.switches.reviewSlaHours'), hint: t('admin.v2.switches.reviewSlaHoursHint'), min: 1, max: 168, def: 4, step: 1 },
    ],
  },
  {
    title: t('admin.v2.switches.groupCommerce'),
    items: [
      {
        key: 'commerce.secondhandPublishEnabled',
        label: t('admin.v2.switches.secondhandPublish'),
        hint: t('admin.v2.switches.secondhandPublishHint'),
      },
      {
        key: 'commerce.secondhandOrderEnabled',
        label: t('admin.v2.switches.secondhandOrder'),
        hint: t('admin.v2.switches.secondhandOrderHint'),
      },
      {
        key: 'errand.publishEnabled',
        label: t('admin.v2.switches.errandPublish'),
        hint: t('admin.v2.switches.errandPublishHint'),
      },
      {
        key: 'errand.acceptEnabled',
        label: t('admin.v2.switches.errandAccept'),
        hint: t('admin.v2.switches.errandAcceptHint'),
      },
    ],
    numbers: [
      { key: 'commerce.secondhandCommentCooldownSeconds', label: t('admin.v2.switches.shCommentCooldown'), hint: t('admin.v2.switches.shCommentCooldownHint'), min: 0, max: 3600, def: 30, step: 5 },
      { key: 'commerce.secondhandCommentDailyLimit', label: t('admin.v2.switches.shCommentDailyLimit'), hint: t('admin.v2.switches.shCommentDailyLimitHint'), min: 0, max: 2000, def: 50, step: 5 },
    ],
  },
  {
    title: t('admin.v2.switches.groupMoney'),
    items: [
      { key: 'reward.checkinEnabled', label: t('admin.v2.switches.checkin'), hint: t('admin.v2.switches.checkinHint') },
      { key: 'money.withdrawalEnabled', label: t('admin.v2.switches.withdrawal'), hint: t('admin.v2.switches.withdrawalHint') },
    ],
    numbers: [
      { key: 'money.withdrawalMinAmountMinor', label: t('admin.v2.switches.withdrawalMinAmount'), hint: t('admin.v2.switches.withdrawalMinAmountHint'), min: 0, max: 10000000, def: 100, step: 100 },
      { key: 'money.dualApprovalThresholdMinor', label: t('admin.v2.switches.dualApprovalThreshold'), hint: t('admin.v2.switches.dualApprovalHint'), min: 0, max: 100000000, def: 100000, step: 100 },
      { key: 'growth.signInBasePoints', label: t('admin.v2.switches.signInBasePoints'), hint: t('admin.v2.switches.signInBasePointsHint'), min: 0, max: 100, def: 3, step: 1 },
      { key: 'growth.signInMaxPoints', label: t('admin.v2.switches.signInMaxPoints'), hint: t('admin.v2.switches.signInMaxPointsHint'), min: 0, max: 1000, def: 10, step: 1 },
      { key: 'growth.ugcPostDailyCap', label: t('admin.v2.switches.ugcPostDailyCap'), hint: t('admin.v2.switches.ugcPostDailyCapHint'), min: 0, max: 1000, def: 5, step: 1 },
      { key: 'growth.ugcCommentDailyCap', label: t('admin.v2.switches.ugcCommentDailyCap'), hint: t('admin.v2.switches.ugcCommentDailyCapHint'), min: 0, max: 2000, def: 10, step: 1 },
      { key: 'growth.ugcLikeGivenDailyCap', label: t('admin.v2.switches.ugcLikeGivenDailyCap'), hint: t('admin.v2.switches.ugcLikeGivenDailyCapHint'), min: 0, max: 2000, def: 20, step: 1 },
      { key: 'growth.ugcLikeReceivedDailyCap', label: t('admin.v2.switches.ugcLikeReceivedDailyCap'), hint: t('admin.v2.switches.ugcLikeReceivedDailyCapHint'), min: 0, max: 2000, def: 20, step: 1 },
    ],
  },
])

const allKeys = groups.value.flatMap((g) => [
  ...g.items.map((i) => i.key),
  ...(g.numbers ?? []).map((n) => n.key),
])

/** 每键缺省值：开关档=1（关=0），数值档=注册表默认。load/dirty/save 统一取这里，不写死第二份缺省。 */
const defaults = computed<Record<string, number>>(() => {
  const map: Record<string, number> = {}
  for (const g of groups.value) {
    for (const i of g.items) map[i.key] = 1
    for (const n of g.numbers ?? []) map[n.key] = n.def
  }
  return map
})

const loading = ref(false)
const saving = ref(false)
const version = ref(0)
const values = ref<AdminForumSettings['values'] | null>(null)
const reason = ref('')
const draft = reactive<Record<string, number>>({})

const dirty = computed(() => {
  if (values.value === null) return false
  return allKeys.some((k) => (Number(values.value?.[k] ?? defaults.value[k])) !== (draft[k] ?? defaults.value[k]))
})

async function load(): Promise<void> {
  loading.value = true
  try {
    const data = await getForumSettings()
    values.value = data.values
    version.value = data.version
    for (const k of allKeys) {
      draft[k] = Number(data.values?.[k] ?? defaults.value[k])
    }
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    loading.value = false
  }
}

async function save(): Promise<void> {
  const text = reason.value.trim()
  if (text.length < 2) {
    ElMessage.warning(t('admin.v2.switches.reasonRequired'))
    return
  }
  if (!dirty.value) return
  saving.value = true
  try {
    const overrides: Record<string, number> = {}
    for (const k of allKeys) {
      overrides[k] = draft[k] ?? defaults.value[k]
    }
    const saved = await updateForumSettings({
      expectedVersion: version.value,
      reason: text,
      overrides,
    })
    values.value = saved.values
    version.value = saved.version
    reason.value = ''
    ElMessage.success(t('admin.v2.switches.saved', { version: saved.version }))
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    saving.value = false
  }
}

defineExpose({ load, save, values, version, reason, draft, dirty, groups })

onMounted(() => {
  void load()
})
</script>

<style scoped>
.v2-switches__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-switches__title {
  font-weight: 600;
}
.v2-switches__form {
  margin-top: 20px;
  max-width: 720px;
}
.v2-switches__group-title {
  margin: 18px 0 8px;
  font-weight: 600;
  color: var(--feige-text-primary, #1f2329);
}
.v2-switches__num {
  width: 180px;
}

.v2-switches__hint {
  margin-left: 12px;
  color: var(--feige-text-secondary, #646a73);
  font-size: 12px;
}
</style>
