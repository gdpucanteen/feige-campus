<template>
  <div class="v2-page-skin">
    <el-card>
      <template #header>
        <div class="v2-page-skin__bar">
          <span class="v2-page-skin__title">{{ t('admin.v2.pageSkin.title') }}</span>
          <el-tag size="small">{{ t('admin.v2.pageSkin.version') }} {{ version }}</el-tag>
          <span v-if="dirty" class="v2-page-skin__dirty">{{ t('admin.v2.pageSkin.dirty') }}</span>
          <span v-if="catalog?.updatedAt" class="v2-page-skin__meta">
            {{ t('admin.v2.pageSkin.lastSaved') }}: {{ catalog.updatedBy || '-' }} · {{ formatRfc3339(catalog.updatedAt) }}
          </span>
          <span class="v2-page-skin__spacer" />
          <el-input v-model="reason" maxlength="200" show-word-limit class="v2-page-skin__reason"
                    :placeholder="t('admin.v2.pageSkin.reasonPlaceholder')" />
          <el-button :disabled="loading" @click="load">{{ t('admin.v2.pageSkin.refresh') }}</el-button>
          <el-button type="primary" :loading="saving" :disabled="loading || saving || loadError !== ''" @click="save">
            {{ saving ? t('admin.v2.pageSkin.saving') : t('admin.v2.pageSkin.save') }}
          </el-button>
        </div>
      </template>

      <el-alert type="info" :closable="false" class="v2-page-skin__note"
                :title="t('admin.v2.pageSkin.note')" />

      <!-- 初次加载失败 fail-visible（与 nav-config 同款思路）：不再让空目录上的表单
           照常可编辑、保存时谎报"没有需要保存的改动"。失败原因 + 重试入口就地给出。 -->
      <div v-if="loadError" class="v2-page-skin__load-error" data-test="page-skin-load-error">
        <el-alert type="error" :closable="false" show-icon class="v2-page-skin__note">
          {{ loadError }}
        </el-alert>
        <el-button :loading="loading" data-test="page-skin-reload" @click="load">
          {{ t('admin.v2.common.retry') }}
        </el-button>
      </div>

      <div class="v2-page-skin__layout">
        <aside class="v2-page-skin__pages">
          <el-input v-model="pageSearch" clearable size="small"
                    :placeholder="t('admin.v2.pageSkin.searchPage')" />
          <el-tabs v-model="activeGroup" class="v2-page-skin__tabs">
            <el-tab-pane v-for="group in SKIN_PAGE_GROUPS" :key="group" :label="group" :name="group">
              <div class="v2-page-skin__page-list">
                <button v-for="page in pagesInGroup(group)" :key="page.key" type="button"
                        class="v2-page-skin__page" :class="{ 'v2-page-skin__page--active': page.key === selectedKey }"
                        @click="selectPage(page.key)">
                  <span class="v2-page-skin__page-label">{{ page.label }}</span>
                  <span class="v2-page-skin__page-key">{{ page.key }}</span>
                  <span v-if="overrideCountOf(page.key)" class="v2-page-skin__page-dot">
                    {{ overrideCountOf(page.key) }}
                  </span>
                </button>
              </div>
            </el-tab-pane>
          </el-tabs>
        </aside>

        <section class="v2-page-skin__editor">
          <div class="v2-page-skin__editor-head">
            <div>
              <h3 class="v2-page-skin__page-title">{{ pageLabel(selectedKey) }}</h3>
              <div class="v2-page-skin__page-sub">
                <code>{{ selectedKey }}</code>
                <span>· {{ selectedPage?.route }}</span>
                <span v-if="selectedPage?.lowcode" class="v2-page-skin__lowcode">
                  {{ t('admin.v2.pageSkin.lowcodeHint') }}
                </span>
              </div>
            </div>
            <div class="v2-page-skin__editor-actions">
              <el-dropdown trigger="click" @command="copyFrom">
                <el-button size="small" :disabled="loadError !== ''">{{ t('admin.v2.pageSkin.copyFrom') }}</el-button>
                <template #dropdown>
                  <el-dropdown-menu>
                    <el-dropdown-item v-for="page in configuredOtherPages" :key="page.key" :command="page.key">
                      {{ page.label }}（{{ overrideCountOf(page.key) }}）
                    </el-dropdown-item>
                    <el-dropdown-item v-if="!configuredOtherPages.length" disabled>
                      {{ t('admin.v2.pageSkin.copyEmpty') }}
                    </el-dropdown-item>
                  </el-dropdown-menu>
                </template>
              </el-dropdown>
              <el-button size="small" :disabled="!hasOverrides || loadError !== ''" @click="resetPage">
                {{ t('admin.v2.pageSkin.resetPage') }}
              </el-button>
            </div>
          </div>

          <div v-for="group in SKIN_TOKEN_GROUPS" :key="group.title" class="v2-page-skin__group">
            <div class="v2-page-skin__group-head">
              <h4>{{ group.title }}</h4>
              <span>{{ group.hint }}</span>
            </div>
            <div class="v2-page-skin__tokens">
              <div v-for="token in group.tokens" :key="token.key" class="v2-page-skin__token"
                   :class="{ 'v2-page-skin__token--set': isOverridden(token.key) }">
                <div class="v2-page-skin__token-label">
                  <span>{{ token.label }}</span>
                  <code>{{ token.key }}</code>
                </div>

                <div v-if="token.kind === 'color'" class="v2-page-skin__token-control">
                  <div class="v2-page-skin__mono">
                    <button
                      v-for="mono in MONO_COLORS"
                      :key="mono"
                      type="button"
                      class="v2-page-skin__mono-dot"
                      :class="{ 'is-active': effectiveColor(token).toLowerCase() === mono }"
                      :style="{ background: mono, color: mono === '#000000' ? '#ffffff' : '#000000' }"
                      :title="mono"
                      :aria-pressed="effectiveColor(token).toLowerCase() === mono"
                      @click="setColor(token, mono)"
                    >
                      <span v-if="effectiveColor(token).toLowerCase() === mono" class="v2-page-skin__mono-check">✓</span>
                    </button>
                  </div>
                  <el-input class="v2-page-skin__hex" maxlength="7" :model-value="effectiveColor(token)"
                            @update:model-value="(v: string) => setColor(token, v)" />
                </div>

                <div v-else class="v2-page-skin__token-control">
                  <el-input-number :model-value="effectiveLength(token)" :min="0" :max="token.max ?? 200" :step="1"
                                   controls-position="right" class="v2-page-skin__num"
                                   @update:model-value="(v: number | null | undefined) => setLength(token, v)" />
                  <span class="v2-page-skin__unit">rpx</span>
                </div>

                <div class="v2-page-skin__token-side">
                  <span class="v2-page-skin__state">
                    {{ isOverridden(token.key) ? t('admin.v2.pageSkin.overridden') : t('admin.v2.pageSkin.inherit') }}
                  </span>
                  <el-button v-if="isOverridden(token.key)" link type="danger" size="small"
                             @click="clearToken(token.key)">×</el-button>
                </div>
              </div>
            </div>
          </div>
        </section>

        <aside class="v2-page-skin__preview-wrap">
          <div class="v2-page-skin__preview-head">
            <span>{{ t('admin.v2.pageSkin.preview') }}</span>
            <el-radio-group v-model="previewMode" size="small">
              <el-radio-button value="light">{{ t('admin.v2.pageSkin.previewLight') }}</el-radio-button>
              <el-radio-button value="dark">{{ t('admin.v2.pageSkin.previewDark') }}</el-radio-button>
            </el-radio-group>
          </div>

          <div class="v2-page-skin__phone" :style="previewVars">
            <div class="v2-page-skin__phone-status">
              <span>9:41</span><span>{{ t('admin.v2.pageSkin.previewAppName') }}</span><span>···</span>
            </div>
            <div class="v2-page-skin__phone-nav">
              <span class="v2-page-skin__phone-back">‹</span>
              <span>{{ pageLabel(selectedKey) }}</span>
              <span class="v2-page-skin__phone-more">···</span>
            </div>
            <div class="v2-page-skin__phone-body">
              <div class="v2-page-skin__p-input">{{ t('admin.v2.pageSkin.previewPlaceholder') }}</div>

              <div class="v2-page-skin__p-card">
                <div class="v2-page-skin__p-author">
                  <span class="v2-page-skin__p-avatar" />
                  <div>
                    <strong>{{ t('admin.v2.pageSkin.previewAuthor') }}</strong>
                    <em>{{ t('admin.v2.pageSkin.previewMeta') }}</em>
                  </div>
                  <span class="v2-page-skin__p-follow">{{ t('admin.v2.pageSkin.previewFollow') }}</span>
                </div>
                <p class="v2-page-skin__p-text">{{ t('admin.v2.pageSkin.previewPostText') }}</p>
                <div class="v2-page-skin__p-divider" />
                <div class="v2-page-skin__p-actions">
                  <span>♡ 12</span><span>评论 3</span><span>↗ {{ t('admin.v2.pageSkin.previewShare') }}</span>
                </div>
              </div>

              <div class="v2-page-skin__p-card v2-page-skin__p-card--plain">
                <div class="v2-page-skin__p-row"><span>{{ t('admin.v2.pageSkin.previewRowNotifications') }}</span><span>›</span></div>
                <div class="v2-page-skin__p-divider" />
                <div class="v2-page-skin__p-row"><span>{{ t('admin.v2.pageSkin.previewRowSecurity') }}</span><span>›</span></div>
              </div>

              <div class="v2-page-skin__p-buttons">
                <span class="v2-page-skin__p-btn">{{ t('admin.v2.pageSkin.previewPrimary') }}</span>
                <span class="v2-page-skin__p-btn v2-page-skin__p-btn--ghost">{{ t('admin.v2.pageSkin.previewSecondary') }}</span>
              </div>
            </div>
          </div>

          <div class="v2-page-skin__preview-foot">
            <el-button size="small" @click="copyPath">{{ t('admin.v2.pageSkin.copyPath') }}</el-button>
            <span>{{ t('admin.v2.pageSkin.tokenCount', { n: overrideCount }) }}</span>
          </div>
        </aside>
      </div>
    </el-card>
  </div>
