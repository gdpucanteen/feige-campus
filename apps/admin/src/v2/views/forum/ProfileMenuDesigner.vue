<template>
  <el-dialog
    v-model="open"
    :title="t('admin.v2.forumSettings.profileMenuDesignerTitle')"
    width="1040px"
    top="5vh"
    :close-on-click-modal="false"
    :before-close="beforeClose"
    class="pmd-dialog"
    data-test="profile-menu-designer"
    @closed="designerFocus.restore()"
  >
    <div v-loading="loading" class="pmd" :class="{ 'pmd--has-alert': conflict || !!saveError }">
      <p class="pmd__hint">{{ t('admin.v2.forumSettings.profileMenuDesignerHint') }}</p>

      <div class="pmd__bar">
        <label class="pmd__layout">
          <span>{{ t('admin.v2.forumSettings.profileLayout') }}</span>
          <el-select v-model="layout" class="pmd__layout-select" data-test="pmd-layout">
            <el-option v-for="option in LAYOUT_OPTIONS" :key="option.value" :value="option.value" :label="t(option.label)" />
          </el-select>
        </label>
        <el-tag size="small" type="info">{{ t('admin.v2.forumSettings.profileMenuDesignerCount', { n: items.length }) }}</el-tag>
        <el-tag v-if="dirty" size="small" type="warning" data-test="pmd-dirty">{{ t('admin.v2.forumSettings.profileMenuDesignerUnsavedBadge') }}</el-tag>
        <span class="pmd__spacer" />
        <el-button data-test="pmd-reset" @click="resetToDefault">{{ t('admin.v2.forumSettings.profileMenuDesignerReset') }}</el-button>
      </div>

      <div v-if="loadError" class="pmd__error" data-test="pmd-error">{{ loadError }}</div>

      <div v-else class="pmd__groups">
        <section
          v-for="group in groups"
          :key="group.key"
          class="pmd__group"
          :class="`pmd__group--${group.key}`"
          :data-test="`pmd-group-${group.key}`"
        >
          <header class="pmd__group-head">
            <span class="pmd__dot" />
            <strong>{{ t(group.titleKey) }}</strong>
            <el-tag size="small" round>{{ group.items.length }}</el-tag>
          </header>
          <div
            class="pmd__list"
            :class="{ 'is-drop-target': dropHint?.group === group.key && dropHint.index === group.items.length }"
            @dragover.prevent="onDragOver(group.key, group.items.length)"
            @drop.prevent="onDrop(group.key, group.items.length)"
            @dragleave="clearDropHint"
          >
            <article
              v-for="(item, index) in group.items"
              :key="item.key"
              class="pmd__item"
              :class="{ 'is-dragging': dragKey === item.key, 'is-drop-before': dropHint?.group === group.key && dropHint.index === index }"
              :data-test="`pmd-item-${item.key}`"
              @dragend="clearDrag"
              @dragover.prevent.stop="onDragOver(group.key, index)"
              @drop.prevent.stop="onDrop(group.key, index)"
            >
              <div class="pmd__item-head">
                <span
                  class="pmd__handle"
                  draggable="true"
                  :title="t('admin.v2.forumSettings.profileMenuDesignerDrag')"
                  @dragstart="onDragStart($event, item)"
                >⋮⋮</span>
                <span class="pmd__icon" :class="`pmd__icon--${group.key}`">{{ initialOf(item) }}</span>
                <div class="pmd__item-main">
                  <el-input
                    v-model="item.label"
                    class="pmd__name"
                    size="small"
                    maxlength="24"
                    :placeholder="defaultLabel(item)"
                    :data-test="`pmd-label-${item.key}`"
                  />
                  <div class="pmd__ops">
                    <el-button
                      size="small"
                      text
                      :disabled="index === 0"
                      :title="t('admin.v2.forumSettings.profileMenuDesignerMoveUp')"
                      :aria-label="t('admin.v2.forumSettings.profileMenuDesignerMoveUp')"
                      :data-test="`pmd-up-${item.key}`"
                      @click="moveWithinGroup(item, -1)"
                    >↑</el-button>
                    <el-button
                      size="small"
                      text
                      :disabled="index === group.items.length - 1"
                      :title="t('admin.v2.forumSettings.profileMenuDesignerMoveDown')"
                      :aria-label="t('admin.v2.forumSettings.profileMenuDesignerMoveDown')"
                      :data-test="`pmd-down-${item.key}`"
                      @click="moveWithinGroup(item, 1)"
                    >↓</el-button>
                  </div>
                </div>
              </div>
              <div class="pmd__path" :title="item.path">
                <el-select
                  v-model="item.path"
                  size="small"
                  filterable
                  allow-create
                  default-first-option
                  :aria-label="t('admin.v2.forumSettings.profileMenuDesignerTarget')"
                  :placeholder="t('admin.v2.forumSettings.profileMenuDesignerTarget')"
                  :data-test="`pmd-path-${item.key}`"
                >
                  <el-option
                    v-for="page in pageOptions"
                    :key="page.path"
                    :value="page.path"
                    :label="page.path"
                  />
                </el-select>
              </div>
            </article>
            <p v-if="group.items.length === 0" class="pmd__empty">{{ t('admin.v2.forumSettings.profileMenuDesignerEmpty') }}</p>
          </div>
        </section>
      </div>
    </div>

    <template #footer>
      <div class="pmd__footer">
        <el-alert
          v-if="conflict"
          class="pmd__alert"
          type="warning"
          :closable="false"
          show-icon
          data-test="pmd-conflict"
        >
          <template #title>{{ t('admin.v2.forumSettings.profileMenuDesignerConflict') }}</template>
          <div class="pmd__alert-body">
            <span>{{ t('admin.v2.forumSettings.profileMenuDesignerConflictHint') }}</span>
            <el-button size="small" data-test="pmd-conflict-reload" @click="reloadLatest">
              {{ t('admin.v2.forumSettings.profileMenuDesignerConflictReload') }}
            </el-button>
          </div>
        </el-alert>
        <el-alert
          v-else-if="saveError"
          class="pmd__alert"
          type="error"
          :closable="false"
          show-icon
          data-test="pmd-save-error"
        >
          <template #title>{{ t('admin.v2.forumSettings.profileMenuDesignerSaveFailed', { text: saveError }) }}</template>
        </el-alert>
        <el-input
          v-model="reason"
          class="pmd__reason"
          maxlength="200"
          :placeholder="t('admin.v2.forumSettings.profileMenuDesignerReason')"
          data-test="pmd-reason"
        />
        <el-button @click="requestClose">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :loading="saving" :disabled="loading || saving || !!loadError || conflict" data-test="pmd-save" @click="save">
          {{ t('admin.v2.forumSettings.profileMenuDesignerSave') }}
        </el-button>
      </div>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
