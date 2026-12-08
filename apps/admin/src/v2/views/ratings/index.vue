<template>
  <div class="v2-ratings">
    <el-card>
      <template #header>
        <div class="v2-ratings__bar">
          <span class="v2-ratings__title">{{ t('admin.v2.ratings.title') }}</span>
          <el-select v-model="stateFilter" class="v2-ratings__select">
            <el-option :label="t('admin.v2.common.allStates')" value="" />
            <el-option v-for="value in RATING_STATE_DOMAIN" :key="value" :value="value"
                       :label="ratingStateText(value)" />
          </el-select>
          <el-button :disabled="list.busy.value" @click="list.reload()">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
      </template>

      <p v-if="list.localNote.value" class="v2-ratings__note">{{ list.localNote.value }}</p>

      <div v-if="list.phase.value === 'loading' && list.loaded.value.length === 0" class="v2-ratings__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-ratings__phase v2-ratings__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.ratings.empty')" />

      <template v-else>
        <el-table :data="list.rows.value" class="v2-ratings__table">
          <!-- ULID 全长 36 字符，min-width 200 装不下会折成两行（7.补.83 实拍）；单行截断 + 悬浮看全文 -->
          <el-table-column :label="t('admin.v2.ratings.colId')" min-width="200" show-overflow-tooltip>
            <template #default="{ row }">{{ asRow(row).id }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colTarget')" min-width="150">
            <template #default="{ row }">{{ targetTypeText(asRow(row).targetType) }} · {{ shortId(asRow(row).targetId) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.ratings.colScore')" width="90" align="right">
            <template #default="{ row }">{{ formatBps(asRow(row).scoreBps, 1000) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colBody')" min-width="160">
            <template #default="{ row }">{{ maskedOrDash(asRow(row).comment) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colState')" width="110">
            <template #default="{ row }">
              <el-tag :type="ratingStateTag(asRow(row).state)">{{ ratingStateText(asRow(row).state) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.ratings.colAppeal')" width="110">
            <template #default="{ row }">
              <span v-if="asRow(row).appealState">{{ ratingAppealStateText(asRow(row).appealState) }}</span>
              <span v-else class="v2-ratings__absent">{{ t('admin.v2.common.notIssued') }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colCreatedAt')" min-width="140">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).createdAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colActions')" width="200" fixed="right">
            <template #default="{ row }">
              <!-- 按状态门控（2026-11-15）：三键此前对任意状态恒显，对 HIDDEN 点隐藏/对 PUBLISHED
                   点恢复必吃 409。服务端语义：隐藏/改写只对 PUBLISHED、恢复只对 HIDDEN 成立
                   （2026-11-19 收窄：DELETED 行的恢复必 409，不再渲染必失败入口）。 -->
              <el-button v-if="asRow(row).state === 'PUBLISHED'" size="small" type="danger" :disabled="list.busy.value" @click="openVerdict(asRow(row), 'REMOVED')">{{ t('admin.v2.ratings.hide') }}</el-button>
              <el-button v-if="asRow(row).state === 'HIDDEN'" size="small" type="success" :disabled="list.busy.value" @click="openVerdict(asRow(row), 'UPHELD')">{{ t('admin.v2.ratings.restore') }}</el-button>
              <el-button v-if="asRow(row).state === 'PUBLISHED'" size="small" type="warning" :disabled="list.busy.value" @click="openVerdict(asRow(row), 'EDITED')">{{ t('admin.v2.ratings.rewrite') }}</el-button>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-ratings__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
      </template>
    </el-card>

    <el-dialog v-model="dialogVisible" :close-on-click-modal="false" :title="dialogTitle" width="560px">
      <p class="v2-ratings__dialog-fact">
        {{ t('admin.v2.ratings.dialogRating') }} {{ activeRow?.id }} · {{ t('admin.v2.ratings.dialogScore') }} {{ formatBps(activeRow?.scoreBps, 1000) }} · {{ t('admin.v2.ratings.dialogCurrent') }} {{ ratingStateText(activeRow?.state) }}
      </p>
      <el-form>
        <el-form-item :label="t('admin.v2.ratings.labelReason')">
          <el-input v-model="reason" type="textarea" :rows="3" maxlength="500" :placeholder="t('admin.v2.ratings.reasonPlaceholder')" />
        </el-form-item>
        <el-form-item v-if="activeVerdict === 'EDITED'" :label="t('admin.v2.ratings.labelNewComment')" required>
          <el-input v-model="newComment" type="textarea" :rows="3" maxlength="1000"
                    :placeholder="t('admin.v2.ratings.newCommentPlaceholder')" />
        </el-form-item>
      </el-form>
      <p v-if="activeVerdict === 'EDITED'" class="v2-ratings__dialog-note">{{ t('admin.v2.ratings.editAuditNote') }}</p>

      <template #footer>
        <el-button :disabled="list.busy.value" @click="dialogVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="list.busy.value" @click="confirm">{{ t('admin.v2.ratings.submitVerdict') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：课程/骑手/卖家评价申诉裁决（Admin 端）。
 *
 * 服务端三条出口（`V2AdminModerationController#moderateRating`）：
 *  REMOVED → hideRating、UPHELD → restoreRating、EDITED → editCommentByAdmin
 *  （改写正文 + RATING_EDIT 审计行，原文不再回显，隐藏态先恢复才能改写）。
 *  契约的 verdict 枚举名与动作语义不完全一致，按钮文案按服务端效果（隐藏/恢复/改写）写，
 *  提交值按契约枚举写，两边都不猜。EDITED 时弹窗多一个必填的「新评价正文」文本域
 *  （契约 newComment，上限 1000 与域校验同源）。
 * 评分是 `scoreBps = 评分×1000` 的整数，展示走 formatBps，禁止浮点参与。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { listRatings, moderateRating } from '../../api/admin'
import {
  RATING_STATE_DOMAIN,
  ratingStateTag,
  ratingStateText,
  formatBps,
  formatRfc3339,
  maskedOrDash,
  ratingAppealStateText,
} from '../shared/format'
import { describeActionFailure } from '../shared/errors'
import { V2ApiError } from '../../api/client'
import { useCursorList } from '../shared/useCursorList'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type RatingRow = Schemas['Rating']
type Verdict = Schemas['RatingModerationRequest']['verdict']

const { t } = useI18n()

const stateFilter = ref<'' | Schemas['AdminRatingState']>('')

const list = useCursorList<RatingRow, { state?: Schemas['AdminRatingState'] }>({
  fetchPage: (query) => listRatings(query),
  filter: () => ({ state: stateFilter.value === '' ? undefined : stateFilter.value }),
})

/** state 现在真的进 SQL 了：换筛选必须重新打一次服务端，否则下拉框改的是一个没人读的本地响应式值——点了没反应，比假筛选更难发现。 */
watch(stateFilter, () => void list.reload())

function asRow(row: unknown): RatingRow {
  return row as RatingRow
}

// 评价对象有三种（契约 RatingView.targetType = USER / RIDER / LISTING）。
// 直接拼原始枚举会在表里留下 "USER / 019abcde…" 这样的半英文行（7.补.83 实拍）。
function targetTypeText(value: string | undefined): string {
  switch (value) {
    case 'USER':
      return t('admin.v2.ratings.targetUser')
    case 'RIDER':
      return t('admin.v2.ratings.targetRider')
    case 'LISTING':
      return t('admin.v2.ratings.targetListing')
    default:
      return value ?? '—'
  }
}

// 缩略号取「后 6 位」而不是前 8 位：本系统 id 是 ULID，前 10 位是同一时期的时间戳，
// 同一页里所有行的前 8 位完全相同（实测三行都是 "019abcde"），等于没缩略。
function shortId(value: string | undefined): string {
  return value ? `…${value.slice(-6)}` : '—'
}

const dialogVisible = ref(false)
const activeRow = ref<RatingRow | null>(null)
const activeVerdict = ref<Verdict | null>(null)
const reason = ref('')
/** 仅 verdict=EDITED 用：改写后的评价正文（契约 newComment，1~1000 字符，服务端对空白按 400 拒绝）。 */
const newComment = ref('')

const dialogTitle = computed(() => {
  if (activeVerdict.value === 'REMOVED') return t('admin.v2.ratings.hideRating')
  if (activeVerdict.value === 'EDITED') return t('admin.v2.ratings.dialogTitleEdit')
  return t('admin.v2.ratings.restoreRating')
})

function openVerdict(row: RatingRow, verdict: Verdict): void {
  activeRow.value = row
  activeVerdict.value = verdict
  reason.value = ''
  newComment.value = ''
  dialogVisible.value = true
}

async function confirm(): Promise<void> {
  const row = activeRow.value
  const verdict = activeVerdict.value
  if (!row || !verdict || list.phase.value === 'submitting') return
  const text = reason.value.trim()
  if (text.length < 2) {
    ElMessage.warning(t('admin.v2.ratings.reasonMin'))
    return
  }
  if (text.length > 500) {
    ElMessage.warning(t('admin.v2.ratings.reasonMax'))
    return
  }
  const body: Schemas['RatingModerationRequest'] = { ratingId: row.id, verdict, reason: text }
  if (verdict === 'EDITED') {
    const comment = newComment.value.trim()
    if (comment.length === 0) {
      ElMessage.warning(t('admin.v2.ratings.newCommentRequired'))
      return
    }
    body.newComment = comment
  }
  const result = await list.runAction(() => moderateRating(body))
  if (!result.ok) {
    // 409 = 两人先后操作同一行（乐观锁/状态机拒绝）：先重拉拿到最新状态再播报，
    // 否则界面停留在陈旧行上，管理员再点一次还是 409。
    if (result.cause instanceof V2ApiError && result.cause.httpStatus === 409) {
      await list.reload()
    }
    ElMessage.error(describeActionFailure(result.cause))
    return
  }
  dialogVisible.value = false
  activeRow.value = null
  activeVerdict.value = null
  ElMessage.success(verdict === 'EDITED'
    ? t('admin.v2.ratings.editApplied')
    : t('admin.v2.ratings.applied', { state: ratingStateText(result.value.state) }))
  await list.reload()
}

defineExpose({
  list,
  stateFilter,
  dialogVisible,
  activeRow,
  activeVerdict,
  reason,
  newComment,
  shortId,
  targetTypeText,
  openVerdict,
  confirm,
})

onMounted(() => {
  void list.reload()
})
</script>

<style scoped>
.v2-ratings__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-ratings__title {
  font-weight: 600;
}
.v2-ratings__select {
  width: 140px;
}
.v2-ratings__note {
  margin: 0 0 8px;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-ratings__phase {
  padding: 48px 0;
  text-align: center;
  color: var(--feige-text-secondary);
}
.v2-ratings__phase--error {
  color: var(--feige-danger-text);
}
.v2-ratings__absent {
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-ratings__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-ratings__dialog-fact {
  margin: 0 0 12px;
  color: var(--feige-text-secondary);
  font-size: 13px;
}
.v2-ratings__dialog-note {
  margin: 8px 0 0;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
</style>