</template>

<script setup lang="ts">
/**
 * 原生页皮肤（V160）——让 feed/publish/chat 等原生 Vue 页面也能被运营改外观。
 *
 * 与低代码装修编辑器的分工：
 * - 低代码模板页（home/forum-home/...）在 /v2/editor-v3 改节点样式；
 * - 原生页（本页 50 个 pageKey）改"页面级令牌"：底色/卡面/文字/描边/按钮/输入框/圆角/线粗，
 *   端上按 pageKey 写成 CSS 变量覆盖 design-tokens，保存即生效（无需发布单）。
 *
 * 契约：GET/PUT /api/v2/admin/page-skins；页面页签按 SKIN_PAGES 分组；
 * 令牌白名单在 token-groups.ts（与服务端 PageSkinService 逐项对齐，未登记 token 400）。
 * 预览是同一套令牌算出来的手机壳，浅/深两档都可切，避免"后台看着好看、真机一团灰"。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { getPageSkins, updatePageSkins, type AdminPageSkinCatalog, type AdminPageSkinUpdateRequest } from '../../api/admin'
import { formatRfc3339 } from '../shared/format'
import { presentError, describeLoadFailure } from '../shared/errors'
import { SKIN_PAGES, SKIN_PAGE_GROUPS, pageLabel, type SkinPageEntry } from './page-catalog'
import { SKIN_TOKEN_GROUPS, SKIN_TOKEN_DEFS, type SkinTokenDef } from './token-groups'

const { t } = useI18n()

const HEX_RE = /^#[0-9a-fA-F]{6}$/
const MONO_COLORS = ['#000000', '#ffffff'] as const

type SkinMap = Record<string, Record<string, string>>

const loading = ref(false)
const saving = ref(false)
/** 初次/手动加载失败的原因：非空时编辑面按住（保存/恢复/复制禁用 + 顶部错误条），不再静默半空目录。 */
const loadError = ref('')
const reason = ref('')
const version = ref(0)
const catalog = ref<AdminPageSkinCatalog | null>(null)
const skins = reactive<SkinMap>({})
const activeGroup = ref<string>(SKIN_PAGE_GROUPS[0])
const pageSearch = ref('')
const selectedKey = ref(SKIN_PAGES[0]?.key ?? 'feed')
const previewMode = ref<'light' | 'dark'>('light')

