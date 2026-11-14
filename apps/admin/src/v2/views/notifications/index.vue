<template>
  <div class="v2-notif">
    <el-card>
      <template #header>
        <div class="v2-notif__bar">
          <span class="v2-notif__title">{{ t('admin.v2.platformNotifications.title') }}</span>
          <el-tag v-if="unreadCount !== null" type="info" class="v2-notif__unread">
            {{ t('admin.v2.platformNotifications.unread', { count: unreadCount }) }}
          </el-tag>
          <el-select v-model="category" class="v2-notif__category" :aria-label="t('admin.v2.platformNotifications.colCategory')">
            <el-option :label="t('admin.v2.platformNotifications.allCategories')" value="" />
            <el-option
              v-for="item in PLATFORM_NOTIFICATION_CATEGORIES"
              :key="item"
              :label="categoryText(item)"
              :value="item"
            />
          </el-select>
          <el-checkbox v-model="unreadOnly">{{ t('admin.v2.platformNotifications.unreadOnly') }}</el-checkbox>
          <el-button :disabled="list.busy.value" @click="list.reload()">{{ t('admin.v2.common.refresh') }}</el-button>
          <el-button type="primary" :disabled="list.busy.value" @click="markAllRead">
            {{ t('admin.v2.platformNotifications.markAll') }}
          </el-button>
        </div>
      </template>

      <p class="v2-notif__note">{{ t('admin.v2.platformNotifications.scopeNote') }}</p>

      <div v-if="list.phase.value === 'loading' && list.loaded.value.length === 0" class="v2-notif__phase">
        {{ t('admin.v2.common.loading') }}
      </div>
      <div v-else-if="list.phase.value === 'error'" class="v2-notif__phase v2-notif__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.platformNotifications.empty')" />

      <template v-else>
        <el-table :data="list.rows.value" class="v2-notif__table">
          <el-table-column :label="t('admin.v2.platformNotifications.colTime')" width="180">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).createdAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.platformNotifications.colCategory')" width="110">
            <template #default="{ row }">
              <el-tag size="small" :type="asRow(row).category === 'SYSTEM' ? 'warning' : 'info'">
                {{ categoryText(asRow(row).category) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.platformNotifications.colTitle')" min-width="220">
            <template #default="{ row }">{{ asRow(row).title }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.platformNotifications.colSnippet')" min-width="220">
            <template #default="{ row }">{{ orNotIssued(asRow(row).snippet) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.platformNotifications.colRead')" width="100">
            <template #default="{ row }">
              <el-tag size="small" :type="asRow(row).read ? 'info' : 'success'">
                {{ asRow(row).read ? t('admin.v2.platformNotifications.read') : t('admin.v2.platformNotifications.unreadTag') }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column fixed="right" :label="t('admin.v2.common.colActions')" width="120">
            <template #default="{ row }">
              <el-button
                link
                type="primary"
                :disabled="asRow(row).read || list.busy.value"
                @click="markOneRead(asRow(row))"
              >{{ t('admin.v2.platformNotifications.markRead') }}</el-button>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-notif__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">
            {{ t('admin.v2.common.loadMore') }}
          </el-button>
        </div>
      </template>
    </el-card>
  </div>
</template>

<script setup lang="ts">
/**
 * 管理端平台通知收件箱。
 *
 * <p>补的是"事实有、读的人没有"那一半：安全告警（AdminSecurityAlertNotifier）、审批与交易/跑腿/
 * 审核回执都会往 `notification_fact` 写行，收件人是管理员账号本人，但控制台此前没有任何入口——
 * 管理员只能在小程序里看见自己账号的收件箱。
 *
 * <p>三条硬口径：
 * <ol>
 *   <li><b>本人收件箱</b>：三个端点的收件人/租户都取自签名态，页面不传也传不了 accountId 或 schoolId，
 *       所以它不是"全校通知总览"。这一点必须写在页面顶部的 scopeNote 里，
 *       否则管理员会以为自己在看别人没读的消息。</li>
 *   <li><b>筛选都在服务端</b>：category 与 unreadOnly 都下传查询串（不是本地筛已加载行），
 *       因此不给 useCursorList 传 local——本地筛选的"只作用于已加载行"提示在这里会是假话。</li>
 *   <li><b>不下发链接</b>：行的 {@code route} 指向小程序页面（形如 {@code /v2/pages-trade/…}），
 *       在控制台里点它是死链；本页面因此不画跳转，只画标题与摘要。</li>
 * </ol>
 *
 * <p>「全部标记已读」是不可逆的状态变更，先二次确认再动；确认后走 `list.runAction`
 * （相位立即进 submitting，按钮整页按住），失败如实回落到原状态并重拉。
 */
import { onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  listPlatformNotifications,
  markAllPlatformNotificationsRead,
  markPlatformNotificationRead,
  PLATFORM_NOTIFICATION_CATEGORIES,
  type PlatformNotification,
  type PlatformNotificationCategory,
} from '../../api/platformNotifications'
import { describeActionFailure } from '../shared/errors'
import { formatRfc3339 } from '../shared/format'
import { useCursorList } from '../shared/useCursorList'

const { t } = useI18n()

const category = ref<'' | PlatformNotificationCategory>('')
const unreadOnly = ref(false)
/** 信封里的未读总数；null = 还没读到（首屏加载中），与 0 分得开。 */
const unreadCount = ref<number | null>(null)

const list = useCursorList<PlatformNotification, { category?: PlatformNotificationCategory; unreadOnly: boolean }>({
  fetchPage: (query) => listPlatformNotifications(query).then((envelope) => {
    // unreadCount 只在信封里；服务端没下发时保留上一次读数而不是伪造成 0，
    // 否则一次降级就会把"未读 12"刷成"未读 0"。
    unreadCount.value = typeof envelope.unreadCount === 'number' ? envelope.unreadCount : unreadCount.value
    return { items: envelope.items ?? [], nextCursor: envelope.nextCursor ?? null, hasMore: envelope.hasMore === true }
  }),
  filter: () => ({
    category: category.value === '' ? undefined : category.value,
    unreadOnly: unreadOnly.value,
  }),
})

// 两个筛选条件都在服务端（下面没有 local 谓词），所以改一次就重拉一页：
// useCursorList 只在发请求那一刻读 filter() 快照，不 watch 的话下拉与勾选都只是摆设，
// 要管理员再点一次「刷新」才生效——那是一件没有消费端的控件（与 activities/errand 等页同一口径的 watch → reload）。
watch([category, unreadOnly], () => void list.reload())

function asRow(row: unknown): PlatformNotification {
  return row as PlatformNotification
}

/**
 * 类目文案。词表外的值**原样回显**而不是兜底成"系统"：
 * 服务端派生出一枚新类目时，管理员要当场看见陌生的那个词，而不是被翻译成一个语义相近的旧标签。
 */
function categoryText(value: string | undefined): string {
  if (!PLATFORM_NOTIFICATION_CATEGORIES.includes(value as PlatformNotificationCategory)) {
    return value ?? ''
  }
  return t(`admin.v2.platformNotifications.category.${value}`)
}

/** 摘要没有事实源时如实说"未下发"（复用 common 的既有措辞），不拿空串冒充"正文为空"。 */
function orNotIssued(value: string | undefined): string {
  return value === undefined || value === null || value === ''
    ? t('admin.v2.common.notIssued')
    : value
}

async function markOneRead(row: PlatformNotification): Promise<void> {
  const result = await list.runAction(() => markPlatformNotificationRead(row.id))
  if (!result.ok) {
    ElMessage.error(describeActionFailure(result.cause))
    return
  }
  await list.reload()
}

async function markAllRead(): Promise<void> {
  try {
    await ElMessageBox.confirm(
      t('admin.v2.platformNotifications.markAllConfirm'),
      t('admin.v2.platformNotifications.markAll'),
    )
  } catch {
    return
  }
  const result = await list.runAction(() => markAllPlatformNotificationsRead())
  if (!result.ok) {
    ElMessage.error(describeActionFailure(result.cause))
    await list.reload()
    return
  }
  ElMessage.success(t('admin.v2.platformNotifications.markAllDone', { count: result.value.markedCount }))
  await list.reload()
}

defineExpose({ list, category, unreadOnly, unreadCount, markOneRead, markAllRead, categoryText, orNotIssued, asRow })

onMounted(() => {
  // reload 自己把失败收成 phase='error' + errorText（describeLoadFailure 已写好），这里不再兜一层。
  void list.reload()
})
</script>

<style scoped>
.v2-notif__bar {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
.v2-notif__title {
  font-weight: 600;
}
.v2-notif__category {
  width: 160px;
}
.v2-notif__note {
  margin: 0 0 8px;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-notif__phase {
  padding: 48px 0;
  text-align: center;
  color: var(--feige-text-secondary);
}
.v2-notif__phase--error {
  color: var(--feige-danger-text);
}
.v2-notif__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
</style>