/**
 * “我的”页功能入口低代码编排器（2026-11-22）。
 *
 * 与小程序共用 @feige/api-core 的入口目录：后台只改顺序 / 文案 / 目标页 / 分组，
 * 不能造出没有图标与兜底文案的入口。保存落到 forum-settings 的 profile.menuItems
 * （JSON 串）与 profile.menuLayout（版式）两个键，小程序下一次进页即消费。
 *
 * 拖拽落点算法在 moveProfileMenuItem 纯函数里，本组件只负责 DOM 事件与表单呈现，
 * 便于单测与后续编辑器复用。
 */
import { computed, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  PROFILE_MENU_GROUP_ORDER,
  catalogEntryFor,
  defaultProfileMenuItems,
  moveProfileMenuItem,
  parseProfileMenuItems,
  serializeProfileMenuItems,
  type ProfileMenuGroupKey,
  type ProfileMenuItemConfig,
} from '@feige/api-core'
import { getForumSettings, updateForumSettings } from '../../api/admin'
import { V2ApiError } from '../../api/client'
import { useDialogFocusReturn } from '../../shared/dialog-focus'
import { describeActionFailure } from '../shared/errors'
import { NAV_PAGE_REGISTRY } from '../nav-config/page-registry'

const props = defineProps<{ modelValue: boolean }>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean]; saved: [] }>()

const { t } = useI18n()
const designerFocus = useDialogFocusReturn()