const selectedPage = computed<SkinPageEntry | undefined>(() => SKIN_PAGES.find((p) => p.key === selectedKey.value))

function pagesInGroup(group: string): SkinPageEntry[] {
  const keyword = pageSearch.value.trim().toLowerCase()
  return SKIN_PAGES.filter((p) => p.group === group
    && (!keyword || p.label.toLowerCase().includes(keyword) || p.key.includes(keyword)))
}

function overrideCountOf(key: string): number {
  return Object.keys(skins[key] ?? {}).filter((token) => {
    const value = skins[key]?.[token]
    return value !== undefined && value !== ''
  }).length
}

const hasOverrides = computed(() => Object.keys(skins[selectedKey.value] ?? {}).length > 0)
const overrideCount = computed(() => Object.keys(skins[selectedKey.value] ?? {}).length)
const configuredOtherPages = computed(() =>
  SKIN_PAGES.filter((p) => p.key !== selectedKey.value && overrideCountOf(p.key) > 0),
)

const dirty = computed(() => {
  if (!catalog.value) return false
  return JSON.stringify(normalizeForCompare(skins)) !== JSON.stringify(normalizeForCompare(catalog.value.skins as SkinMap))
})

function normalizeForCompare(map: SkinMap): SkinMap {
  const out: SkinMap = {}
  for (const [page, tokens] of Object.entries(map)) {
    const cleaned: Record<string, string> = {}
    for (const [key, value] of Object.entries(tokens ?? {})) {
      if (value !== undefined && value !== null && String(value).trim() !== '') cleaned[key] = String(value)
    }
    if (Object.keys(cleaned).length) out[page] = cleaned
  }
  return out
}

