<template>
  <el-dialog
    v-model="open"
    :title="t('admin.v2.pageEditor.themeStudio.title')"
    width="720px"
    top="6vh"
    data-test="theme-studio"
    @closed="themeStudioFocus.restore()"
  >
    <p class="ts__hint">{{ t('admin.v2.pageEditor.themeStudio.hint') }}</p>

    <div v-if="loading" class="ts__state">{{ t('admin.v2.pageEditor.themeStudio.loading') }}</div>
    <el-alert v-else-if="loadError" type="error" :closable="false" :title="loadError" />
    <template v-else>
      <div class="ts__skins">
        <button
          v-for="skin in SKINS"
          :key="skin.id"
          type="button"
          class="ts__skin"
          :class="{ 'is-active': draft.skin === skin.id }"
          :data-skin="skin.id"
          @click="draft.skin = skin.id"
        >
          <span class="ts__thumb" :style="{ background: skin.preview.bg, borderColor: skin.preview.ink + '22' }">
            <i class="ts__thumb-card" :style="{ background: skin.preview.surface }" />
            <b class="ts__thumb-line" :style="{ background: skin.preview.ink }" />
            <b class="ts__thumb-line is-short" :style="{ background: skin.preview.ink + '88' }" />
            <em class="ts__thumb-cta" :style="{ background: skin.preview.accent }" />
          </span>
          <strong class="ts__skin-name">
            {{ t(skin.labelKey) }}
            <span v-if="applied.skin === skin.id" class="ts__tag">{{ t('admin.v2.pageEditor.themeStudio.current') }}</span>
          </strong>
          <small class="ts__skin-desc">{{ t(skin.descKey) }}</small>
        </button>
      </div>

      <div class="ts__row">
        <div class="ts__label">{{ t('admin.v2.pageEditor.themeStudio.scope') }}</div>
        <el-radio-group v-model="draft.policy" data-test="theme-studio-scope">
          <el-radio value="USER_CHOICE">{{ t('admin.v2.pageEditor.themeStudio.scopeUser') }}</el-radio>
          <el-radio value="FORCED">{{ t('admin.v2.pageEditor.themeStudio.scopeForced') }}</el-radio>
        </el-radio-group>
      </div>

      <div class="ts__row ts__row--inline">
        <div class="ts__label">{{ t('admin.v2.pageEditor.themeStudio.tabBarFollow') }}</div>
        <el-switch v-model="draft.tabBarFollowSkin" data-test="theme-studio-follow" />
      </div>

      <div class="ts__row">
        <div class="ts__label">{{ t('admin.v2.pageEditor.themeStudio.reasonLabel') }}</div>
        <el-input
          v-model="reason"
          type="textarea"
          :rows="2"
          maxlength="200"
          data-test="theme-studio-reason"
          :placeholder="t('admin.v2.pageEditor.themeStudio.reasonPlaceholder')"
        />
      </div>

      <el-alert v-if="conflict" type="warning" :closable="false" :title="t('admin.v2.pageEditor.themeStudio.conflict')" />
    </template>

    <template #footer>
      <el-button :disabled="applying" @click="open = false">{{ t('admin.v2.pageEditor.themeStudio.cancel') }}</el-button>
      <el-button
        type="primary"
        :loading="applying"
        :disabled="loading || !!loadError"
        data-test="theme-studio-apply"
        @click="apply"
      >{{ t('admin.v2.pageEditor.themeStudio.apply') }}</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
/**
 * 换 UI（界面风格）面板 —— 2026-12-01
 *
 * 为什么放在编辑器工具栏里：用户要的是「在可视化编辑器里换个地方换 UI，换完所有页面一起变」。
 * 小程序页面只消费 --feige-* 令牌，全部页面的观感由 nav config 的 skinPolicy 决定，
 * 因此这里只改皮肤策略一处，全站 16 个页面（首页/列表/详情/底栏/我的/消息/通知/发布/跑腿/
 * 活动/失物/订单/设置）随下一次进入一起变；PC 管理后台不跟随。
 *
 * 保存走 nav-config 的全量替换接口（乐观锁 + 理由必填），所以读回原配置后**只替换 skinPolicy**，
 * 其余字段原样回传 —— 不能在这里重算底栏槽位，否则会把运营刚配好的底栏冲掉。
 */
import { computed, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useDialogFocusReturn } from '../../shared/dialog-focus'
import { getNavConfig, updateNavConfig } from '../../api/admin'
import type { AdminNavConfig, AdminNavConfigUpdateRequest } from '../../api/admin'
import { describeActionFailure } from '../shared/errors'

const props = defineProps<{ modelValue: boolean }>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean] }>()

const { t } = useI18n()
const themeStudioFocus = useDialogFocusReturn()

const open = computed({
  get: () => props.modelValue,
  set: (value: boolean) => emit('update:modelValue', value),
})

