<template>
  <div class="v2-notification-channels">
    <el-card>
      <template #header>
        <div class="v2-notification-channels__bar">
          <span class="v2-notification-channels__title">{{ t('admin.v2.notificationChannels.title') }}</span>
          <el-button :disabled="list.busy.value" @click="list.reload()">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
      </template>

      <el-alert
        class="v2-notification-channels__alert"
        type="info"
        :closable="false"
        :title="t('admin.v2.notificationChannels.notice')"
      />

      <div v-if="list.phase.value === 'loading' && list.rows.value.length === 0" class="v2-notification-channels__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="list.phase.value === 'error' && list.rows.value.length === 0" class="v2-notification-channels__phase v2-notification-channels__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.notificationChannels.empty')" />

      <template v-else>
        <el-table :data="list.rows.value" class="v2-notification-channels__table" table-layout="fixed">
          <el-table-column :label="t('admin.v2.notificationChannels.colKind')" min-width="140">
            <template #default="{ row }">
              <div class="v2-notification-channels__kind">
                <span class="v2-notification-channels__kind-name">{{ kindText(asRow(row).kind) }}</span>
                <span class="v2-notification-channels__kind-key">{{ asRow(row).kind }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.notificationChannels.colSubscribeTemplate')" min-width="145">
            <template #default="{ row }">
              <code v-if="asRow(row).subscribeTemplateId" class="v2-notification-channels__code">{{ asRow(row).subscribeTemplateId }}</code>
              <span v-else class="v2-notification-channels__muted">{{ t('admin.v2.notificationChannels.unspecified') }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.notificationChannels.colOfficialTemplate')" min-width="145">
            <template #default="{ row }">
              <code v-if="asRow(row).officialTemplateId" class="v2-notification-channels__code">{{ asRow(row).officialTemplateId }}</code>
              <span v-else class="v2-notification-channels__muted">{{ t('admin.v2.notificationChannels.unspecified') }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.notificationChannels.colRoute')" min-width="150">
            <template #default="{ row }">
              <code v-if="asRow(row).routeTemplate" class="v2-notification-channels__code v2-notification-channels__code--route">{{ asRow(row).routeTemplate }}</code>
              <span v-else class="v2-notification-channels__muted">{{ t('admin.v2.notificationChannels.unspecified') }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.notificationChannels.colChannels')" min-width="180">
            <template #default="{ row }">
              <el-tag size="small" :type="asRow(row).subscribe ? 'success' : 'info'" class="v2-notification-channels__tag">
                {{ t('admin.v2.notificationChannels.channelSubscribe') }}
              </el-tag>
              <el-tag size="small" :type="asRow(row).official ? 'success' : 'info'" class="v2-notification-channels__tag">
                {{ t('admin.v2.notificationChannels.channelOfficial') }}
              </el-tag>
              <el-tag size="small" type="success" class="v2-notification-channels__tag">
                {{ t('admin.v2.notificationChannels.channelInApp') }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.notificationChannels.colUpdatedAt')" min-width="130">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).updatedAt ?? undefined) || '—' }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.notificationChannels.colUpdatedBy')" min-width="100" show-overflow-tooltip>
            <template #default="{ row }">{{ asRow(row).updatedBy ?? '—' }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colActions')" width="90" fixed="right">
            <template #default="{ row }">
              <el-button size="small" :disabled="list.busy.value" @click="openEdit(asRow(row))">
                {{ t('admin.v2.notificationChannels.actionEdit') }}
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </template>
    </el-card>

    <!-- 编辑弹窗：模板 ID（空=关闭）+ 路由模板 + 三路开关 + 高级字段映射 -->
    <el-dialog
      v-model="editVisible"
      :title="t('admin.v2.notificationChannels.dialogTitle')"
      width="720px"
      :close-on-click-modal="false"
      destroy-on-close
    >
      <el-form label-width="128px">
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
            <el-switch v-model="form.subscribe" :active-text="t('admin.v2.notificationChannels.channelSubscribe')" />
            <el-switch v-model="form.official" :active-text="t('admin.v2.notificationChannels.channelOfficial')" />
            <el-switch v-model="form.inApp" disabled :active-text="t('admin.v2.notificationChannels.channelInApp')" />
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
 * V111 通知渠道配置管理（Admin 端）。
 *
 * 契约事实（packages/api-contract/openapi.yaml，2026-10）：
 *  - 列表 GET /admin/notification-channels 返回 { items, count }；按 kind 展示模板 ID/路由/三路开关。
 *  - 更新 PUT /admin/notification-channels/{kind}：模板 ID 传空串 = 清空（fail-closed 降级站内信）；
 *    channelFlagsJson / fieldMappingJson 是 JSON 对象字符串，由页面序列化三个 switch 与两个字段名。
 *
 * 失败语义：模板 ID 留空不报错，服务端投递时 fail-closed——该渠道不发送，自动降级仅站内信。
 * 页面顶部 alert 明确告知管理员这一行为，避免"填了 ID 却没收到推送"的误判。
 */
import { onMounted, ref, type Ref } from 'vue'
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

// ---------- 列表 ----------

interface ListState {
  phase: Ref<'loading' | 'error' | 'empty' | 'ready'>
  rows: Ref<NotificationChannelConfig[]>
  busy: Ref<boolean>
  errorText: Ref<string>
  reload: () => Promise<void>
}

const list = createListState()

function asRow(row: unknown): NotificationChannelConfig {
  return row as NotificationChannelConfig
}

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

// ---------- kind 展示名（未登记的值原样回退，与 format.ts 同口径） ----------

function kindText(kind: string | undefined): string {
  if (!kind) return '—'
  const key = `admin.v2.notificationChannels.kind.${kind}`
  // te 判定未登记的 kind：服务端新增 kind 时页面不至于把整行渲染成一串 key
  return te(key) ? t(key) : kind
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
  // 投递链路不携带 targetId，{id} 会被渲染成空串，保存成功等于生成坏链接，本地先拦住。
  if (form.value.routeTemplate.includes('{') || form.value.routeTemplate.includes('}')) {
    ElMessage.warning(t('admin.v2.notificationChannels.routePlaceholderRejected'))
    return
  }
  saving.value = true
  try {
    // 模板 ID 空串 = 清空（服务端语义）；JSON 串必须是对象形状，与 @Pattern(^{.*}$) 对齐。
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

  &__bar { display: flex; align-items: center; justify-content: space-between; }
  &__title { font-size: 16px; font-weight: 600; }
  &__alert { margin-bottom: 12px; }
  &__phase { padding: 48px 0; text-align: center; color: var(--el-text-color-secondary); &--error { color: var(--el-color-danger); } }
  &__table { width: 100%; }
  &__kind { display: flex; flex-direction: column; line-height: 1.3; }
  &__kind-name { font-weight: 600; }
  &__kind-key { font-size: 12px; color: var(--el-text-color-secondary); font-family: monospace; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  &__muted { color: var(--el-text-color-secondary); }
  // 模板 ID / 路由很长，单行省略会把所有 ID 截成同一个前缀；改为等宽两行断词，整值可读。
  &__code {
    display: -webkit-box;
    -webkit-box-orient: vertical;
    -webkit-line-clamp: 2;
    overflow: hidden;
    white-space: normal;
    word-break: break-all;
    font-family: monospace;
    font-size: 11px;
    line-height: 1.35;
  }
  &__code--route { -webkit-line-clamp: 3; }
  &__tag { margin-right: 4px; }
  &__switches { display: flex; flex-direction: column; gap: 8px; }
  &__hint { font-size: 12px; color: var(--el-text-color-secondary); line-height: 1.4; margin-top: 4px; &--block { margin: 0 0 12px 140px; } }
}
</style>