function selectPage(key: string): void {
  selectedKey.value = key
  if (!skins[key]) skins[key] = {}
}

function isOverridden(token: string): boolean {
  const value = skins[selectedKey.value]?.[token]
  return value !== undefined && value !== ''
}

function defaultOf(token: SkinTokenDef): string {
  return previewMode.value === 'dark' ? token.dark : token.light
}

function colorValue(token: SkinTokenDef): string {
  return skins[selectedKey.value]?.[token.key] ?? defaultOf(token)
}

function effectiveColor(token: SkinTokenDef): string {
  return colorValue(token)
}

function effectiveLength(token: SkinTokenDef): number {
  const raw = skins[selectedKey.value]?.[token.key] ?? defaultOf(token)
  const n = Number(raw)
  return Number.isFinite(n) ? n : 0
}

function ensurePage(): Record<string, string> {
  if (!skins[selectedKey.value]) skins[selectedKey.value] = {}
  return skins[selectedKey.value]!
}

function setColor(token: SkinTokenDef, value: string | null | undefined): void {
  if (value === null || value === undefined || value === '') {
    clearToken(token.key)
    return
  }
  // 颜色选择器在拖动时会给出中间值；只接受 #RRGGBB，避免把半成品写进草稿。
  if (!HEX_RE.test(value)) {
    // 文本输入允许先敲 "#"、再逐步补全：非完整值时先放行到本地输入框由用户继续编辑。
    ensurePage()[token.key] = value
    return
  }
  ensurePage()[token.key] = value.toUpperCase()
}

function setLength(token: SkinTokenDef, value: number | null | undefined): void {
  if (value === null || value === undefined) {
    clearToken(token.key)
    return
  }
  ensurePage()[token.key] = String(Math.round(value))
}

