/**
 * 广告位投放管理（V85 接线）：域/仓储 V7 已有，本页出投放管理面。
 * 创建（DRAFT）→ 上线（ACTIVE）→ 暂停/再上线；全部动作经服务端审计。
 *
 * 契约注意：列表行（AdminAdSlotRecord）**只保证 id/placement/state 三格**，
 * 读模型里 creative/targetUrl/startAt/endAt/impressionsCap 可能为空
 * （契约描述："队列行只填 id/placement/state"）。所以列按"本页数据里是否出现过值"
 * 动态渲染，绝不把空列当成"素材为空"的事实展示；动作回执是全量行，但不覆盖队列行的缺列。
 */
<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  activateAdSlot, createAdSlot, listAdSlots, pauseAdSlot,
  type AdminAdSlotView,
} from '../../api/admin'
import { V2ApiError } from '../../api/client'
import { describeFailure } from '../shared/errors'
import { formatRfc3339 } from '../shared/format'
import { useCursorList } from '../shared/useCursorList'

const { t } = useI18n()

const list = useCursorList<AdminAdSlotView, Record<string, never>>({
  // 契约列表是游标分页：服务端只给 cursor/limit，不给 offset/总数。
  fetchPage: async (query) => {
    const page = await listAdSlots(query)
    return { items: page.items, nextCursor: page.nextCursor ?? null, hasMore: page.hasMore }
  },
  filter: () => ({}),
})

/** 列可见性：只有本页数据里真的出现过该字段时才渲染这一列。 */
const visibleColumns = computed(() => ({
  creative: hasAny('creative'),
  targetUrl: hasAny('targetUrl'),
  startAt: hasAny('startAt'),
  endAt: hasAny('endAt'),
  impressionsCap: hasAny('impressionsCap'),
}))

function hasAny(field: keyof AdminAdSlotView): boolean {
  return list.rows.value.some((row) => row[field] !== undefined && row[field] !== null && row[field] !== '')
}

const createVisible = ref(false)
const creating = ref(false)
const form = ref({
  placement: '',
  creative: '',
  targetUrl: '',
  startAt: '',
  endAt: '',
  impressionsCap: undefined as number | undefined,
})

type TagType = 'primary' | 'success' | 'warning' | 'danger' | 'info'
function stateTag(state: string): TagType {
  return state === 'ACTIVE' ? 'success' : state === 'PAUSED' ? 'warning' : 'info'
}
function stateLabel(state: string): string {
  if (state === 'ACTIVE') return t('admin.v2.adSlots.stateActive')
  if (state === 'PAUSED') return t('admin.v2.adSlots.statePaused')
  if (state === 'DRAFT') return t('admin.v2.adSlots.stateDraft')
  return state
}

function refresh(): void {
  void list.reload()
}

/** el-table 插槽行是 any：收窄回契约行类型，避免模板里整页失去类型约束。 */
function asSlot(row: unknown): AdminAdSlotView {
  return row as AdminAdSlotView
}

async function submitCreate(): Promise<void> {
  const f = form.value
  if (!f.placement.trim() || !f.creative.trim() || !f.targetUrl.trim()
    || !f.startAt || !f.endAt) {
    ElMessage.warning(t('admin.v2.adSlots.warnIncomplete'))
    return
  }
  if (new Date(f.endAt) <= new Date(f.startAt)) {
    ElMessage.warning(t('admin.v2.adSlots.warnEndAfterStart'))
    return
  }
  creating.value = true
  try {
    await createAdSlot({
      placement: f.placement.trim(),
      creative: f.creative.trim(),
      targetUrl: f.targetUrl.trim(),
      startAt: new Date(f.startAt).toISOString(),
      endAt: new Date(f.endAt).toISOString(),
      impressionsCap: f.impressionsCap,
    })
    ElMessage.success(t('admin.v2.adSlots.created'))
    createVisible.value = false
    form.value = { placement: '', creative: '', targetUrl: '', startAt: '', endAt: '', impressionsCap: undefined }
    await list.reload()
  } catch (cause) {
    ElMessage.error(describeFailure(cause))
  } finally {
    creating.value = false
  }
}