type SkinId = 'threads' | 'sunny' | 'mint' | 'ocean' | 'blossom' | 'sand'
type SkinPolicy = { skin: SkinId; policy: 'USER_CHOICE' | 'FORCED'; tabBarFollowSkin: boolean }

/** 与 apps/mini-program/src/v2/shared/ui-skins.ts 的 SKINS 逐项对齐（两端新增皮肤必须同步）。 */
const SKINS: Array<{
  id: SkinId
  labelKey: string
  descKey: string
  preview: { bg: string; surface: string; accent: string; ink: string }
}> = [
  { id: 'threads', labelKey: 'admin.v2.pageEditor.themeStudio.skinThreads', descKey: 'admin.v2.pageEditor.themeStudio.skinThreadsDesc', preview: { bg: '#ffffff', surface: '#efefef', accent: '#000000', ink: '#000000' } },
  { id: 'sunny', labelKey: 'admin.v2.pageEditor.themeStudio.skinSunny', descKey: 'admin.v2.pageEditor.themeStudio.skinSunnyDesc', preview: { bg: '#FFF7DE', surface: '#FFFFFF', accent: '#FFD43B', ink: '#1A1A1A' } },
  { id: 'mint', labelKey: 'admin.v2.pageEditor.themeStudio.skinMint', descKey: 'admin.v2.pageEditor.themeStudio.skinMintDesc', preview: { bg: '#F2FBF6', surface: '#FFFFFF', accent: '#067647', ink: '#10231A' } },
  { id: 'ocean', labelKey: 'admin.v2.pageEditor.themeStudio.skinOcean', descKey: 'admin.v2.pageEditor.themeStudio.skinOceanDesc', preview: { bg: '#F3F8FF', surface: '#FFFFFF', accent: '#1565C0', ink: '#0A1B2E' } },
  { id: 'blossom', labelKey: 'admin.v2.pageEditor.themeStudio.skinBlossom', descKey: 'admin.v2.pageEditor.themeStudio.skinBlossomDesc', preview: { bg: '#FFF5F7', surface: '#FFFFFF', accent: '#B3155A', ink: '#2B1219' } },
  { id: 'sand', labelKey: 'admin.v2.pageEditor.themeStudio.skinSand', descKey: 'admin.v2.pageEditor.themeStudio.skinSandDesc', preview: { bg: '#FAF4EA', surface: '#FFFFFF', accent: '#7A4A1E', ink: '#2A1D11' } },
]

/** 每次打开都读一次服务端：别人可能刚改过皮肤，拿旧版本应用必撞 409。 */
watch(open, (value) => {
  if (value) {
    themeStudioFocus.remember()
    void load()
  }
})

const loading = ref(false)
const applying = ref(false)
const loadError = ref('')
const conflict = ref(false)
const reason = ref('')
/** 服务端当前值（用于比对"是否需要应用"和强制模式的二次确认）。 */
const loaded = ref<AdminNavConfig | null>(null)
const applied = reactive<SkinPolicy>({ skin: 'threads', policy: 'USER_CHOICE', tabBarFollowSkin: false })
const draft = reactive<SkinPolicy>({ ...applied })

function toSkinPolicy(raw: AdminNavConfig['skinPolicy'] | undefined | null): SkinPolicy {
  const skin = SKINS.some((option) => option.id === raw?.skin) ? raw?.skin as SkinId : 'threads'
  return {
    skin,
    policy: raw?.policy === 'FORCED' ? 'FORCED' : 'USER_CHOICE',
    tabBarFollowSkin: raw?.tabBarFollowSkin === true,
  }
}

function resetDraft(policy: SkinPolicy): void {
  Object.assign(applied, policy)
  Object.assign(draft, policy)
  reason.value = ''
  conflict.value = false
}

async function load(): Promise<void> {
  loading.value = true
  loadError.value = ''
  try {
    const cfg = await getNavConfig()
    loaded.value = cfg
    resetDraft(toSkinPolicy(cfg.skinPolicy))
  } catch (error) {
    loadError.value = describeActionFailure(error)
  } finally {
    loading.value = false
  }
}



/**
 * 全量替换：底栏槽位/颜色/材质原样回传，只把 skinPolicy 换成草稿值。
 * 契约要求 items/背景/高度等必填，所以这里必须基于读回的配置构造，不能只发 skinPolicy。
 */
function buildPayload(): AdminNavConfigUpdateRequest {
  const cfg = loaded.value
  if (!cfg) throw new Error('nav config not loaded')
  return {
    expectedVersion: cfg.version,
    reason: reason.value.trim(),
    items: cfg.items,
    backgroundColor: cfg.backgroundColor,
    color: cfg.color,
    selectedColor: cfg.selectedColor,
    height: cfg.height,
    borderStyle: cfg.borderStyle,
    ...(typeof cfg.borderWidth === 'number' ? { borderWidth: cfg.borderWidth } : {}),
    ...(cfg.borderColor ? { borderColor: cfg.borderColor } : {}),
    ...(cfg.borderLineStyle ? { borderLineStyle: cfg.borderLineStyle } : {}),
    ...(cfg.glass ? { glass: cfg.glass } : {}),
    skinPolicy: { ...draft },
  }
}