function clearToken(key: string): void {
  if (skins[selectedKey.value]) delete skins[selectedKey.value]![key]
}

/** 恢复本页缺省 = 丢弃该页的全部本地覆盖；已有覆盖时先确认，取消则原样保留。 */
async function resetPage(): Promise<void> {
  const count = overrideCountOf(selectedKey.value)
  if (count > 0) {
    const confirmed = await ElMessageBox.confirm(
      t('admin.v2.pageSkin.resetConfirm', {
        page: pageLabel(selectedKey.value), n: count, action: t('admin.v2.pageSkin.resetPage'),
      }),
      t('admin.v2.pageSkin.resetPage'),
      { type: 'warning' },
    ).then(() => true).catch(() => false)
    if (!confirmed) return
  }
  delete skins[selectedKey.value]
  ElMessage.success(t('admin.v2.pageSkin.resetDone'))
}

/** 从其他页复制 = 整页替换当前选中页的覆盖；已有覆盖时先确认，取消则原样保留。 */
async function copyFrom(sourceKey: string): Promise<void> {
  const source = skins[sourceKey]
  if (!source) return
  const count = overrideCountOf(selectedKey.value)
  if (count > 0) {
    const confirmed = await ElMessageBox.confirm(
      t('admin.v2.pageSkin.copyConfirm', {
        page: pageLabel(selectedKey.value), n: count, action: t('admin.v2.pageSkin.copyFrom'),
      }),
      t('admin.v2.pageSkin.copyFrom'),
      { type: 'warning' },
    ).then(() => true).catch(() => false)
    if (!confirmed) return
  }
  skins[selectedKey.value] = { ...source }
  ElMessage.success(t('admin.v2.pageSkin.copyDone', { page: pageLabel(sourceKey) }))
}

async function copyPath(): Promise<void> {
  const path = selectedPage.value?.route ?? ''
  if (!navigator.clipboard) {
    ElMessage.error(t('admin.v2.pageSkin.copyUnavailable'))
    return
  }
  try {
    await navigator.clipboard.writeText(path)
    ElMessage.success(t('admin.v2.pageSkin.copied'))
  } catch {
    ElMessage.error(t('admin.v2.pageSkin.copyFailed'))
  }
}

// ---------------- 预览 ----------------

const previewVars = computed<Record<string, string>>(() => {
  const vars: Record<string, string> = {}
  for (const token of SKIN_TOKEN_DEFS) {
    const raw = skins[selectedKey.value]?.[token.key] ?? defaultOf(token)
    const value = token.kind === 'length' ? `${Number(raw) / 2}px` : raw
    vars[`--p-${token.key.replace(/[A-Z]/g, (c) => `-${c.toLowerCase()}`)}`] = value
  }
  return vars
})

// ---------------- 读写 ----------------

function applyCatalog(data: AdminPageSkinCatalog): void {
  catalog.value = data
  version.value = data.version ?? 0
  for (const key of Object.keys(skins)) delete skins[key]
  for (const [page, tokens] of Object.entries((data.skins ?? {}) as SkinMap)) {
    skins[page] = { ...(tokens ?? {}) }
  }
  reason.value = ''
}

async function load(): Promise<void> {
  loading.value = true
  loadError.value = ''
  try {
    applyCatalog(await getPageSkins())
  } catch (error) {
    // 加载失败必须 fail-visible：只弹 toast 的话错误一闪而过，表单留在空目录上
    // 照常可编辑，点保存还被告知"没有需要保存的改动"。错误条 + 重试就地常驻。
    loadError.value = describeLoadFailure(error)
    ElMessage.error(loadError.value)
  } finally {
    loading.value = false
  }
}

function collectPayload(): SkinMap {
  const payload = normalizeForCompare(skins)
  for (const [page, tokens] of Object.entries(payload)) {
    for (const token of SKIN_TOKEN_DEFS) {
      const value = tokens[token.key]
      if (!value) continue
      if (token.kind === 'color' && !HEX_RE.test(value)) {
        throw new Error(t('admin.v2.pageSkin.invalidColor', { page: pageLabel(page), token: token.label, value }))
      }
      if (token.kind === 'length') {
        const n = Number(value)
        if (!Number.isInteger(n) || n < 0 || n > (token.max ?? 200)) {
          throw new Error(t('admin.v2.pageSkin.invalidLength', { page: pageLabel(page), token: token.label, value }))
        }
      }
    }
  }
  return payload
}