/** 在途动作所在行的 id：该行的激活/暂停按钮在途禁用，防止同一行动作未落就再次点击。 */
const actingId = ref('')

async function changeState(row: AdminAdSlotView, action: 'activate' | 'pause'): Promise<void> {
  if (actingId.value !== '') return // 已有行动作在途：重入直接返回
  // M8：上线/暂停是影响线上投放的状态翻转，先确认再发请求，避免误点暂停正在跑的广告。
  try {
    await ElMessageBox.confirm(
      action === 'activate'
        ? t('admin.v2.adSlots.confirmActivate', { placement: row.placement })
        : t('admin.v2.adSlots.confirmPause', { placement: row.placement }),
      action === 'activate'
        ? t('admin.v2.adSlots.actionActivate')
        : t('admin.v2.adSlots.actionPause'),
      { type: action === 'activate' ? 'info' : 'warning' },
    )
  } catch {
    return // 用户取消/关闭
  }
  actingId.value = row.id
  try {
    await (action === 'activate' ? activateAdSlot(row.id) : pauseAdSlot(row.id))
    ElMessage.success(action === 'activate' ? t('admin.v2.adSlots.activated') : t('admin.v2.adSlots.paused'))
    // 回执是全量行、队列行是残缺读模型：重拉列表，避免同一表格里混着两种形状。
    await list.reload()
  } catch (cause) {
    if (cause instanceof V2ApiError && cause.httpStatus === 409) {
      ElMessage.error(t('admin.v2.adSlots.conflict'))
      await list.reload()
      return
    }
    ElMessage.error(describeFailure(cause))
  } finally {
    actingId.value = ''
  }
}

defineExpose({
  list, form, createVisible, creating, visibleColumns, actingId,
  stateTag, stateLabel, asSlot, refresh, submitCreate, changeState,
})

onMounted(() => {
  refresh()
})
</script>

