<template>
  <div class="v2-feed-settings">
    <el-card>
      <template #header>
        <div class="v2-feed-settings__bar">
          <span class="v2-feed-settings__title">{{ t('admin.v2.feedSettings.title') }}</span>
          <el-tag size="small">{{ t('admin.v2.feedSettings.versionLabel') }} {{ version }}</el-tag>
          <el-button :disabled="loading" @click="load">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
      </template>

      <el-alert
        type="info"
        :closable="false"
        show-icon
        :title="t('admin.v2.feedSettings.alertTitle')"
        :description="t('admin.v2.feedSettings.alertBody')"
      />

      <el-form
        v-if="values"
        label-width="128px"
        class="v2-feed-settings__form"
      >
        <el-form-item :label="t('admin.v2.feedSettings.labelMode')">
          <el-radio-group v-model="modeDraft">
            <el-radio-button :value="1">{{ t('admin.v2.feedSettings.modeOn') }}</el-radio-button>
            <el-radio-button :value="0">{{ t('admin.v2.feedSettings.modeOff') }}</el-radio-button>
            <el-radio-button :value="2">{{ t('admin.v2.feedSettings.modeColdStart') }}</el-radio-button>
          </el-radio-group>
          <div class="v2-feed-settings__hint">
            {{ t('admin.v2.feedSettings.modeHint') }}
          </div>
        </el-form-item>

        <el-form-item :label="t('admin.v2.feedSettings.reasonLabel')">
          <el-input v-model="reason" type="textarea" :rows="2" maxlength="200"
                    :placeholder="t('admin.v2.feedSettings.reasonPlaceholder')" />
        </el-form-item>

        <el-form-item>
          <el-button type="primary" :disabled="loading || saving || !dirty" @click="save">
            {{ saving ? t('admin.v2.feedSettings.saving') : t('admin.v2.feedSettings.save') }}
          </el-button>
        </el-form-item>
      </el-form>
    </el-card>
  </div>
</template>

<script setup lang="ts">
/**
 * Feed 推荐设置 — 推荐模式已接真（2026-10-28）。
 *
 * 后端事实：
 *  - 复用通用设置端点 GET/PUT /api/v2/admin/forum/settings（不改 openapi）；
 *  - 键 feed.recommendMode 为 int 档位：0=OFF / 1=ON(默认) / 2=COLD_START；
 *  - 保存走 expectedVersion 乐观锁 + reason 必填（落 forum_setting.reason 行内审计）；
 *  - 后端 ContentApplicationService.recommendFeed() 每次请求经装配 Supplier 读该值，热生效。
 *
 * 排序权重（time/engagement/follow/fresh）后端尚未登记：保持 disabled，不发请求、不做假保存。
 */
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { useI18n } from 'vue-i18n'
import { getForumSettings, updateForumSettings } from '../../api/admin'
import type { AdminForumSettings } from '../../api/admin'
import { V2ApiError } from '../../api/client'
import { describeActionFailure } from '../shared/errors'

const { t } = useI18n()

const MODE_KEY = 'feed.recommendMode'

const loading = ref(false)
const saving = ref(false)
const version = ref(0)
const values = ref<AdminForumSettings['values'] | null>(null)
const modeDraft = ref<0 | 1 | 2>(1)
const reason = ref('')

// P2-04：排序权重后端未登记——不再展示只读假权重（禁用控件+假数字本身就是"已生效"的错觉）。
// 真正的权重能力落地时，先补齐配置键、算法与回读，再恢复 UI 与测试。

const currentMode = computed(() => Number(values.value?.[MODE_KEY] ?? 1))
const dirty = computed(() => values.value !== null && modeDraft.value !== currentMode.value)

async function load(): Promise<void> {
  loading.value = true
  try {
    const data = await getForumSettings()
    values.value = data.values
    version.value = data.version
    modeDraft.value = (Number(data.values?.[MODE_KEY] ?? 1) === 0 ? 0
      : Number(data.values?.[MODE_KEY] ?? 1) === 2 ? 2 : 1) as 0 | 1 | 2
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    loading.value = false
  }
}

async function save(): Promise<void> {
  const text = reason.value.trim()
  if (text.length < 2) {
    ElMessage.warning(t('admin.v2.feedSettings.reasonRequired'))
    return
  }
  if (!dirty.value) return
  saving.value = true
  try {
    const saved = await updateForumSettings({
      expectedVersion: version.value,
      reason: text,
      overrides: { [MODE_KEY]: modeDraft.value },
    })
    values.value = saved.values
    version.value = saved.version
    reason.value = ''
    ElMessage.success(t('admin.v2.feedSettings.saved', { version: saved.version }))
  } catch (cause) {
    // 409 乐观锁冲突：版本已被人先改，不重拉基线再怎么试都是 409。
    // 重载最新值（modeDraft 被服务端值覆盖——重载即"已刷新最新版本"），提示核对后重试。
    if (cause instanceof V2ApiError && cause.httpStatus === 409) {
      await load()
      ElMessage.warning(t('admin.v2.forumSettings.conflictReloaded'))
      return
    }
    ElMessage.error(describeActionFailure(cause))
  } finally {
    saving.value = false
  }
}

defineExpose({ load, save, values, modeDraft, version, reason, dirty })

onMounted(() => {
  void load()
})
</script>

<style scoped>
.v2-feed-settings__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-feed-settings__title {
  font-weight: 600;
}
.v2-feed-settings__form {
  margin-top: 20px;
  max-width: 640px;
}
.v2-feed-settings__hint {
  margin-left: 12px;
  color: var(--feige-text-secondary, #5a6e8a);
  font-size: 12px;
}
</style>