function isSameAsApplied(): boolean {
  return draft.skin === applied.skin
    && draft.policy === applied.policy
    && draft.tabBarFollowSkin === applied.tabBarFollowSkin
}

async function apply(): Promise<void> {
  if (applying.value) return
  if (reason.value.trim().length < 2) {
    ElMessage.warning(t('admin.v2.pageEditor.themeStudio.reasonRequired'))
    return
  }
  if (isSameAsApplied()) {
    ElMessage.info(t('admin.v2.pageEditor.themeStudio.noChange'))
    return
  }
  // 强制统一会压掉用户自己选过的皮肤：与底栏页同口径的二次确认，避免误点。
  if (draft.policy === 'FORCED' && applied.policy !== 'FORCED') {
    try {
      await ElMessageBox.confirm(
        t('admin.v2.pageEditor.themeStudio.forcedConfirmBody'),
        t('admin.v2.pageEditor.themeStudio.forcedConfirmTitle'),
        { type: 'warning', confirmButtonText: t('admin.v2.pageEditor.themeStudio.apply'), cancelButtonText: t('admin.v2.pageEditor.themeStudio.cancel') },
      )
    } catch {
      return
    }
  }
  applying.value = true
  try {
    const cfg = await updateNavConfig(buildPayload())
    loaded.value = cfg
    resetDraft(toSkinPolicy(cfg.skinPolicy))
    ElMessage.success(t('admin.v2.pageEditor.themeStudio.applied'))
  } catch (error) {
    const record = error as { httpStatus?: number }
    if (record.httpStatus === 409) {
      conflict.value = true
      ElMessage.warning(t('admin.v2.pageEditor.themeStudio.conflict'))
      // 版本已过期：重新读回最新值再让用户选一次，避免拿着旧版本反复撞锁。
      const cfg = await getNavConfig().catch(() => null)
      if (cfg) {
        loaded.value = cfg
        const latest = toSkinPolicy(cfg.skinPolicy)
        Object.assign(applied, latest)
      }
    } else {
      ElMessage.error(describeActionFailure(error))
    }
  } finally {
    applying.value = false
  }
}
</script>

<style scoped>
.ts__hint {
  margin: 0 0 14px;
  font-size: 12.5px;
  line-height: 1.7;
  color: var(--el-text-color-secondary);
}
.ts__state {
  padding: 28px 0;
  text-align: center;
  color: var(--el-text-color-secondary);
  font-size: 13px;
}
.ts__skins {
  display: grid;
  grid-template-columns: repeat(6, minmax(0, 1fr));
  gap: 10px;
  margin-bottom: 18px;
}
.ts__skin {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 9px;
  text-align: left;
  background: var(--el-fill-color-blank);
  border: 1.5px solid var(--el-border-color-lighter);
  border-radius: 10px;
  cursor: pointer;
  transition: border-color 0.15s ease, box-shadow 0.15s ease;
}
.ts__skin:hover {
  border-color: var(--el-border-color);
}
.ts__skin.is-active {
  border-color: var(--el-color-primary);
  box-shadow: 0 0 0 3px var(--el-color-primary-light-8);
}
.ts__thumb {
  position: relative;
  display: block;
  height: 74px;
  padding: 8px;
  border: 1px solid transparent;
  border-radius: 8px;
}
.ts__thumb-card {
  position: absolute;
  inset: 8px 8px 26px;
  border-radius: 6px;
  box-shadow: 0 1px 3px rgb(0 0 0 / 8%);
}
.ts__thumb-line {
  position: absolute;
  left: 13px;
  top: 15px;
  width: 40%;
  height: 4px;
  border-radius: 2px;
  opacity: 0.85;
}
.ts__thumb-line.is-short {
  top: 23px;
  width: 26%;
  height: 3px;
}
.ts__thumb-cta {
  position: absolute;
  left: 13px;
  bottom: 9px;
  width: 46%;
  height: 11px;
  border-radius: 6px;
}
.ts__skin-name {
  display: flex;
  align-items: center;
  gap: 4px;
  font-size: 12.5px;
  color: var(--el-text-color-primary);
}
.ts__tag {
  padding: 0 4px;
  font-size: 9px;
  font-style: normal;
  font-weight: 400;
  color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
  border-radius: 4px;
}
.ts__skin-desc {
  font-size: 10.5px;
  line-height: 1.4;
  color: var(--el-text-color-secondary);
}
.ts__row {
  display: flex;
  flex-direction: column;
  gap: 7px;
  margin-bottom: 14px;
}
.ts__row--inline {
  flex-direction: row;
  align-items: center;
  justify-content: space-between;
}
.ts__label {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--el-text-color-regular);
}
</style>