const LAYOUT_OPTIONS = [
  { value: 0, label: 'admin.v2.forumSettings.profileLayoutClassic' },
  { value: 1, label: 'admin.v2.forumSettings.profileLayoutGrid' },
  { value: 2, label: 'admin.v2.forumSettings.profileLayoutBento' },
  { value: 3, label: 'admin.v2.forumSettings.profileLayoutDock' },
  { value: 4, label: 'admin.v2.forumSettings.profileLayoutTiles' },
  { value: 5, label: 'admin.v2.forumSettings.profileLayoutMosaic' },
  { value: 6, label: 'admin.v2.forumSettings.profileLayoutGlass' },
] as const

const GROUP_TITLE_KEYS: Record<ProfileMenuGroupKey, string> = {
  trade: 'admin.v2.forumSettings.profileMenuGroupTrade',
  errand: 'admin.v2.forumSettings.profileMenuGroupErrand',
  content: 'admin.v2.forumSettings.profileMenuGroupContent',
  account: 'admin.v2.forumSettings.profileMenuGroupAccount',
}

const open = computed({
  get: () => props.modelValue,
  set: (value: boolean) => emit('update:modelValue', value),
})

const loading = ref(false)
const saving = ref(false)
const loadError = ref('')
/** 409 后保留本地改动，但锁住保存，必须先拉回最新配置，避免对着旧版本反复撞锁。 */
const conflict = ref(false)
/** 非冲突类保存失败（网络中断、5xx）：留在弹窗里给出可重试的持久提示。 */
const saveError = ref('')
const version = ref(0)
const layout = ref(1)
const items = ref<ProfileMenuItemConfig[]>(defaultProfileMenuItems())
const reason = ref(t('admin.v2.forumSettings.profileMenuDesignerReasonDefault'))
const loadedLayout = ref(1)
const loadedItems = ref('')

const dragKey = ref('')
const dropHint = ref<{ group: ProfileMenuGroupKey; index: number } | null>(null)

const groups = computed(() =>
  PROFILE_MENU_GROUP_ORDER.map((key) => ({
    key,
    titleKey: GROUP_TITLE_KEYS[key],
    items: items.value.filter((item) => item.group === key),
  })),
)

/** 目标页下拉：内置路由注册表；允许运营直接输入未登记的站内路径（服务端只校验 /v2/ 与 /pages/）。 */
const pageOptions = computed(() => NAV_PAGE_REGISTRY)

const dirty = computed(() =>
  layout.value !== loadedLayout.value
  || serializeProfileMenuItems(items.value) !== loadedItems.value)

function defaultLabel(item: ProfileMenuItemConfig): string {
  return catalogEntryFor(item.key)?.labelZh ?? item.key
}

function initialOf(item: ProfileMenuItemConfig): string {
  return (item.label.trim() || defaultLabel(item)).slice(0, 1)
}

function applySettings(source: Record<string, number | string> | undefined, nextVersion: number): void {
  version.value = nextVersion
  const mode = Number(source?.['profile.menuLayout'])
  layout.value = LAYOUT_OPTIONS.some((option) => option.value === mode) ? mode : 1
  loadedLayout.value = layout.value
  const parsed = parseProfileMenuItems(source?.['profile.menuItems'])
  items.value = parsed ?? defaultProfileMenuItems()
  loadedItems.value = serializeProfileMenuItems(items.value)
  loadError.value = ''
}

async function load(): Promise<void> {
  loading.value = true
  loadError.value = ''
  try {
    const data = await getForumSettings()
    applySettings(data.values, data.version)
    // 只有真正拿到最新配置才解除冲突；重新加载失败时保留冲突条，避免继续对着旧版本保存。
    conflict.value = false
    saveError.value = ''
  } catch (cause) {
    loadError.value = describeActionFailure(cause)
  } finally {
    loading.value = false
  }
}

/** 冲突后按管理员确认，用服务端最新值覆盖本地；这是唯一会主动丢改动的路径。 */
async function reloadLatest(): Promise<void> {
  if (!(await confirmDiscard())) return
  await load()
}

function resetToDefault(): void {
  items.value = defaultProfileMenuItems()
  layout.value = 1
  clearDrag()
}