/**
 * 线上格式：契约 PageSkinTokens 声明长度令牌是 integer、颜色令牌是 string。
 * 草稿统一存字符串（输入过程友好），发请求前按白名单定义换型——此前整包 JSON 字符串
 * 靠 `as never` 绕过了类型检查，服务端 Jackson 宽容才没炸；现在按契约发 number。
 */
function toWirePayload(payload: SkinMap): AdminPageSkinUpdateRequest['skins'] {
  const wire: Record<string, Record<string, string | number>> = {}
  for (const [page, tokens] of Object.entries(payload)) {
    const pageTokens: Record<string, string | number> = {}
    for (const [key, value] of Object.entries(tokens)) {
      const def = SKIN_TOKEN_DEFS.find((d) => d.key === key)
      pageTokens[key] = def?.kind === 'length' ? Number(value) : value
    }
    wire[page] = pageTokens
  }
  // 收窄 cast：键集来自服务端对齐的令牌白名单（token-groups.ts），值类型已与契约逐项一致；
  // 契约类型是逐键显式可选字段、无索引签名，泛型 Record 对不上属结构差异，不是形状分歧。
  return wire as AdminPageSkinUpdateRequest['skins']
}

async function save(): Promise<void> {
  if (reason.value.trim().length < 2) {
    ElMessage.warning(t('admin.v2.pageSkin.reasonRequired'))
    return
  }
  let payload: SkinMap
  try {
    payload = collectPayload()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : String(error))
    return
  }
  if (!dirty.value) {
    ElMessage.info(t('admin.v2.pageSkin.noChanges'))
    return
  }
  saving.value = true
  try {
    applyCatalog(await updatePageSkins({
      expectedVersion: version.value,
      reason: reason.value.trim(),
      skins: toWirePayload(payload),
    }))
    ElMessage.success(t('admin.v2.pageSkin.saved'))
  } catch (error) {
    // 冲突只按契约码映射的 kind 判定（presentError 同源），绝不按 message 文案/正则匹配：
    // message 允许随文案调整，按"冲突/409/CONFLICT"字样会被用户文案误触发。
    const info = presentError(error)
    if (info.kind === 'conflict') {
      await ElMessageBox.alert(t('admin.v2.pageSkin.conflict'), t('admin.v2.pageSkin.conflictTitle'), { type: 'warning' })
      await load()
    } else {
      ElMessage.error(info.text)
    }
  } finally {
    saving.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.v2-page-skin__bar { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; }
.v2-page-skin__title { font-weight: 600; font-size: 15px; }
.v2-page-skin__spacer { flex: 1; }
.v2-page-skin__dirty { color: var(--feige-warning-text); font-size: 12px; }
.v2-page-skin__meta { color: var(--el-text-color-secondary); font-size: 12px; }
.v2-page-skin__reason { width: 280px; }
.v2-page-skin__note { margin-bottom: 16px; }
.v2-page-skin__load-error { display: flex; align-items: center; gap: 12px; margin-bottom: 16px; }
.v2-page-skin__load-error .v2-page-skin__note { margin-bottom: 0; flex: 1; }
.v2-page-skin__layout { display: grid; grid-template-columns: 300px minmax(420px, 1fr) 340px; gap: 20px; align-items: start; }
.v2-page-skin__pages { border: 1px solid var(--el-border-color-lighter); border-radius: 8px; padding: 12px; max-height: 78vh; overflow: auto; }
.v2-page-skin__tabs :deep(.el-tabs__header) { margin-bottom: 8px; }
.v2-page-skin__page-list { display: flex; flex-direction: column; gap: 6px; }
.v2-page-skin__page { display: flex; align-items: center; gap: 6px; width: 100%; padding: 8px 10px; border: 1px solid transparent; border-radius: 6px; background: var(--el-fill-color-lighter); cursor: pointer; text-align: left; font: inherit; color: inherit; }
.v2-page-skin__page:hover { border-color: var(--el-border-color); }
.v2-page-skin__page-label { flex: 1; font-size: 13px; }
.v2-page-skin__page-key { color: var(--el-text-color-secondary); font-size: 11px; font-family: ui-monospace, monospace; }
.v2-page-skin__page-dot { min-width: 18px; height: 18px; border-radius: 9px; background: var(--el-color-primary); color: #fff; font-size: 11px; line-height: 18px; text-align: center; padding: 0 4px; }
.v2-page-skin__editor { max-height: 78vh; overflow: auto; padding-right: 4px; }
.v2-page-skin__editor-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 12px; margin-bottom: 12px; }
.v2-page-skin__page-title { margin: 0 0 4px; font-size: 16px; }
.v2-page-skin__page-sub { color: var(--el-text-color-secondary); font-size: 12px; display: flex; gap: 6px; flex-wrap: wrap; align-items: center; }
.v2-page-skin__lowcode { color: var(--feige-warning-text); }
.v2-page-skin__editor-actions { display: flex; gap: 8px; }
.v2-page-skin__group { border-top: 1px solid var(--el-border-color-lighter); padding-top: 12px; margin-top: 14px; }
.v2-page-skin__group-head { display: flex; align-items: baseline; gap: 10px; margin-bottom: 8px; }
.v2-page-skin__group-head h4 { margin: 0; font-size: 14px; }
.v2-page-skin__group-head span { color: var(--el-text-color-secondary); font-size: 12px; }
.v2-page-skin__tokens { display: grid; grid-template-columns: repeat(auto-fill, minmax(360px, 1fr)); gap: 8px 16px; }
.v2-page-skin__token { display: grid; grid-template-columns: 1fr auto auto; align-items: center; gap: 8px; padding: 6px 8px; border-radius: 6px; background: var(--el-fill-color-lighter); }
/* 选中页用品牌实蓝 + 反色文字；token 行用左侧实心描边。 */
.v2-page-skin__page--active {
  border-color: var(--feige-primary);
  background: var(--feige-primary);
  color: var(--feige-text-inverse);
}
.v2-page-skin__page--active .v2-page-skin__page-key { color: var(--feige-text-inverse); opacity: .72; }
.v2-page-skin__page--active .v2-page-skin__page-dot { background: var(--feige-surface); color: var(--feige-primary-text); }
.v2-page-skin__token--set { box-shadow: inset 3px 0 0 var(--feige-primary); }
/* 未读数小圆点：暗色下用深面底 + 浅蓝字，避免白底刺眼 */
html.dark .v2-page-skin__page-dot { background: var(--feige-surface); color: var(--feige-primary-text); }
.v2-page-skin__token-label { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.v2-page-skin__token-label span { font-size: 13px; }
.v2-page-skin__token-label code { color: var(--el-text-color-secondary); font-size: 11px; }
.v2-page-skin__token-control { display: flex; align-items: center; gap: 6px; }
.v2-page-skin__mono { display: inline-flex; align-items: center; gap: 6px; }
.v2-page-skin__mono-dot {
  display: grid; place-items: center;
  width: 22px; height: 22px; padding: 0; border-radius: 5px;
  border: 1px solid var(--feige-border-color); cursor: pointer;
}
.v2-page-skin__mono-dot.is-active { box-shadow: 0 0 0 2px var(--feige-surface), 0 0 0 4px var(--feige-primary); }
.v2-page-skin__mono-check { font-size: 13px; font-weight: 700; line-height: 1; }
.v2-page-skin__hex { width: 96px; }
.v2-page-skin__num { width: 110px; }
.v2-page-skin__unit { color: var(--el-text-color-secondary); font-size: 12px; }
.v2-page-skin__token-side { display: flex; align-items: center; gap: 4px; }
.v2-page-skin__state { font-size: 11px; color: var(--el-text-color-secondary); white-space: nowrap; }
.v2-page-skin__preview-wrap { position: sticky; top: 12px; }
.v2-page-skin__preview-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 8px; font-size: 13px; }
.v2-page-skin__phone { border-radius: 28px; padding: 10px 10px 16px; background: #16273f; box-shadow: none; }
.v2-page-skin__phone-status { display: flex; justify-content: space-between; color: var(--p-text-tertiary); font-size: 10px; padding: 4px 8px 10px; background: var(--p-bg); border-radius: 20px 20px 0 0; }
.v2-page-skin__phone-nav { display: flex; align-items: center; justify-content: space-between; padding: 6px 8px 10px; background: var(--p-bg); color: var(--p-text); font-size: 13px; font-weight: 600; border-bottom: var(--p-divider-width) solid var(--p-divider-color); }
.v2-page-skin__phone-more { color: var(--p-text-tertiary); }
.v2-page-skin__phone-body { background: var(--p-bg); border-radius: 0 0 20px 20px; padding: 10px; height: 420px; overflow: hidden; display: flex; flex-direction: column; gap: 10px; }
.v2-page-skin__p-input { background: var(--p-input-bg); border: var(--p-input-border-width) solid var(--p-input-border-color); border-radius: var(--p-input-radius); color: var(--p-text-tertiary); font-size: 11px; padding: 8px 10px; }
.v2-page-skin__p-card { background: var(--p-card-bg); border: var(--p-card-border-width) solid var(--p-card-border-color); border-radius: var(--p-card-radius); padding: 10px; }
.v2-page-skin__p-card--plain { padding: 0 10px; }
.v2-page-skin__p-author { display: flex; align-items: center; gap: 8px; }
.v2-page-skin__p-avatar { width: 26px; height: 26px; border-radius: 50%; background: var(--p-surface-muted); flex: none; }
.v2-page-skin__p-author div { display: flex; flex-direction: column; line-height: 1.3; }
.v2-page-skin__p-author strong { color: var(--p-text); font-size: 11px; }
.v2-page-skin__p-author em { color: var(--p-text-tertiary); font-size: 9px; font-style: normal; }
/* 「关注」按小程序真实形态画：反色实心小胶囊（浅色黑底白字 / 深色白底黑字），
   不再取品牌主色——Threads 黑白体系里主色蓝只落在品牌瞬间，关注是反色动作。 */
.v2-page-skin__p-follow { margin-left: auto; padding: 3px 9px; border-radius: 999px; background: var(--p-btn-bg); color: var(--p-btn-text); font-size: 10px; font-weight: 600; line-height: 1.2; }
.v2-page-skin__p-text { margin: 8px 0; color: var(--p-text); font-size: 11px; line-height: 1.5; }
.v2-page-skin__p-divider { height: var(--p-divider-width); background: var(--p-divider-color); }
.v2-page-skin__p-actions { display: flex; gap: 14px; padding-top: 8px; color: var(--p-text-secondary); font-size: 10px; }
.v2-page-skin__p-row { display: flex; justify-content: space-between; padding: 9px 0; color: var(--p-text); font-size: 11px; }
.v2-page-skin__p-buttons { display: flex; gap: 8px; }
.v2-page-skin__p-btn { flex: 1; text-align: center; padding: 8px 0; border-radius: var(--p-btn-radius); background: var(--p-btn-bg); color: var(--p-btn-text); font-size: 11px; border: var(--p-btn-border-width) solid var(--p-btn-border-color); }
.v2-page-skin__p-btn--ghost { background: transparent; color: var(--p-text); border: 2px solid var(--p-border-strong); }
.v2-page-skin__preview-foot { display: flex; align-items: center; justify-content: space-between; gap: 8px; margin-top: 8px; color: var(--el-text-color-secondary); font-size: 12px; }
@media (max-width: 1400px) { .v2-page-skin__layout { grid-template-columns: 260px 1fr; } .v2-page-skin__preview-wrap { grid-column: 1 / -1; } }
</style>
