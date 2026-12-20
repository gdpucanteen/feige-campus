<template>
  <div class="v2-notification-channels">
    <el-card class="v2-notification-channels__card" shadow="never">
      <template #header>
        <div class="v2-notification-channels__bar">
          <div>
            <span class="v2-notification-channels__title">{{ t('admin.v2.notificationChannels.title') }}</span>
            <span class="v2-notification-channels__subtitle">{{ t('admin.v2.notificationChannels.subtitle') }}</span>
          </div>
          <el-button :disabled="list.busy.value" @click="list.reload()">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
      </template>

      <el-alert
        class="v2-notification-channels__alert"
        type="info"
        :closable="false"
        show-icon
        :title="t('admin.v2.notificationChannels.notice')"
      />

      <div v-if="list.phase.value === 'loading' && list.rows.value.length === 0" class="v2-notification-channels__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="list.phase.value === 'error' && list.rows.value.length === 0" class="v2-notification-channels__phase v2-notification-channels__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.notificationChannels.empty')" />

      <template v-else>
        <section
          v-for="group in groups"
          :key="group.audience"
          class="v2-notification-channels__group"
          :data-test="`notification-group-${group.audience}`"
        >
          <div class="v2-notification-channels__group-head">
            <div>
              <h2 class="v2-notification-channels__group-title">{{ group.title }}</h2>
              <p class="v2-notification-channels__group-hint">{{ group.hint }}</p>
            </div>
            <el-tag type="info" round>{{ t('admin.v2.notificationChannels.groupCount', { count: group.rows.length }) }}</el-tag>
          </div>

          <p v-if="group.rows.length === 0" class="v2-notification-channels__group-empty">
            {{ t('admin.v2.notificationChannels.groupEmpty') }}
          </p>

          <div v-else class="v2-notification-channels__grid">
            <article
              v-for="row in group.rows"
              :key="row.kind"
              class="v2-notification-channels__item"
              :data-test="`notification-channel-${row.kind}`"
            >
              <header class="v2-notification-channels__item-head">
                <div class="v2-notification-channels__kind">
                  <span class="v2-notification-channels__kind-name">{{ kindText(row.kind) }}</span>
                  <code class="v2-notification-channels__kind-key">{{ row.kind }}</code>
                </div>
                <el-tag size="small" :type="group.audience === 'ADMIN' ? 'warning' : 'primary'">
                  {{ group.tag }}
                </el-tag>
              </header>

              <div class="v2-notification-channels__channels">
                <div class="v2-notification-channels__channel-row">
                  <div>
                    <span class="v2-notification-channels__channel-label">{{ t('admin.v2.notificationChannels.channelSubscribe') }}</span>
                    <span class="v2-notification-channels__channel-state">{{ row.subscribe ? t('admin.v2.notificationChannels.switchOn') : t('admin.v2.notificationChannels.switchOff') }}</span>
                  </div>
                  <el-switch
                    :model-value="row.subscribe"
                    :disabled="list.busy.value || togglingKey !== ''"
                    :loading="togglingKey === `${row.kind}:subscribe`"
                    :aria-label="`${kindText(row.kind)} ${t('admin.v2.notificationChannels.channelSubscribe')}`"
                    @change="(value: string | number | boolean) => quickToggle(row, 'subscribe', value === true)"
                  />
                </div>
                <div class="v2-notification-channels__channel-row">
                  <div>
                    <span class="v2-notification-channels__channel-label">{{ t('admin.v2.notificationChannels.channelOfficial') }}</span>
                    <span class="v2-notification-channels__channel-state">{{ row.official ? t('admin.v2.notificationChannels.switchOn') : t('admin.v2.notificationChannels.switchOff') }}</span>
                  </div>
                  <el-switch
                    :model-value="row.official"
                    :disabled="list.busy.value || togglingKey !== ''"
                    :loading="togglingKey === `${row.kind}:official`"
                    :aria-label="`${kindText(row.kind)} ${t('admin.v2.notificationChannels.channelOfficial')}`"
                    @change="(value: string | number | boolean) => quickToggle(row, 'official', value === true)"
                  />
                </div>
                <div class="v2-notification-channels__channel-row v2-notification-channels__channel-row--fixed">
                  <div>
                    <span class="v2-notification-channels__channel-label">{{ t('admin.v2.notificationChannels.channelInApp') }}</span>
                    <span class="v2-notification-channels__channel-state">{{ t('admin.v2.notificationChannels.inAppFixed') }}</span>
                  </div>
                  <el-switch :model-value="true" disabled />
                </div>
              </div>

              <dl class="v2-notification-channels__meta">
                <div class="v2-notification-channels__meta-row">
                  <dt>{{ t('admin.v2.notificationChannels.labelSubscribeTemplate') }}</dt>
                  <dd>
                    <code v-if="row.subscribeTemplateId" class="v2-notification-channels__code">{{ row.subscribeTemplateId }}</code>
                    <span v-else class="v2-notification-channels__muted">{{ t('admin.v2.notificationChannels.unspecified') }}</span>
                  </dd>
                </div>
                <div class="v2-notification-channels__meta-row">
                  <dt>{{ t('admin.v2.notificationChannels.labelOfficialTemplate') }}</dt>
                  <dd>
                    <code v-if="row.officialTemplateId" class="v2-notification-channels__code">{{ row.officialTemplateId }}</code>
                    <span v-else class="v2-notification-channels__muted">{{ t('admin.v2.notificationChannels.unspecified') }}</span>
                  </dd>
                </div>
                <div class="v2-notification-channels__meta-row">
                  <dt>{{ t('admin.v2.notificationChannels.labelRoute') }}</dt>
                  <dd>
                    <code v-if="row.routeTemplate" class="v2-notification-channels__code v2-notification-channels__code--route">{{ row.routeTemplate }}</code>
                    <span v-else class="v2-notification-channels__muted">{{ t('admin.v2.notificationChannels.routeFallback') }}</span>
                  </dd>
                </div>
              </dl>

              <footer class="v2-notification-channels__item-footer">
                <span class="v2-notification-channels__updated">
                  {{ t('admin.v2.notificationChannels.lastUpdated', { by: row.updatedBy ?? '—', at: formatRfc3339(row.updatedAt ?? undefined) || '—' }) }}
                </span>
                <el-button size="small" :disabled="list.busy.value" @click="openEdit(row)">
                  {{ t('admin.v2.notificationChannels.editTemplate') }}
                </el-button>
              </footer>
            </article>
          </div>
        </section>
      </template>
    </el-card>

    <!-- 编辑弹窗：模板 ID（空 = 该渠道未配置/关闭）+ 路由模板 + 三路开关 + 字段映射 -->
    <el-dialog
      v-model="editVisible"
      :title="t('admin.v2.notificationChannels.dialogTitle')"
      width="720px"
      :close-on-click-modal="false"
      destroy-on-close
    >
      <el-form label-width="150px">
        <el-form-item :label="t('admin.v2.notificationChannels.labelKind')">
          <el-input :model-value="editingKind" disabled />
        </el-form-item>
        <el-form-item :label="t('admin.v2.notificationChannels.labelSubscribeTemplate')">
          <el-input
            v-model="form.subscribeTemplateId"
            maxlength="128"
            :placeholder="t('admin.v2.notificationChannels.subscribeTemplatePlaceholder')"
          />
        </el-form-item>
        <el-form-item :label="t('admin.v2.notificationChannels.labelOfficialTemplate')">
          <el-input
            v-model="form.officialTemplateId"
            maxlength="128"
            :placeholder="t('admin.v2.notificationChannels.officialTemplatePlaceholder')"
          />
        </el-form-item>
        <el-form-item :label="t('admin.v2.notificationChannels.labelRoute')">
          <el-input
            v-model="form.routeTemplate"
            maxlength="255"
            :placeholder="t('admin.v2.notificationChannels.routePlaceholder')"
          />
          <div class="v2-notification-channels__hint">{{ t('admin.v2.notificationChannels.routeHint') }}</div>
        </el-form-item>
        <el-form-item :label="t('admin.v2.notificationChannels.labelChannels')">
          <div class="v2-notification-channels__switches">
            <div class="v2-notification-channels__switch-row">
              <span class="v2-notification-channels__switch-name">{{ t('admin.v2.notificationChannels.channelSubscribe') }}</span>
              <el-switch
                v-model="form.subscribe"
                :active-text="t('admin.v2.notificationChannels.switchOn')"
                :inactive-text="t('admin.v2.notificationChannels.switchOff')"
              />
            </div>
            <div class="v2-notification-channels__switch-row">
              <span class="v2-notification-channels__switch-name">{{ t('admin.v2.notificationChannels.channelOfficial') }}</span>
              <el-switch
                v-model="form.official"
                :active-text="t('admin.v2.notificationChannels.switchOn')"
                :inactive-text="t('admin.v2.notificationChannels.switchOff')"
              />
            </div>
            <div class="v2-notification-channels__switch-row">
              <span class="v2-notification-channels__switch-name">{{ t('admin.v2.notificationChannels.channelInApp') }}</span>
              <el-switch v-model="form.inApp" disabled />
              <span class="v2-notification-channels__hint v2-notification-channels__hint--inline">{{ t('admin.v2.notificationChannels.inAppFixed') }}</span>
            </div>
          </div>
          <div class="v2-notification-channels__hint">{{ t('admin.v2.notificationChannels.inAppFixedNotice') }}</div>
        </el-form-item>

        <el-form-item :label="t('admin.v2.notificationChannels.advanced')">
          <el-button link type="primary" @click="showAdvanced = !showAdvanced">
            {{ showAdvanced ? t('admin.v2.notificationChannels.advancedCollapse') : t('admin.v2.notificationChannels.advancedExpand') }}
          </el-button>
        </el-form-item>
        <template v-if="showAdvanced">
          <el-form-item :label="t('admin.v2.notificationChannels.labelTitleField')">
            <el-input v-model="form.titleField" maxlength="32" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.notificationChannels.labelBodyField')">
            <el-input v-model="form.bodyField" maxlength="32" />
          </el-form-item>
          <div class="v2-notification-channels__hint v2-notification-channels__hint--block">
            {{ t('admin.v2.notificationChannels.fieldHint') }}
          </div>
        </template>
      </el-form>

      <template #footer>
        <el-button :disabled="saving" @click="editVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="saving" :loading="saving" @click="save">
          {{ t('admin.v2.notificationChannels.save') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V111 通知渠道配置管理（Admin 端；2026-12-20 运营可读性/分对象改造）。
 *
 * 契约事实（packages/api-contract/openapi.yaml）：
 *  - GET /admin/notification-channels → { items, count }；按 kind 返回模板 ID/路由/三路开关。
 *  - PUT /admin/notification-channels/{kind} → 更新模板、路由、渠道开关与字段映射。
 *
 * 页面呈现：
 *  - 按收件对象分成「用户通知」「管理人员通知」两组（kind 本身决定收件对象；
 *    SECURITY_ALERT / REMINDER_APPROVAL 只发管理人员，其余发普通用户）；
 *  - 订阅、服务号为卡片内直接开关（保存即生效）；站内信是通知事实与兜底，恒开、不可关闭；
 *  - 模板 ID / 路由 / 字段映射进入编辑弹窗；历史带 {id} 的占位路由由 V291 清理，保存不再被卡。
 *
 * 失败语义：模板 ID 留空不报错，服务端投递时 fail-closed——该渠道不发送，自动降级仅站内信。
 */
import { computed, onMounted, ref, type Ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import {
  listNotificationChannels,
  updateNotificationChannel,
  type NotificationChannelConfig,
} from '../../api/notificationChannels'
import { formatRfc3339 } from '../shared/format'
import { V2ApiError } from '../../api/client'

const { t, te } = useI18n()

/** 仅发给管理人员的通知类型：安全告警（新设备/新 IP）、审批待复核提醒。 */
const ADMIN_KINDS = new Set(['SECURITY_ALERT', 'REMINDER_APPROVAL'])
type Audience = 'USER' | 'ADMIN'

// ---------- 列表 ----------

interface ListState {
  phase: Ref<'loading' | 'error' | 'empty' | 'ready'>
  rows: Ref<NotificationChannelConfig[]>
  busy: Ref<boolean>
  errorText: Ref<string>
  reload: () => Promise<void>
}

const list = createListState()

function createListState(): ListState {
  const phase = ref<'loading' | 'error' | 'empty' | 'ready'>('loading')
  const rows = ref<NotificationChannelConfig[]>([])
  const busy = ref(false)
  const errorText = ref('')

  async function reload(): Promise<void> {
    busy.value = true
    errorText.value = ''
    try {
      const response = await listNotificationChannels({ skipRetry: false })
      rows.value = response.items ?? []
      phase.value = rows.value.length === 0 ? 'empty' : 'ready'
    } catch (cause) {
      errorText.value = cause instanceof V2ApiError ? cause.message : String(cause)
      phase.value = 'error'
    } finally {
      busy.value = false
    }
  }

  return { phase, rows, busy, errorText, reload }
}

// ---------- kind 展示名（未登记的值原样回退） ----------

function kindText(kind: string | undefined): string {
  if (!kind) return '—'
  const key = `admin.v2.notificationChannels.kind.${kind.replace(/[^A-Za-z0-9_]/g, '_')}`
  return te(key) ? t(key) : kind
}

// ---------- 按收件对象分组 ----------

const groups = computed(() => {
  const user: NotificationChannelConfig[] = []
  const admin: NotificationChannelConfig[] = []
  for (const row of list.rows.value) {
    (ADMIN_KINDS.has(row.kind) ? admin : user).push(row)
  }
  return [
    {
      audience: 'USER' as Audience,
      title: t('admin.v2.notificationChannels.groupUserTitle'),
      hint: t('admin.v2.notificationChannels.groupUserHint'),
      tag: t('admin.v2.notificationChannels.audienceUser'),
      rows: user,
    },
    {
      audience: 'ADMIN' as Audience,
      title: t('admin.v2.notificationChannels.groupAdminTitle'),
      hint: t('admin.v2.notificationChannels.groupAdminHint'),
      tag: t('admin.v2.notificationChannels.audienceAdmin'),
      rows: admin,
    },
  ]
})

// ---------- 卡片内直接开关（订阅/服务号） ----------

const togglingKey = ref('')

async function quickToggle(row: NotificationChannelConfig, channel: 'subscribe' | 'official', next: boolean): Promise<void> {
  if (togglingKey.value !== '') return
  togglingKey.value = `${row.kind}:${channel}`
  const label = channel === 'subscribe'
    ? t('admin.v2.notificationChannels.channelSubscribe')
    : t('admin.v2.notificationChannels.channelOfficial')
  try {
    await updateNotificationChannel(row.kind, {
      subscribeTemplateId: row.subscribeTemplateId ?? '',
      officialTemplateId: row.officialTemplateId ?? '',
      routeTemplate: row.routeTemplate ?? '',
      channelFlagsJson: JSON.stringify({
        subscribe: channel === 'subscribe' ? next : row.subscribe,
        official: channel === 'official' ? next : row.official,
        inApp: row.inApp,
      }),
      fieldMappingJson: JSON.stringify({
        title: row.titleField || 'thing1',
        body: row.bodyField || 'thing2',
      }),
    })
    ElMessage.success(t('admin.v2.notificationChannels.quickToggleSaved', {
      kind: kindText(row.kind), channel: label, state: next
        ? t('admin.v2.notificationChannels.switchOn')
        : t('admin.v2.notificationChannels.switchOff'),
    }))
    const templateMissing = channel === 'subscribe'
      ? !row.subscribeTemplateId?.trim()
      : !row.officialTemplateId?.trim()
    if (next && templateMissing) {
      ElMessage.warning(t('admin.v2.notificationChannels.quickToggleNeedsTemplate', { channel: label }))
    }
    await list.reload()
  } catch (cause) {
    ElMessage.error(cause instanceof V2ApiError ? cause.message : String(cause))
  } finally {
    togglingKey.value = ''
  }
}

// ---------- 编辑弹窗 ----------

const editVisible = ref(false)
const saving = ref(false)
const editingKind = ref('')
const showAdvanced = ref(false)
const form = ref({
  subscribeTemplateId: '',
  officialTemplateId: '',
  routeTemplate: '',
  subscribe: false,
  official: false,
  inApp: true,
  titleField: 'thing1',
  bodyField: 'thing2',
})

function openEdit(row: NotificationChannelConfig): void {
  editingKind.value = row.kind
  form.value = {
    subscribeTemplateId: row.subscribeTemplateId ?? '',
    officialTemplateId: row.officialTemplateId ?? '',
    routeTemplate: row.routeTemplate ?? '',
    subscribe: row.subscribe,
    official: row.official,
    inApp: row.inApp,
    titleField: row.titleField || 'thing1',
    bodyField: row.bodyField || 'thing2',
  }
  showAdvanced.value = false
  editVisible.value = true
}

async function save(): Promise<void> {
  if (!editingKind.value || saving.value) return
  // 占位符闸（与服务端 JooqNotificationChannelConfigRepository#enforceNoPlaceholder 同口径）：
  // 投递链路不携带业务 ID，{id} 会被渲染成空串，保存成功等于生成坏链接，本地先拦住。
  if (form.value.routeTemplate.includes('{') || form.value.routeTemplate.includes('}')) {
    ElMessage.warning(t('admin.v2.notificationChannels.routePlaceholderRejected'))
    return
  }
  saving.value = true
  try {
    await updateNotificationChannel(editingKind.value, {
      subscribeTemplateId: form.value.subscribeTemplateId.trim(),
      officialTemplateId: form.value.officialTemplateId.trim(),
      routeTemplate: form.value.routeTemplate.trim(),
      channelFlagsJson: JSON.stringify({
        subscribe: form.value.subscribe,
        official: form.value.official,
        inApp: form.value.inApp,
      }),
      fieldMappingJson: JSON.stringify({
        title: form.value.titleField.trim() || 'thing1',
        body: form.value.bodyField.trim() || 'thing2',
      }),
    })
    ElMessage.success(t('admin.v2.notificationChannels.saved'))
    editVisible.value = false
    await list.reload()
  } catch (cause) {
    ElMessage.error(cause instanceof V2ApiError ? cause.message : String(cause))
  } finally {
    saving.value = false
  }
}

onMounted(() => {
  void list.reload()
})
</script>

<style lang="scss" scoped>
.v2-notification-channels {
  padding: 0;

  &__card {
    border-radius: 14px;

    :deep(.el-card__header) {
      padding: 18px 20px;
      border-bottom: 1px solid var(--el-border-color-lighter);
    }

    :deep(.el-card__body) {
      padding: 20px;
      background: var(--el-fill-color-extra-light);
    }
  }

  &__bar { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
  &__title { font-size: 16px; font-weight: 600; color: var(--el-text-color-primary); }
  &__subtitle { margin-left: 10px; font-size: 12px; color: var(--el-text-color-secondary); }
  &__alert { margin-bottom: 16px; border-radius: 10px; }
  &__phase { padding: 48px 0; text-align: center; color: var(--el-text-color-secondary); &--error { color: var(--el-color-danger); } }

  &__group { margin-bottom: 24px; &:last-child { margin-bottom: 0; } }
  &__group-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; margin-bottom: 12px; }
  &__group-title { margin: 0; font-size: 16px; font-weight: 600; color: var(--el-text-color-primary); }
  &__group-hint { margin: 4px 0 0; font-size: 12px; color: var(--el-text-color-secondary); line-height: 1.5; }
  &__group-empty { margin: 0; padding: 22px; border: 1px dashed var(--el-border-color); border-radius: 10px; color: var(--el-text-color-secondary); font-size: 13px; text-align: center; background: var(--el-bg-color); }
  &__grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(430px, 1fr)); gap: 14px; }

  &__item {
    display: flex;
    flex-direction: column;
    gap: 12px;
    padding: 16px;
    background: var(--el-bg-color);
    border: 1px solid var(--el-border-color-lighter);
    border-radius: 12px;
    box-shadow: 0 1px 2px rgba(0, 0, 0, 0.03);
    transition: box-shadow 0.2s ease, border-color 0.2s ease;

    &:hover {
      border-color: var(--el-border-color);
      box-shadow: 0 4px 14px rgba(0, 0, 0, 0.06);
    }
  }
  &__item-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 10px; }
  &__kind { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
  &__kind-name { font-size: 14px; font-weight: 600; color: var(--el-text-color-primary); }
  &__kind-key { font-size: 11px; color: var(--el-text-color-secondary); font-family: monospace; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

  &__channels {
    display: flex;
    flex-direction: column;
    gap: 8px;
    padding: 10px 0;
    border-top: 1px dashed var(--el-border-color-lighter);
    border-bottom: 1px dashed var(--el-border-color-lighter);
  }
  &__channel-row { display: flex; align-items: center; justify-content: space-between; gap: 12px; min-height: 24px; }
  &__channel-row--fixed { opacity: 0.85; }
  &__channel-label { font-size: 13px; font-weight: 500; color: var(--el-text-color-regular); }
  &__channel-state { margin-left: 8px; font-size: 12px; color: var(--el-text-color-secondary); }

  &__meta { display: flex; flex-direction: column; gap: 6px; margin: 0; }
  &__meta-row { display: grid; grid-template-columns: 108px minmax(0, 1fr); gap: 8px; align-items: start; }
  &__meta-row dt { font-size: 12px; color: var(--el-text-color-secondary); line-height: 1.6; }
  &__meta-row dd { margin: 0; min-width: 0; font-size: 12px; line-height: 1.6; }
  &__muted { color: var(--el-text-color-secondary); }
  &__code {
    display: inline-block;
    max-width: 100%;
    padding: 1px 5px;
    border-radius: 4px;
    background: var(--el-fill-color-light);
    color: var(--el-text-color-regular);
    font-family: monospace;
    font-size: 11px;
    line-height: 1.45;
    word-break: break-all;
    white-space: normal;
  }
  &__code--route { -webkit-line-clamp: 2; }

  &__item-footer { display: flex; align-items: center; justify-content: space-between; gap: 10px; margin-top: auto; padding-top: 10px; border-top: 1px solid var(--el-border-color-extra-light); }
  &__updated { font-size: 11px; color: var(--el-text-color-secondary); line-height: 1.5; }

  &__switches { display: flex; flex-direction: column; gap: 10px; width: 100%; }
  &__switch-row { display: flex; align-items: center; gap: 10px; }
  &__switch-name { width: 92px; font-size: 13px; color: var(--el-text-color-regular); }
  &__hint { font-size: 12px; color: var(--el-text-color-secondary); line-height: 1.4; margin-top: 4px; }
  &__hint--inline { margin-top: 0; }
  &__hint--block { margin: 0 0 12px 150px; }
}

@media (max-width: 720px) {
  .v2-notification-channels {
    &__subtitle { display: block; margin-left: 0; margin-top: 2px; }
    &__grid { grid-template-columns: 1fr; }
  }
}
</style>