/** 关闭前确认：入口编排是手工劳动，别让误点 X / 取消把整轮改动静默丢掉。 */
async function confirmDiscard(): Promise<boolean> {
  if (!dirty.value) return true
  try {
    await ElMessageBox.confirm(
      t('admin.v2.forumSettings.profileMenuDesignerDiscardMessage'),
      t('admin.v2.forumSettings.profileMenuDesignerDiscardTitle'),
      {
        type: 'warning',
        confirmButtonText: t('admin.v2.forumSettings.profileMenuDesignerDiscard'),
        cancelButtonText: t('admin.v2.common.cancel'),
      },
    )
    return true
  } catch {
    return false
  }
}

async function beforeClose(done: () => void): Promise<void> {
  if (await confirmDiscard()) done()
}

async function requestClose(): Promise<void> {
  if (await confirmDiscard()) open.value = false
}

function onDragStart(event: DragEvent, item: ProfileMenuItemConfig): void {
  dragKey.value = item.key
  event.dataTransfer?.setData('text/plain', item.key)
  if (event.dataTransfer) event.dataTransfer.effectAllowed = 'move'
}

function onDragOver(group: ProfileMenuGroupKey, index: number): void {
  if (!dragKey.value) return
  dropHint.value = { group, index }
}

function clearDropHint(): void {
  dropHint.value = null
}

function clearDrag(): void {
  dragKey.value = ''
  clearDropHint()
}

function onDrop(group: ProfileMenuGroupKey, index: number): void {
  if (!dragKey.value) return
  items.value = moveProfileMenuItem(items.value, dragKey.value, group, index)
  clearDrag()
}

function moveWithinGroup(item: ProfileMenuItemConfig, delta: number): void {
  const groupItems = items.value.filter((candidate) => candidate.group === item.group)
  const index = groupItems.findIndex((candidate) => candidate.key === item.key)
  const target = index + delta
  if (index < 0 || target < 0 || target >= groupItems.length) return
  items.value = moveProfileMenuItem(items.value, item.key, item.group, target)
}

async function save(): Promise<void> {
  if (loadError.value) return
  if (!dirty.value) {
    ElMessage.warning(t('admin.v2.forumSettings.profileMenuDesignerNoChanges'))
    return
  }
  const text = reason.value.trim()
  if (text.length < 2) {
    ElMessage.warning(t('admin.v2.forumSettings.reasonTooShort'))
    return
  }
  const overrides: Record<string, number | string> = {}
  if (layout.value !== loadedLayout.value) overrides['profile.menuLayout'] = layout.value
  const nextItems = serializeProfileMenuItems(items.value)
  if (nextItems !== loadedItems.value) overrides['profile.menuItems'] = nextItems
  if (Object.keys(overrides).length === 0) {
    ElMessage.warning(t('admin.v2.forumSettings.profileMenuDesignerNoChanges'))
    return
  }
  saving.value = true
  conflict.value = false
  saveError.value = ''
  try {
    const saved = await updateForumSettings({ expectedVersion: version.value, reason: text, overrides })
    applySettings(saved.values, saved.version)
    ElMessage.success(t('admin.v2.forumSettings.profileMenuDesignerSaved'))
    emit('saved')
    open.value = false
  } catch (cause) {
    if (cause instanceof V2ApiError && cause.httpStatus === 409) {
      conflict.value = true
    } else {
      saveError.value = describeActionFailure(cause)
    }
  } finally {
    saving.value = false
  }
}

watch(
  () => props.modelValue,
  (visible) => {
    if (visible) {
      designerFocus.remember()
      // 每次重新打开都是一次新编排；旧弹窗遗留的冲突/失败条不能带进来。
      conflict.value = false
      saveError.value = ''
      void load()
    }
  },
  { immediate: true },
)

defineExpose({ load, save, reloadLatest, items, layout, groups, dirty, conflict, saveError, onDragStart, onDragOver, onDrop, moveWithinGroup, resetToDefault, requestClose, beforeClose, loadedItems })
</script>

<style scoped>
:global(.pmd-dialog) { max-width: calc(100vw - 32px); }

