<template>
  <div class="v2-nav-config">
    <el-card>
      <template #header>
        <div class="v2-nav-config__bar">
          <span class="v2-nav-config__title">{{ t('admin.v2.navConfig.title') }}</span>
          <el-tag v-if="form" size="small">{{ t('admin.v2.navConfig.version') }} {{ version }}</el-tag>
          <span v-if="dirty" class="v2-nav-config__dirty">{{ t('admin.v2.navConfig.dirty') }}</span>
          <span v-if="loaded?.updatedAt" class="v2-nav-config__meta">
            {{ t('admin.v2.navConfig.lastSaved') }}: {{ loaded.updatedBy || '-' }} · {{ formatRfc3339(loaded.updatedAt) }}
          </span>
          <el-button :disabled="loading" @click="load">{{ t('admin.v2.navConfig.refresh') }}</el-button>
        </div>
      </template>

      <el-alert type="info" :closable="false" class="v2-nav-config__note"
                :title="t('admin.v2.navConfig.note')" />

      <!-- 加载失败：给出可见的错误块与重试，不留一个只有页头的空壳（运营会以为"没地方选"） -->
      <div v-if="!form && loadError" class="v2-nav-config__loadfail" data-test="nav-config-loadfail">
        <div class="v2-nav-config__loadfail-text">
          <strong>{{ t('admin.v2.navConfig.loadFailTitle') }}</strong>
          <p class="v2-nav-config__hint">{{ t('admin.v2.navConfig.loadFailHint') }}</p>
          <p class="v2-nav-config__hint">{{ loadError }}</p>
        </div>
        <el-button type="primary" plain :loading="loading" @click="load">
          {{ t('admin.v2.navConfig.retry') }}
        </el-button>
      </div>
      <div v-if="form" class="v2-nav-config__layout">
        <div class="v2-nav-config__editor">
          <h4 class="v2-nav-config__group">{{ t('admin.v2.navConfig.global') }}</h4>
          <el-form label-width="150px" class="v2-nav-config__form">
            <el-form-item :label="t('admin.v2.navConfig.labelBackground')">
              <el-color-picker v-model="form.backgroundColor" />
            </el-form-item>
            <el-form-item :label="t('admin.v2.navConfig.labelColor')">
              <el-color-picker v-model="form.color" />
            </el-form-item>
            <el-form-item :label="t('admin.v2.navConfig.labelSelectedColor')">
              <el-color-picker v-model="form.selectedColor" />
            </el-form-item>
            <el-form-item :label="t('admin.v2.navConfig.labelHeight')">
              <div class="v2-nav-config__row">
                <el-slider v-model="form.height" :min="80" :max="220" :step="4" show-input class="v2-nav-config__slider" />
                <span class="v2-nav-config__hint">{{ t('admin.v2.navConfig.heightUnit') }}</span>
              </div>
            </el-form-item>
            <el-form-item :label="t('admin.v2.navConfig.labelBorderStyle')">
              <el-radio-group v-model="form.borderStyle">
                <el-radio value="black">{{ t('admin.v2.navConfig.borderStyleBlack') }}</el-radio>
                <el-radio value="white">{{ t('admin.v2.navConfig.borderStyleWhite') }}</el-radio>
                <el-radio value="none">{{ t('admin.v2.navConfig.borderStyleNone') }}</el-radio>
              </el-radio-group>
            </el-form-item>
            <el-form-item :label="t('admin.v2.navConfig.labelBorderWidth')">
              <div class="v2-nav-config__row">
                <el-slider v-model="form.borderWidth" :min="0" :max="16" :step="1" show-input
                           class="v2-nav-config__slider" :disabled="form.borderStyle === 'none'" />
                <span class="v2-nav-config__hint">{{ t('admin.v2.navConfig.borderWidthUnit') }}</span>
              </div>
            </el-form-item>
            <el-form-item :label="t('admin.v2.navConfig.labelBorderLineStyle')">
              <el-radio-group v-model="form.borderLineStyle" :disabled="form.borderStyle === 'none'">
                <el-radio value="solid">{{ t('admin.v2.navConfig.borderLineSolid') }}</el-radio>
                <el-radio value="dashed">{{ t('admin.v2.navConfig.borderLineDashed') }}</el-radio>
                <el-radio value="dotted">{{ t('admin.v2.navConfig.borderLineDotted') }}</el-radio>
              </el-radio-group>
            </el-form-item>
            <el-form-item :label="t('admin.v2.navConfig.labelBorderColor')">
              <div class="v2-nav-config__row">
                <el-input v-model="form.borderColor" maxlength="7" clearable style="width: 180px"
                          :placeholder="t('admin.v2.navConfig.borderColorPlaceholder')"
                          :disabled="form.borderStyle === 'none'" />
                <span v-if="form.borderColor && !colorError(form.borderColor)" class="v2-nav-config__swatch"
                      :style="{ background: form.borderColor }" />
              </div>
            </el-form-item>
          </el-form>

          <h4 class="v2-nav-config__group">
            {{ t('admin.v2.navConfig.slots') }}（{{ form.items.length }}/5 · {{ t('admin.v2.navConfig.maxSlots') }}）
          </h4>
          <div class="v2-nav-config__slots">
            <el-card v-for="(item, index) in form.items" :key="item.key" class="v2-nav-config__slot"
                     :class="{ 'v2-nav-config__slot--error': slotError(index) }">
              <div class="v2-nav-config__slot-head">
                <span class="v2-nav-config__slot-index">{{ index + 1 }}</span>
                <span class="v2-nav-config__slot-title">{{ item.label || item.key }}</span>
                <el-button-group>
                  <el-button size="small" :disabled="index === 0" @click="moveSlot(index, -1)">↑</el-button>
                  <el-button size="small" :disabled="index === form.items.length - 1" @click="moveSlot(index, 1)">↓</el-button>
                  <el-button size="small" type="danger" plain @click="removeSlot(index)">{{ t('admin.v2.navConfig.removeSlot') }}</el-button>
                </el-button-group>
              </div>
              <el-form label-width="128px" label-position="left" class="v2-nav-config__slot-form">
                <el-form-item :label="t('admin.v2.navConfig.itemLabel')">
                  <el-input v-model="item.label" maxlength="8" show-word-limit />
                </el-form-item>
                <el-form-item :label="t('admin.v2.navConfig.itemKey')">
                  <div class="v2-nav-config__keyrow">
                    <el-select v-model="item.key" filterable allow-create default-first-option
                               class="v2-nav-config__key"
                               :placeholder="t('admin.v2.navConfig.presetHint')"
                               @change="applyPresetByKey(index, $event)">
                      <el-option v-for="p in NAV_ITEM_PRESETS" :key="p.key"
                                 :label="`${p.label || t('admin.v2.navConfig.presetNoLabel')}（${p.key}）`"
                                 :value="p.key" />
                    </el-select>

                  </div>
                  <div class="v2-nav-config__hint v2-nav-config__keyhint" :title="t('admin.v2.navConfig.presetKeyHint')">{{ t('admin.v2.navConfig.presetKeyHint') }}</div>
                  <span v-if="keyError(item)" class="v2-nav-config__err">{{ keyError(item) }}</span>
                </el-form-item>
                <el-form-item :label="t('admin.v2.navConfig.itemIcon')">
                  <div class="v2-nav-config__row">
                    <div class="v2-nav-config__icon-preview" :style="iconBg(item, false)"></div>
                    <el-button size="small" @click="openPicker(index, 'icon')">{{ t('admin.v2.navConfig.iconPickerTitle') }}</el-button>
                  </div>
                </el-form-item>
                <el-form-item :label="t('admin.v2.navConfig.itemSelectedIcon')">
                  <div class="v2-nav-config__row">
                    <el-switch v-model="item.useSameSelectedIcon" />
                    <span class="v2-nav-config__hint">{{ t('admin.v2.navConfig.sameAsIcon') }}</span>
                    <template v-if="!item.useSameSelectedIcon">
                      <div class="v2-nav-config__icon-preview" :style="iconBg(item, true)"></div>
                      <el-button size="small" @click="openPicker(index, 'selectedIcon')">{{ t('admin.v2.navConfig.iconPickerTitle') }}</el-button>
                    </template>
                  </div>
                </el-form-item>
                <el-form-item :label="t('admin.v2.navConfig.iconSize')">
                  <div class="v2-nav-config__row">
                    <el-slider v-model="item.iconSize" :min="20" :max="96" :step="4" show-input class="v2-nav-config__slider" />
                    <span class="v2-nav-config__hint">{{ t('admin.v2.navConfig.iconSizeUnit') }}</span>
                  </div>
                </el-form-item>
                <el-form-item :label="t('admin.v2.navConfig.itemColor')">
                  <el-color-picker v-model="item.color" @change="markColorExplicit(index, 'color')" />
                  <span class="v2-nav-config__hint">（{{ t('admin.v2.navConfig.labelColor') }}）</span>
                </el-form-item>
                <el-form-item :label="t('admin.v2.navConfig.itemSelectedColor')">
                  <el-color-picker v-model="item.selectedColor" @change="markColorExplicit(index, 'selectedColor')" />
                  <span class="v2-nav-config__hint">（{{ t('admin.v2.navConfig.labelSelectedColor') }}）</span>
                </el-form-item>
                <el-form-item :label="t('admin.v2.navConfig.itemPath')">
                  <el-select v-model="item.path" filterable class="v2-nav-config__path">
                    <el-option-group v-for="group in pageGroups" :key="group" :label="group">
                      <el-option v-for="page in NAV_PAGE_REGISTRY.filter((p) => p.group === group)" :key="page.path"
                                 :label="`${page.label}（${page.path}）`" :value="page.path" />
                    </el-option-group>
                  </el-select>
                  <span v-if="pathError(item)" class="v2-nav-config__err">{{ pathError(item) }}</span>
                </el-form-item>
                <el-form-item :label="t('admin.v2.navConfig.itemRaised')">
                  <el-switch v-model="item.raised" />
                </el-form-item>
                <el-form-item :label="t('admin.v2.navConfig.itemBadge')">
                  <el-select v-model="item.badge" class="v2-nav-config__path">
                    <el-option :label="t('admin.v2.navConfig.badgeNone')" value="" />
                    <el-option :label="t('admin.v2.navConfig.badgeUnread')" value="unread" />
                  </el-select>
                </el-form-item>
              </el-form>
            </el-card>
          </div>
          <div class="v2-nav-config__addrow">
            <el-button type="primary" :disabled="form.items.length >= 5" @click="openPresetPicker">
              <el-icon><Plus /></el-icon>{{ t('admin.v2.navConfig.addSlot') }}
            </el-button>
            <el-button :disabled="form.items.length >= 5" @click="addSlot">
              {{ t('admin.v2.navConfig.presetCustom') }}
            </el-button>
            <span class="v2-nav-config__hint">{{ t('admin.v2.navConfig.addSlotHint') }}</span>
          </div>
          <div v-if="summaryError" class="v2-nav-config__err v2-nav-config__err--summary">{{ summaryError }}</div>
        </div>

        <div class="v2-nav-config__preview">
          <div class="v2-nav-config__preview-head">
            <h4 class="v2-nav-config__group">{{ t('admin.v2.navConfig.preview') }}</h4>
            <span class="v2-nav-config__preview-mode">{{ previewDark ? t('admin.v2.navConfig.previewDark') : t('admin.v2.navConfig.previewLight') }}</span>
            <el-switch v-model="previewDark" class="v2-nav-config__preview-switch"
                       :aria-label="previewDark ? t('admin.v2.navConfig.previewDark') : t('admin.v2.navConfig.previewLight')" />
          </div>
          <p class="v2-nav-config__hint">{{ t('admin.v2.navConfig.previewHint') }}</p>
          <div class="v2-nav-config__phone" :class="{ 'v2-nav-config__phone--dark': previewDark }">
            <div class="v2-nav-config__screen">
              <div class="v2-nav-config__screen-text">{{ previewTitle }}</div>
            </div>
            <div class="v2-nav-config__bar" :style="barStyle()">
              <div v-for="item in form.items" :key="item.key" class="v2-nav-config__bar-item"
                   :class="{ 'v2-nav-config__bar-item--active': previewActive === item.key,
                             'v2-nav-config__bar-item--raised': item.raised }"
                   @click="previewActive = item.key">
                <div class="v2-nav-config__bar-icon" :style="barIconStyle(item)"></div>
                <div v-if="item.label" class="v2-nav-config__bar-label"
                     :style="{ color: barLabelColor(item) }">{{ item.label }}</div>
                <div v-if="item.badge === 'unread'" class="v2-nav-config__bar-dot"></div>
              </div>
            </div>
          </div>
        </div>
      </div>

      <el-form v-if="form" label-width="128px" class="v2-nav-config__foot">
        <el-form-item :label="t('admin.v2.navConfig.reasonLabel')">
          <el-input v-model="reason" type="textarea" :rows="2" maxlength="200"
                    :placeholder="t('admin.v2.navConfig.reasonPlaceholder')" />
        </el-form-item>
      </el-form>

      <!-- 失败态没有可保存的内容：footer 整体不渲染，避免「点了没反应」的误导 -->
      <template v-if="form" #footer>
        <el-button :disabled="loading || saving" @click="resetDefaults">{{ t('admin.v2.navConfig.reset') }}</el-button>
        <el-button :disabled="saving" @click="load">{{ t('admin.v2.navConfig.cancel') }}</el-button>
        <el-button type="primary" :disabled="loading || saving" @click="save">
          {{ saving ? t('admin.v2.navConfig.saving') : t('admin.v2.navConfig.save') }}
        </el-button>
      </template>
    </el-card>

    <el-dialog v-model="iconPicker.open" :title="t('admin.v2.navConfig.iconPickerTitle')" width="560px" @closed="iconFocus.restore()">
      <el-tabs v-model="iconPicker.tab">
        <el-tab-pane :label="t('admin.v2.navConfig.iconTabBuiltin')" name="builtin">
          <div class="v2-nav-config__icon-grid">
            <div v-for="ic in BUILTIN_NAV_ICONS" :key="ic.key" class="v2-nav-config__icon-cell"
                 @click="pickBuiltin(ic.key)">
              <div class="v2-nav-config__icon-cell-icon"
                   :style="{ backgroundImage: builtinIconDataUri(ic.key, pickerTint()) }"></div>
              <span>{{ ic.label }}</span>
            </div>
          </div>
        </el-tab-pane>
        <el-tab-pane :label="t('admin.v2.navConfig.iconTabLibrary')" name="library">
          <div class="v2-nav-config__lib-actions">
            <input ref="uploadInput" type="file" accept="image/png,image/jpeg,image/webp"
                   class="v2-nav-config__hidden" @change="onUploadFileChange" />
            <el-button :disabled="uploading" @click="triggerUpload">{{ t('admin.v2.navConfig.iconUpload') }}</el-button>
            <span class="v2-nav-config__hint">{{ t('admin.v2.navConfig.iconUploadHint') }}</span>
          </div>
          <div v-if="library.items.length" class="v2-nav-config__icon-grid">
            <div v-for="lib in library.items" :key="lib.id" class="v2-nav-config__icon-cell"
                 :class="{ 'v2-nav-config__icon-cell--selected': selectedLibraryId === lib.id }"
                 @click="pickLibrary(lib.id)">
              <div class="v2-nav-config__icon-cell-icon"
                   :style="libraryPreview(lib.id) ? { backgroundImage: `url(${libraryPreview(lib.id)})` } : {}"></div>
            </div>
          </div>
          <el-empty v-else-if="!library.loading && !uploading" :description="t('admin.v2.navConfig.iconLibraryEmpty')" />
          <div v-if="library.hasMore" class="v2-nav-config__lib-more">
            <el-button size="small" :loading="library.loading" @click="fetchLibraryPage(library.nextCursor)">
              {{ t('admin.v2.navConfig.iconLibraryMore') }}
            </el-button>
          </div>
        </el-tab-pane>
      </el-tabs>
    </el-dialog>

    <el-dialog v-model="presetPicker.open" :title="t('admin.v2.navConfig.presetPickerTitle')" width="720px" @closed="presetFocus.restore()">
      <p class="v2-nav-config__hint">{{ t('admin.v2.navConfig.presetPickerHint') }}</p>
      <div class="v2-nav-config__preset-grid">
        <div v-for="p in NAV_ITEM_PRESETS" :key="p.key"
             class="v2-nav-config__preset"
             :class="{ 'v2-nav-config__preset--taken': presetTakenKeys.includes(p.key) }"
             :data-preset="p.key"
             role="button"
             :tabindex="presetTakenKeys.includes(p.key) ? -1 : 0"
             :aria-disabled="presetTakenKeys.includes(p.key)"
             @click="addPresetSlot(p.key)"
             @keydown.enter.prevent="addPresetSlot(p.key)"
             @keydown.space.prevent="addPresetSlot(p.key)">
          <div class="v2-nav-config__preset-icon" :style="{ backgroundImage: builtinIconDataUri(p.icon, '#000000') }" />
          <div class="v2-nav-config__preset-text">
            <strong>{{ p.label || t('admin.v2.navConfig.presetNoLabel') }}</strong>
            <span class="v2-nav-config__hint">{{ p.key }} · {{ p.note }}</span>
          </div>
          <el-tag v-if="presetTakenKeys.includes(p.key)" size="small" type="info">
            {{ t('admin.v2.navConfig.presetTaken') }}
          </el-tag>
        </div>
      </div>
      <template #footer>
        <el-button @click="presetPicker.open = false">{{ t('admin.v2.navConfig.cancel') }}</el-button>
        <el-button type="primary" plain @click="addCustomFromPicker">{{ t('admin.v2.navConfig.presetCustom') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V107 底部导航管控页。
 *
 * 服务端事实：GET/PUT /api/v2/admin/nav-config（乐观锁 expectedVersion + 理由必填 + 全量替换）；
 * 约束与 NavConfigService.validateAndNormalize 同口径：槽位 1~5、key 正则、path 正则、
 * 颜色 #RRGGBB、iconSize 20~96、height 80~220、内置图标白名单或 media:<uuid>。
 * 客户端提交前做同构预检（服务端仍会 400，这里先拦下来给运营看）。
 *
 * 图标：内置库（BUILTIN_NAV_ICONS，与小程序两端共享同一套官方 path）或本租户已过审媒体
 * （listAdminMedia + getAdminMediaDownloadUrl 短时签名预览；上传走 createMedia→MinIO PUT→complete，
 * 过审后进库）。存储只写 media:<uuid>，不落短时效 URL。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  completeMediaUpload,
  createMedia,
  getAdminMediaDownloadUrl,
  getNavConfig,
  listAdminMedia,
  updateNavConfig,
  type AdminNavConfig,
  type AdminNavConfigUpdateRequest,
} from '../../api/admin'
import { formatRfc3339 } from '../shared/format'
import { useDialogFocusReturn } from '../../shared/dialog-focus'
import { BUILTIN_NAV_ICONS, builtinIconDataUri } from './nav-icons'
import { NAV_PAGE_REGISTRY } from './page-registry'
import { NAV_ITEM_PRESETS, findNavItemPreset } from './nav-presets'
import { Plus } from '@element-plus/icons-vue'

const { t } = useI18n()

const KEY_RE = /^[A-Za-z0-9_-]{1,32}$/
const PATH_RE = /^\/[A-Za-z0-9_\-/]+$/
const HEX_RE = /^#[0-9a-fA-F]{6}$/
// 与服务端/共享层同一 UUID 形态（预检只认 media:<uuid>；写回时服务端仍会兜底校验）
const MEDIA_RE = /^media:[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$/

interface DraftItem {
  key: string
  label: string
  icon: string
  selectedIcon: string | null
  useSameSelectedIcon: boolean
  iconSize: number
  color: string
  selectedColor: string
  // 槽位色是否显式指定（服务端语义：非 null = 显式；null = 继承全局）。
  // 非显式槽位的颜色跟随全局——改全局色实时透传、保存时不下发；显式固化的照发照存。
  colorExplicit: boolean
  selectedColorExplicit: boolean
  path: string
  raised: boolean
  badge: '' | 'unread'
}

interface DraftForm {
  items: DraftItem[]
  backgroundColor: string
  color: string
  selectedColor: string
  height: number
  borderStyle: 'black' | 'white' | 'none'
  /** 上边框粗细（rpx）：0=无边框 */
  borderWidth: number
  /** 上边框颜色 #RRGGBB；''=按 borderStyle 预设 */
  borderColor: string
  borderLineStyle: 'solid' | 'dashed' | 'dotted'
}

function toDraftItem(item: AdminNavConfig['items'][number], cfg: AdminNavConfig): DraftItem {
  return {
    key: item.key,
    label: item.label ?? '',
    icon: item.icon,
    selectedIcon: item.selectedIcon ?? null,
    useSameSelectedIcon: item.selectedIcon === null || item.selectedIcon === undefined,
    iconSize: item.iconSize ?? 52,
    color: item.color ?? cfg.color,
    selectedColor: item.selectedColor ?? cfg.selectedColor,
    colorExplicit: item.color !== null && item.color !== undefined,
    selectedColorExplicit: item.selectedColor !== null && item.selectedColor !== undefined,
    path: item.path,
    raised: item.raised === true,
    badge: item.badge === 'unread' ? 'unread' : '',
  }
}

/** 槽位实际生效色：显式固化值优先；否则跟随当前全局色（改全局实时透传）。 */
function effectiveColor(item: DraftItem, selected: boolean): string {
  const explicit = selected ? item.selectedColorExplicit : item.colorExplicit
  const value = selected ? item.selectedColor : item.color
  if (explicit && value) return value
  const global = selected ? (form.value?.selectedColor ?? '#000000') : (form.value?.color ?? '#000000')
  return global
}

const loading = ref(false)
const saving = ref(false)
const version = ref(0)
const loaded = ref<AdminNavConfig | null>(null)
/** 加载失败原因（可见错误块用；空串 = 无错误）。失败时 form 保持 null，绝不塞默认值——
 *  那样会让运营在「一份并不存在的配置」上编辑并保存，直接覆盖线上底栏。 */
const loadError = ref('')
const form = ref<DraftForm | null>(null)
const reason = ref('')
const snapshotJson = ref('')
const previewActive = ref('')
// 深色预览：模拟「页面环境」深色（只影响 screen 区；底栏如实显示运营配置色——与线上语义一致）
const previewDark = ref(false)
const previewTitle = computed(() => {
  const item = form.value?.items.find((it) => it.key === previewActive.value)
  if (!item) return '…'
  return item.label || NAV_PAGE_REGISTRY.find((p) => p.path === item.path)?.label || item.key
})

const dirty = computed(() => form.value !== null && form.value !== undefined && snapshotJson.value !== '' && JSON.stringify(pruneDraft(form.value)) !== snapshotJson.value)

const pageGroups = computed(() => [...new Set(NAV_PAGE_REGISTRY.map((p) => p.group))])

function pruneDraft(f: DraftForm): DraftForm {
  return {
    ...f,
    items: f.items.map((it) => ({ ...it })),
  }
}

function keyError(item: DraftItem): string {
  if (!item.key || !KEY_RE.test(item.key)) return t('admin.v2.navConfig.invalidKey')
  const dup = form.value?.items.find((other) => other !== item && other.key === item.key)
  return dup ? t('admin.v2.navConfig.duplicateKey') : ''
}

function pathError(item: DraftItem): string {
  if (!PATH_RE.test(item.path)) return t('admin.v2.navConfig.invalidPath')
  return ''
}

function colorError(color: string | undefined): boolean {
  return color !== null && color !== undefined && color !== '' && !HEX_RE.test(color)
}

function slotError(index: number): boolean {
  const item = form.value?.items[index]
  if (!item) return false
  return Boolean(keyError(item)) || Boolean(pathError(item)) || colorError(item.color) || colorError(item.selectedColor)
}

const summaryError = computed(() => {
  if (!form.value) return ''
  if (form.value.items.length < 1) return t('admin.v2.navConfig.minSlots')
  for (const item of form.value.items) {
    // label 可空（Threads 式无字发布键，服务端口径：≤8 字可空）
    if (keyError(item)) return keyError(item)
    if (pathError(item)) return pathError(item)
    if (colorError(item.color) || colorError(item.selectedColor)) return t('admin.v2.navConfig.invalidColor')
  }
  if (form.value.borderColor && !HEX_RE.test(form.value.borderColor)) return t('admin.v2.navConfig.invalidBorderColor')
  return ''
})

const _canSave = computed(() => form.value !== null && form.value !== undefined && dirty.value && summaryError.value === '' && reason.value.trim().length >= 2)

async function load(): Promise<void> {
  loading.value = true
  loadError.value = ''
  try {
    const cfg = await getNavConfig()
    applyConfig(cfg)
  } catch (error) {
    const rec = error as { httpStatus?: number; code?: string; message?: string }
    loadError.value = rec.httpStatus
      ? `HTTP ${rec.httpStatus}${rec.code ? ' · ' + rec.code : ''}`
      : (rec.code || rec.message || 'network error')
    ElMessage.error(t('admin.v2.navConfig.loadFailed'))
  } finally {
    loading.value = false
  }
}

function applyConfig(cfg: AdminNavConfig): void {
  loaded.value = cfg
  version.value = cfg.version
  form.value = {
    items: (cfg.items ?? []).map((item) => toDraftItem(item, cfg)),
    backgroundColor: cfg.backgroundColor,
    color: cfg.color,
    selectedColor: cfg.selectedColor,
    height: cfg.height,
    borderStyle: cfg.borderStyle === 'white' || cfg.borderStyle === 'none' ? cfg.borderStyle : 'black',
    borderWidth: typeof cfg.borderWidth === 'number' ? Math.min(16, Math.max(0, cfg.borderWidth)) : 1,
    borderColor: typeof cfg.borderColor === 'string' && HEX_RE.test(cfg.borderColor) ? cfg.borderColor : '',
    borderLineStyle: cfg.borderLineStyle === 'dashed' || cfg.borderLineStyle === 'dotted' ? cfg.borderLineStyle : 'solid',
  }
  snapshotJson.value = JSON.stringify(pruneDraft(form.value))
  reason.value = ''
  previewActive.value = form.value.items[0]?.key ?? ''
  resolveMediaRefs()
}

/** 服务端 DEFAULT_CONFIG 同构的默认五槽草稿（同序同路径同样式）。 */
function defaultDraftForm(): DraftForm {
  const item = (key: string, label: string, icon: string, path: string, raised = false, badge: '' | 'unread' = ''): DraftItem => ({
    key, label, icon, selectedIcon: null, useSameSelectedIcon: true, iconSize: 52,
    color: '#000000', selectedColor: '#000000',
    colorExplicit: false, selectedColorExplicit: false,
    path, raised, badge,
  })
  return {
    items: [
      item('home', '首页', 'home', '/v2/pages/feed/index'), // bug4-ignore: 导航项数据默认值（小程序内容，不是后台 UI 文案）
      item('dm', '消息', 'dm', '/v2/pages/dm-list/index'), // bug4-ignore: 导航项数据默认值（小程序内容，不是后台 UI 文案）
      item('create', '', 'create', '/v2/pages/publish/index', true),
      item('notifications', '通知', 'notifications', '/v2/pages-trade/notifications/index', false, 'unread'), // bug4-ignore: 导航项数据默认值（小程序内容，不是后台 UI 文案）
      item('profile', '我的', 'profile', '/v2/pages/profile/index'), // bug4-ignore: 导航项数据默认值（小程序内容，不是后台 UI 文案）
    ],
    backgroundColor: '#ffffff',
    color: '#000000',
    selectedColor: '#000000',
    height: 120,
    borderStyle: 'black',
    borderWidth: 1,
    borderColor: '',
    borderLineStyle: 'solid',
  }
}

/** 恢复默认：本地重置为默认草稿（保存后客户端生效），不直接写库。 */
async function resetDefaults(): Promise<void> {
  if (!form.value) return
  try {
    await ElMessageBox.confirm(t('admin.v2.navConfig.resetConfirm'), t('admin.v2.navConfig.resetTitle'), { type: 'warning' })
  } catch {
    return
  }
  form.value = defaultDraftForm()
  previewActive.value = form.value.items[0]?.key ?? ''
  ElMessage.info(t('admin.v2.navConfig.resetDone'))
}

function moveSlot(index: number, delta: number): void {
  const items = form.value?.items
  if (!items) return
  const target = index + delta
  if (target < 0 || target >= items.length) return
  const [moved] = items.splice(index, 1)
  items.splice(target, 0, moved)
}

function addSlot(): void {
  const items = form.value?.items
  if (!items || items.length >= 5) return
  const index = items.length + 1
  items.push({
    key: `slot-${index}`,
    label: '',
    icon: 'home',
    selectedIcon: null,
    useSameSelectedIcon: true,
    iconSize: 52,
    // 新槽位默认继承全局色（非显式）：改全局色会跟着变；用户点选颜色后固化为显式
    color: form.value?.color ?? '#000000',
    selectedColor: form.value?.selectedColor ?? '#000000',
    colorExplicit: false,
    selectedColorExplicit: false,
    path: '/v2/pages/feed/index',
    raised: false,
    badge: '',
  })
}

/** 预设对话框状态 */
const presetPicker = reactive({ open: false })

/** 当前草稿里已占用的预设键（用于在对话框里标「已添加」并禁止重复加）。 */
const presetTakenKeys = computed(() => (form.value?.items ?? []).map((it) => it.key))

const presetFocus = useDialogFocusReturn()
const iconFocus = useDialogFocusReturn()

function openPresetPicker(): void {
  presetFocus.remember()
  if (!form.value || form.value.items.length >= 5) return
  presetPicker.open = true
}

/** 按预设加一个槽位：key/名称/图标/路径/凸起/角标一次到位，不需要运营自己编 key。 */
function addPresetSlot(presetKey: string): void {
  const items = form.value?.items
  const preset = findNavItemPreset(presetKey)
  if (!items || !preset) return
  if (items.some((it) => it.key === preset.key)) {
    ElMessage.warning(t('admin.v2.navConfig.presetTaken'))
    return
  }
  if (items.length >= 5) return
  items.push({
    key: preset.key,
    label: preset.label,
    icon: preset.icon,
    selectedIcon: null,
    useSameSelectedIcon: true,
    iconSize: 52,
    color: form.value?.color ?? '#000000',
    selectedColor: form.value?.selectedColor ?? '#000000',
    colorExplicit: false,
    selectedColorExplicit: false,
    path: preset.path,
    raised: preset.raised === true,
    badge: preset.badge === 'unread' ? 'unread' : '',
  })
  presetPicker.open = false
  previewActive.value = preset.key
}

function addCustomFromPicker(): void {
  presetPicker.open = false
  addSlot()
}

/** 槽位内切换「唯一键」：选中预设键时把名称/图标/路径/凸起/角标一起补齐（自定义键则只改 key）。 */
function applyPresetByKey(index: number, value: string | number | boolean): void {
  const item = form.value?.items[index]
  if (!item) return
  const key = String(value ?? '')
  const preset = findNavItemPreset(key)
  // 自定义键：只落 key（el-select 的 v-model 通常已写入，这里保证 handler 直调也不丢）
  if (!preset) {
    item.key = key
    return
  }
  item.key = preset.key
  item.label = preset.label
  item.icon = preset.icon
  item.selectedIcon = null
  item.useSameSelectedIcon = true
  item.path = preset.path
  item.raised = preset.raised === true
  item.badge = preset.badge === 'unread' ? 'unread' : ''
}

function markColorExplicit(index: number, which: 'color' | 'selectedColor'): void {
  const item = form.value?.items[index]
  if (!item) return
  if (which === 'color') item.colorExplicit = true
  else item.selectedColorExplicit = true
}

async function removeSlot(index: number): Promise<void> {
  const items = form.value?.items
  if (!items) return
  try {
    await ElMessageBox.confirm(t('admin.v2.navConfig.removeConfirmBody'), t('admin.v2.navConfig.removeConfirmTitle'), {
      type: 'warning',
      confirmButtonText: t('admin.v2.navConfig.removeSlot'),
      cancelButtonText: t('admin.v2.navConfig.cancel'),
    })
  } catch {
    return
  }
  items.splice(index, 1)
}

// ---------- 图标选择器 ----------
const iconPicker = reactive({
  open: false,
  tab: 'builtin' as 'builtin' | 'library',
  slotIndex: 0,
  which: 'icon' as 'icon' | 'selectedIcon',
})
const uploadInput = ref<HTMLInputElement | null>(null)
const uploading = ref(false)
const selectedLibraryId = ref('')
const library = reactive({ items: [] as Array<{ id: string; mimeType: string }>, nextCursor: '', hasMore: false, loading: false })
const mediaUrls = ref<Record<string, string>>({})
const mediaPromises = new Map<string, Promise<void>>()

function openPicker(index: number, which: 'icon' | 'selectedIcon'): void {
  iconFocus.remember()
  iconPicker.slotIndex = index
  iconPicker.which = which
  iconPicker.tab = 'builtin'
  iconPicker.open = true
  selectedLibraryId.value = ''
  if (library.items.length === 0) void fetchLibraryPage('')
}

function pickerTint(): string {
  const item = form.value?.items[iconPicker.slotIndex]
  if (!item) return '#000000'
  return effectiveColor(item, iconPicker.which === 'selectedIcon')
}

function pickBuiltin(key: string): void {
  applyPick(key)
  iconPicker.open = false
}

function pickLibrary(id: string): void {
  applyPick(`media:${id}`)
  iconPicker.open = false
}

function applyPick(value: string): void {
  const item = form.value?.items[iconPicker.slotIndex]
  if (!item) return
  if (iconPicker.which === 'icon') item.icon = value
  else {
    item.selectedIcon = value
    item.useSameSelectedIcon = false
  }
}

function triggerUpload(): void {
  uploadInput.value?.click()
}

// ---------- 媒体库：已过审素材列表 + 短时签名预览 ----------
function mediaIdOf(ref: string): string {
  return ref.replace(/^media:/, '')
}

function fetchLibraryPage(cursor: string): void {
  if (library.loading) return
  library.loading = true
  listAdminMedia(cursor ? { cursor, limit: 30 } : { limit: 30 })
    .then((page) => {
      const items = (page.items ?? []).filter((m) => m.mimeType.startsWith('image/')).map((m) => ({ id: String(m.id), mimeType: String(m.mimeType) }))
      library.items = cursor ? [...library.items, ...items] : items
      library.nextCursor = page.nextCursor ?? ''
      library.hasMore = page.hasMore === true
      for (const item of items) void ensureMediaUrl(item.id)
    })
    .catch(() => {
      ElMessage.error(t('admin.v2.navConfig.loadFailed'))
    })
    .finally(() => {
      library.loading = false
    })
}

function ensureMediaUrl(id: string): Promise<void> {
  if (mediaUrls.value[id]) return Promise.resolve()
  const pending = mediaPromises.get(id)
  if (pending) return pending
  const p = getAdminMediaDownloadUrl(id)
    .then((res) => {
      if (res.url) mediaUrls.value = { ...mediaUrls.value, [id]: res.url }
    })
    .catch(() => undefined)
    .finally(() => mediaPromises.delete(id))
  mediaPromises.set(id, p)
  return p
}

function libraryPreview(id: string): string {
  return mediaUrls.value[id] ?? ''
}

/** 表单里所有 media:<uuid> 引用统一换签（不落 storage，只供预览）。 */
async function resolveMediaRefs(): Promise<void> {
  const ids = new Set<string>()
  for (const item of form.value?.items ?? []) {
    if (MEDIA_RE.test(item.icon)) ids.add(mediaIdOf(item.icon))
    if (item.selectedIcon && MEDIA_RE.test(item.selectedIcon)) ids.add(mediaIdOf(item.selectedIcon))
  }
  await Promise.all([...ids].map((id) => ensureMediaUrl(id)))
}

/** 槽位小预览：选中/未选中各用一张图；内置键按生效色渲染（显式固化色或全局继承色）。 */
function iconBg(item: DraftItem, selected: boolean): string {
  const ref = selected && !item.useSameSelectedIcon && item.selectedIcon ? item.selectedIcon : item.icon
  if (BUILTIN_NAV_ICONS.some((i) => i.key === ref)) {
    const color = effectiveColor(item, selected)
    return `background-image:${builtinIconDataUri(ref, color)};background-size:100% 100%;`
  }
  if (MEDIA_RE.test(ref)) {
    const url = mediaUrls.value[mediaIdOf(ref)]
    return url ? `background-image:url(${url});background-size:contain;` : 'background-color:#000000;'
  }
  if (/^https?:\/\//.test(ref)) return `background-image:url(${ref});background-size:contain;`
  return 'background-color:#000000;'
}

// ---------- 实时预览（手机壳）----------
function barStyle(): string {
  const f = form.value
  const h = f?.height ?? 120
  const bg = f?.backgroundColor ?? '#ffffff'
  const width = f?.borderWidth ?? 1
  const line = f?.borderLineStyle ?? 'solid'
  const color = f?.borderColor || (f?.borderStyle === 'white' ? '#ffffff' : '#000000')
  const borderTop = !f || f.borderStyle === 'none' || width <= 0
    ? '0px solid transparent'
    : `${Math.max(1, width / 2)}px ${line} ${color}`
  return `height:${Math.round(h * 0.5)}px;background:${bg};border-top:${borderTop};`
}

function barIconStyle(item: DraftItem): string {
  const on = previewActive.value === item.key
  const px = Math.max(10, Math.round((item.iconSize ?? 52) * 0.5))
  const bg = iconBg(item, on)
  return `width:${px}px;height:${px}px;${bg}`
}

function barLabelColor(item: DraftItem): string {
  const on = previewActive.value === item.key
  return effectiveColor(item, on)
}

// ---------- 保存 ----------
function buildPayload(): AdminNavConfigUpdateRequest {
  const f = form.value
  if (!f) throw new Error('form not ready')
  return {
    expectedVersion: version.value,
    reason: reason.value.trim(),
    items: f.items.map((it) => ({
      key: it.key.trim(),
      label: it.label.trim(),
      icon: it.icon,
      ...(it.useSameSelectedIcon || !it.selectedIcon ? {} : { selectedIcon: it.selectedIcon }),
      iconSize: it.iconSize,
      // 显式固化的槽位色照发（服务端存原值，不再随全局变）；非显式（继承）不下发 →
      // 服务端落 null → 后续改全局色可整链透传
      ...(it.colorExplicit ? { color: it.color } : {}),
      ...(it.selectedColorExplicit ? { selectedColor: it.selectedColor } : {}),
      path: it.path,
      ...(it.raised ? { raised: true } : {}),
      ...(it.badge ? { badge: it.badge } : {}),
    })),
    backgroundColor: f.backgroundColor,
    color: f.color,
    selectedColor: f.selectedColor,
    height: f.height,
    borderStyle: f.borderStyle,
    borderWidth: f.borderWidth,
    ...(f.borderColor ? { borderColor: f.borderColor } : {}),
    borderLineStyle: f.borderLineStyle,
  }
}

async function save(): Promise<void> {
  if (!form.value) return
  if (reason.value.trim().length < 2) {
    ElMessage.warning(t('admin.v2.navConfig.reasonRequired'))
    return
  }
  if (summaryError.value) {
    ElMessage.warning(summaryError.value)
    return
  }
  if (!dirty.value) {
    ElMessage.warning(t('admin.v2.navConfig.dirty'))
    return
  }
  saving.value = true
  try {
    const cfg = await updateNavConfig(buildPayload())
    applyConfig(cfg)
    ElMessage.success(t('admin.v2.navConfig.saved'))
  } catch (error) {
    const record = error as { httpStatus?: number; code?: string }
    if (record.httpStatus === 409) {
      ElMessage.warning(t('admin.v2.navConfig.conflict'))
      await load()
    } else {
      ElMessage.error(t('admin.v2.navConfig.saveFailed'))
    }
  } finally {
    saving.value = false
  }
}

// ---------- 上传：createMedia → MinIO 直传 PUT → complete；过审后进素材库 ----------
async function onUploadFileChange(event: Event): Promise<void> {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  if (!file) return
  uploading.value = true
  try {
    const buffer = await (file.arrayBuffer
      ? file.arrayBuffer.call(file)
      : new Promise<ArrayBuffer>((resolve, reject) => {
        const reader = new FileReader()
        reader.onload = () => resolve(reader.result as ArrayBuffer)
        reader.onerror = () => reject(new Error('file read failed'))
        reader.readAsArrayBuffer(file)
      }))
    const digest = await crypto.subtle.digest('SHA-256', buffer)
    const sha256Hex = Array.from(new Uint8Array(digest)).map((b) => b.toString(16).padStart(2, '0')).join('')
    const media = await createMedia({
      fileName: file.name,
      mimeType: file.type || 'application/octet-stream',
      sizeBytes: file.size,
      checksumSha256: sha256Hex,
      purpose: 'CONTENT_IMAGE',
    })
    if (!media.uploadUrl) throw new Error('no upload url')
    const put = await fetch(media.uploadUrl, { method: 'PUT', body: file })
    if (!put.ok) throw new Error(`PUT ${put.status}`)
    const completed = await completeMediaUpload(media.id)
    // 过审素材立即可选；未过审的走审核流，入库后自动出现在「我的图标库」
    ElMessage.success(completed.state === 'AVAILABLE' && completed.moderationVerdict === 'PASS'
      ? t('admin.v2.navConfig.iconUploadedReady')
      : t('admin.v2.navConfig.iconUploaded'))
    library.items = []
    library.nextCursor = ''
    library.hasMore = false
    await fetchLibraryPage('')
  } catch {
    ElMessage.error(t('admin.v2.navConfig.iconUploadFailed'))
  } finally {
    uploading.value = false
    input.value = ''
  }
}

onMounted(() => {
  void load()
})
</script>

<style scoped>
.v2-nav-config__bar {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.v2-nav-config__title {
  font-weight: 600;
  font-size: 15px;
}
.v2-nav-config__dirty {
  color: var(--feige-warning-text);
  font-size: 12px;
}
.v2-nav-config__meta {
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-nav-config__note {
  margin-bottom: 12px;
}
.v2-nav-config__layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 340px;
  gap: 16px;
}
@media (max-width: 1100px) {
  .v2-nav-config__layout {
    grid-template-columns: 1fr;
  }
}
.v2-nav-config__group {
  font-size: 14px;
  margin: 12px 0 10px;
  color: var(--feige-text-primary);
  border-left: 3px solid var(--feige-primary);
  padding-left: 8px;
}
.v2-nav-config__form {
  max-width: 640px;
}
.v2-nav-config__row {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.v2-nav-config__slider {
  width: 240px;
}
.v2-nav-config__hint {
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-nav-config__swatch {
  display: inline-block;
  width: 18px;
  height: 18px;
  margin-left: 8px;
  border: 1px solid var(--feige-border-color);
  border-radius: 4px;
}
.v2-nav-config__err {
  color: var(--feige-danger);
  font-size: 12px;
  margin-left: 8px;
}
.v2-nav-config__err--summary {
  margin: 10px 0 0;
  display: block;
}
.v2-nav-config__slots {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(340px, 1fr));
  gap: 12px;
}
.v2-nav-config__slot {
  border: 1px solid var(--feige-border-color-strong);
}
.v2-nav-config__slot--error {
  border-color: var(--feige-danger);
}
.v2-nav-config__slot-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
}
.v2-nav-config__slot-index {
  width: 22px;
  height: 22px;
  border-radius: 50%;
  background: var(--feige-primary);
  color: var(--feige-text-inverse);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 12px;
}
.v2-nav-config__slot-title {
  font-weight: 600;
  flex: 1;
}
.v2-nav-config__slot-form :deep(.el-form-item) {
  margin-bottom: 12px;
}
.v2-nav-config__icon-preview {
  width: 34px;
  height: 34px;
  border-radius: 6px;
  background-color: var(--el-fill-color-light);
  background-repeat: no-repeat;
  background-position: center;
}
.v2-nav-config__path {
  width: 320px;
  max-width: 100%;
}
.v2-nav-config__foot {
  max-width: 640px;
  margin-top: 8px;
}
.v2-nav-config__preview {
  position: sticky;
  top: 12px;
  align-self: start;
}
.v2-nav-config__preview-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.v2-nav-config__preview-mode {
  font-size: 12px;
  color: var(--feige-text-secondary);
}
.v2-nav-config__preview-switch {
  flex: none;
  --el-switch-on-color: var(--feige-primary);
  --el-switch-off-color: var(--feige-primary-lighter);
}
.v2-nav-config__phone {
  width: 260px;
  margin: 0 auto;
  border-radius: 24px;
  border: 6px solid var(--feige-border-color);
  background: var(--feige-surface);
  overflow: hidden;
  box-shadow: none;
}
/* 深色预览：只模拟「页面环境」深色（screen 区），底栏如实呈现运营配置色/边框——与线上深浅主题语义一致 */
.v2-nav-config__phone--dark {
  background: var(--feige-surface);
}
.v2-nav-config__phone--dark .v2-nav-config__screen {
  background:
    radial-gradient(120% 82% at 50% 0%, #1d3a63 0%, rgba(13, 27, 48, 0) 62%),
    linear-gradient(180deg, #10203a 0%, #0b1424 55%, #091320 100%);
  color: #e8f1ff;
}
.v2-nav-config__screen {
  height: 320px;
  display: flex;
  align-items: center;
  justify-content: center;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-nav-config__bar {
  display: flex;
  align-items: stretch;
  border-top: 1px solid #000000;
  padding: 4px 8px;
}
.v2-nav-config__bar-item {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 2px;
  position: relative;
  min-width: 0;
  cursor: pointer;
}
.v2-nav-config__bar-item--raised {
  background: #ffffff;
  border-radius: 14px;
  margin-top: -4px;
  box-shadow: none;
}
.v2-nav-config__bar-icon {
  background-repeat: no-repeat;
  background-position: center;
}
.v2-nav-config__bar-label {
  font-size: 10px;
  line-height: 1.2;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  max-width: 100%;
}
.v2-nav-config__bar-dot {
  position: absolute;
  top: 2px;
  right: calc(50% - 14px);
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--feige-danger);
}
.v2-nav-config__hidden {
  display: none;
}
.v2-nav-config__lib-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}
.v2-nav-config__icon-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(64px, 1fr));
  gap: 8px;
  max-height: 320px;
  overflow: auto;
}
.v2-nav-config__icon-cell {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
  padding: 8px 4px;
  border-radius: 8px;
  cursor: pointer;
  border: 1px solid transparent;
  font-size: 12px;
  color: var(--feige-text-regular);
}
.v2-nav-config__icon-cell:hover {
  background: var(--el-fill-color-light);
}
.v2-nav-config__icon-cell--selected {
  border-color: var(--feige-primary-text);
  background: var(--feige-primary-10);
}
.v2-nav-config__icon-cell-icon {
  width: 40px;
  height: 40px;
  background-repeat: no-repeat;
  background-position: center;
  background-size: contain;
}
.v2-nav-config__loadfail {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 10px;
  padding: 20px 18px;
  border: 1px dashed var(--feige-danger);
  border-radius: 10px;
  background: var(--feige-danger-bg, #fdecea);
  margin-bottom: 14px;
}
.v2-nav-config__loadfail-text strong {
  font-size: 14px;
  color: var(--feige-danger-text);
}
.v2-nav-config__loadfail-text p {
  margin: 6px 0 0;
}
.v2-nav-config__keyrow {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.v2-nav-config__key {
  width: 220px;
}
.v2-nav-config__keyhint {
  display: block;
  margin-top: 4px;
  /* 槽位列只有 ~220px：折行会变成「…/跳转页」半截第二行，单行省略 + title 看全文更整齐 */
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.v2-nav-config__slot-title {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.v2-nav-config__addrow {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.v2-nav-config__preset-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(200px, 1fr));
  gap: 10px;
  max-height: 420px;
  overflow: auto;
  margin-top: 10px;
}
.v2-nav-config__preset {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border: 1px solid var(--feige-border-color-strong);
  border-radius: 10px;
  cursor: pointer;
  transition: none;
}
.v2-nav-config__preset:hover {
  border-color: var(--feige-primary-text);
  background: var(--feige-primary-5);
}
/* 卡片是 div 充当按钮：键盘走到这里必须有可见焦点环，否则 Tab 一次就找不到自己在哪 */
.v2-nav-config__preset:focus-visible {
  border-color: var(--feige-primary-text);
  background: var(--feige-primary-5);
  outline: 2px solid var(--feige-primary-text);
  outline-offset: 2px;
}
.v2-nav-config__preset--taken:focus-visible {
  outline: none;
}
.v2-nav-config__preset--taken {
  border-style: dashed;
  cursor: not-allowed;
}
.v2-nav-config__preset-icon {
  width: 26px;
  height: 26px;
  flex: 0 0 26px;
  background-repeat: no-repeat;
  background-position: center;
  background-size: 100% 100%;
}
.v2-nav-config__preset-text {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  flex: 1;
}
.v2-nav-config__preset-text strong {
  font-size: 13px;
  color: var(--feige-text-primary);
}
.v2-nav-config__lib-more {
  text-align: center;
  margin-top: 8px;
}
</style>