<template>
  <div class="v2-adslots">
    <el-alert type="info" :closable="false" class="v2-adslots__intro"
      :title="t('admin.v2.adSlots.introTitle')"
      :description="t('admin.v2.adSlots.introDesc')" />
    <!-- 口径诚实：小程序侧没有投放位读取端点，建了也投不出去；impressionsCap 也没有计数消费方。 -->
    <el-alert type="warning" :closable="false" class="v2-adslots__intro" data-test="ad-slots-client-gap"
      :title="t('admin.v2.adSlots.clientGapTitle')"
      :description="t('admin.v2.adSlots.clientGapNote')" />
    <div class="v2-adslots__bar">
      <el-button type="primary" @click="createVisible = true">
        {{ t('admin.v2.adSlots.newButton') }}
      </el-button>
      <el-button :disabled="list.busy.value" @click="refresh">
        {{ t('admin.v2.common.refresh') }}
      </el-button>
    </div>

    <div v-if="list.phase.value === 'loading' && list.loaded.value.length === 0" class="v2-adslots__phase">
      {{ t('admin.v2.common.loading') }}
    </div>
    <div v-else-if="list.phase.value === 'error'" class="v2-adslots__phase v2-adslots__phase--error" data-test="ad-slots-error">
      <p>{{ list.errorText.value }}</p>
      <el-button @click="refresh">{{ t('admin.v2.common.retry') }}</el-button>
    </div>
    <template v-else>
      <el-table :data="list.rows.value" style="width: 100%">
        <el-table-column prop="placement" :label="t('admin.v2.adSlots.colPlacement')" min-width="140" />
        <el-table-column
          v-if="visibleColumns.creative"
          prop="creative"
          :label="t('admin.v2.adSlots.colCreative')"
          min-width="180"
        />
        <el-table-column
          v-if="visibleColumns.targetUrl"
          prop="targetUrl"
          :label="t('admin.v2.adSlots.colTargetUrl')"
          min-width="180"
          show-overflow-tooltip
        />
        <el-table-column :label="t('admin.v2.adSlots.colStatus')" width="100">
          <template #default="{ row }">
            <el-tag :type="stateTag(String(row.state))">{{ stateLabel(String(row.state)) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column
          v-if="visibleColumns.startAt"
          :label="t('admin.v2.adSlots.colStart')"
          width="170"
        >
          <template #default="{ row }">{{ formatRfc3339(asSlot(row).startAt ?? undefined) }}</template>
        </el-table-column>
        <el-table-column
          v-if="visibleColumns.endAt"
          :label="t('admin.v2.adSlots.colEnd')"
          width="170"
        >
          <template #default="{ row }">{{ formatRfc3339(asSlot(row).endAt ?? undefined) }}</template>
        </el-table-column>
        <el-table-column
          v-if="visibleColumns.impressionsCap"
          prop="impressionsCap"
          :label="t('admin.v2.adSlots.labelImpressionsCap')"
          width="120"
        />
        <el-table-column fixed="right" :label="t('admin.v2.adSlots.colAction')" width="150">
          <template #default="{ row }">
            <el-button v-if="asSlot(row).state !== 'ACTIVE'" link type="success"
              :disabled="list.busy.value || actingId === asSlot(row).id"
              @click="changeState(asSlot(row), 'activate')">
              {{ t('admin.v2.adSlots.actionActivate') }}
            </el-button>
            <el-button v-if="asSlot(row).state === 'ACTIVE'" link type="warning"
              :disabled="list.busy.value || actingId === asSlot(row).id"
              @click="changeState(asSlot(row), 'pause')">
              {{ t('admin.v2.adSlots.actionPause') }}
            </el-button>
          </template>
        </el-table-column>
      </el-table>
      <div v-if="list.hasMore.value" class="v2-adslots__more">
        <el-button :loading="list.loadingMore.value" @click="list.loadMore()">
          {{ t('admin.v2.common.loadMore') }}
        </el-button>
      </div>
    </template>

    <el-dialog v-model="createVisible" :title="t('admin.v2.adSlots.dialogTitle')" width="560px"
      :close-on-click-modal="false">
      <el-form label-width="96px">
        <el-form-item :label="t('admin.v2.adSlots.labelPlacement')" required>
          <el-input v-model="form.placement" maxlength="64"
            :placeholder="t('admin.v2.adSlots.placementPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.adSlots.labelCreative')" required>
          <el-input v-model="form.creative" maxlength="512" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.adSlots.labelTargetUrl')" required>
          <el-input v-model="form.targetUrl" maxlength="512"
            :placeholder="t('admin.v2.adSlots.targetUrlPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.adSlots.labelStartAt')" required>
          <el-date-picker v-model="form.startAt" type="datetime" style="width: 100%" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.adSlots.labelEndAt')" required>
          <el-date-picker v-model="form.endAt" type="datetime" style="width: 100%" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.adSlots.labelImpressionsCap')">
          <el-input-number v-model="form.impressionsCap" :min="0" :controls="false"
            :placeholder="t('admin.v2.adSlots.capPlaceholder')" style="width: 100%" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="creating" @click="createVisible = false">
          {{ t('admin.v2.adSlots.cancel') }}
        </el-button>
        <el-button type="primary" :loading="creating" @click="submitCreate">
          {{ t('admin.v2.adSlots.confirmCreate') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.v2-adslots__intro { margin-bottom: 16px; }
.v2-adslots__bar { display: flex; gap: 12px; margin-bottom: 12px; }
.v2-adslots__phase { padding: 48px 0; text-align: center; color: var(--feige-text-secondary); }
.v2-adslots__phase--error { color: var(--feige-danger-text); }
.v2-adslots__more { display: flex; justify-content: center; padding-top: 12px; }
</style>