.pmd__hint { margin: 0 0 12px; color: var(--feige-text-secondary); font-size: 13px; line-height: 1.55; }
.pmd__bar { display: flex; align-items: center; flex-wrap: wrap; gap: 8px 12px; margin-bottom: 14px; }
.pmd__layout { display: inline-flex; align-items: center; gap: 8px; font-size: 13px; }
.pmd__layout-select { width: 240px; }
.pmd__spacer { flex: 1; }
.pmd__error { padding: 12px; color: var(--el-color-danger); }
.pmd__groups { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px; max-height: 70vh; overflow: auto; padding-bottom: 2px; }
/* 底部错误条会占约 88px；同步压缩列表区，避免 1024/短屏把保存按钮顶出视口。 */
.pmd--has-alert .pmd__groups { max-height: calc(70vh - 88px); }
.pmd__group { border: 1px solid var(--el-border-color-lighter); border-radius: 12px; background: var(--el-fill-color-lighter); padding: 10px; min-height: 240px; }
.pmd__group-head { display: flex; align-items: center; gap: 6px; margin-bottom: 10px; }
.pmd__dot { width: 8px; height: 8px; border-radius: 50%; background: #94a3b8; }
.pmd__group--trade .pmd__dot { background: #f59e0b; }
.pmd__group--errand .pmd__dot { background: #3b82f6; }
.pmd__group--content .pmd__dot { background: #8b5cf6; }
.pmd__group--account .pmd__dot { background: #10b981; }
.pmd__group-head strong { font-size: 13px; }
.pmd__list { display: flex; flex-direction: column; gap: 6px; min-height: 40px; padding: 2px; border-radius: 8px; }
.pmd__list.is-drop-target { background: var(--el-color-primary-light-9); }
.pmd__item { display: flex; flex-direction: column; align-items: stretch; gap: 5px; padding: 6px; border: 1px solid var(--el-border-color-lighter); border-radius: 9px; background: var(--el-bg-color-overlay); cursor: default; transition: border-color 120ms ease, box-shadow 120ms ease; }
.pmd__item:hover { border-color: var(--el-color-primary-light-7); }
.pmd__item.is-dragging { opacity: .45; }
.pmd__item.is-drop-before { box-shadow: inset 0 2px 0 0 var(--el-color-primary); }
.pmd__item-head { display: flex; align-items: center; gap: 6px; min-width: 0; }
.pmd__handle { width: 18px; height: 28px; flex: none; display: inline-flex; align-items: center; justify-content: center; color: var(--el-text-color-secondary); font-size: 14px; line-height: 1; letter-spacing: -2px; cursor: grab; user-select: none; border-radius: 4px; }
.pmd__handle:active { cursor: grabbing; background: var(--el-fill-color-light); }
.pmd__icon { width: 26px; height: 26px; flex: 0 0 26px; display: inline-flex; align-items: center; justify-content: center; border-radius: 8px; font-size: 12px; font-weight: 700; color: #fff; background: #94a3b8; }
.pmd__icon--trade { background: #f59e0b; }
.pmd__icon--errand { background: #3b82f6; }
.pmd__icon--content { background: #8b5cf6; }
.pmd__icon--account { background: #10b981; }
.pmd__item-main { flex: 1; min-width: 0; display: flex; align-items: center; gap: 4px; }
.pmd__name { flex: 1; min-width: 0; }
.pmd__path { display: flex; min-width: 0; }
.pmd__path :deep(.el-select) { width: 100%; }
.pmd__ops { flex: none; display: flex; flex-direction: column; gap: 0; }
.pmd__ops :deep(.el-button) { margin-left: 0; padding: 0; width: 22px; height: 19px; font-size: 12px; color: var(--el-text-color-secondary); }
.pmd__empty { margin: 8px 0; color: var(--el-text-color-placeholder); font-size: 12px; text-align: center; }
.pmd__footer { display: flex; align-items: center; flex-wrap: wrap; gap: 10px; }
.pmd__alert { width: 100%; }
.pmd__alert :deep(.el-alert__content) { width: 100%; }
.pmd__alert-body { display: flex; align-items: center; flex-wrap: wrap; gap: 8px 12px; font-size: 12px; line-height: 1.5; }
.pmd__reason { flex: 1; min-width: 220px; }
@media (max-width: 1100px) {
  .pmd__groups { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
@media (max-width: 720px) {
  .pmd__groups { grid-template-columns: minmax(0, 1fr); }
  .pmd__layout-select { width: min(240px, 62vw); }
}
</style>
