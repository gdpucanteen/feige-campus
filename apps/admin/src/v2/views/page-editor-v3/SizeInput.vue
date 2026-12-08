<template>
  <div class="si" :data-test="`size-input-${kind}`">
    <!-- 数字/字号：预设档芯片 + 自定义步进框 -->
    <template v-if="kind === 'number'">
      <div class="si__chips">
        <button
          v-for="preset in resolvedPresets"
          :key="preset"
          type="button"
          class="si-chip"
          :class="{ 'is-active': numericValue === preset }"
          :data-test="`size-chip-${preset}`"
          @click="emitNumber(preset)"
        >{{ preset }}</button>
      </div>
      <el-input-number
        class="si__input"
        :model-value="numericValue"
        :min="min"
        :max="max"
        :step="step"
        @update:model-value="onNumberInput"
      />
    </template>

    <!-- 圆角：四角联动输入 + 实时圆角预览 + 预设档；传 corner 时为单角独立模式（只渲该角） -->
    <template v-else-if="kind === 'radius'">
      <div class="si__radius">
        <span
          class="si__radius-box"
          :style="corner ? cornerPreviewStyle : { borderRadius: `${clampPreviewRadius(numericValue)}px` }"
          :data-test="corner ? `radius-preview-${corner}-${numericValue ?? 0}` : `radius-preview-${numericValue ?? 0}`"
        />
        <el-input-number
          v-if="corner"
          :model-value="numericValue"
          :min="0"
          :max="max"
          :data-test="`radius-corner-${corner}`"
          @update:model-value="onNumberInput"
        />
        <template v-else>
          <div class="si__corners">
            <el-input-number
              v-for="cornerKey in CORNERS"
              :key="cornerKey"
              :model-value="numericValue"
              :min="0"
              :max="max"
              :data-test="`radius-corner-${cornerKey}`"
              @update:model-value="onNumberInput"
            />
          </div>
        </template>
      </div>
      <div class="si__chips">
        <button
          v-for="preset in resolvedPresets"
          :key="preset"
          type="button"
          class="si-chip"
          :class="{ 'is-active': numericValue === preset }"
          :data-test="`radius-chip-${preset}`"
          @click="emitNumber(preset)"
        >{{ preset }}</button>
      </div>
      <el-input-number
        class="si__input"
        :model-value="numericValue"
        :min="0"
        :max="max"
        @update:model-value="onNumberInput"
      />
    </template>

    <!-- 间距（padding/margin）：四边联动输入 + 单位（恰好三档，协议允许值）+ 预设档；
         传 side 时为单向独立模式（只渲该向一个输入），对应 marginTop/marginBottom 等键。 -->
    <template v-else>
      <div class="si__spacing">
        <el-input-number
          v-if="side"
          :model-value="lengthValue"
          :min="0"
          :max="2000"
          :data-test="`spacing-side-${side}`"
          @update:model-value="onLengthValueInput"
        />
        <template v-else>
          <div class="si__sides">
            <el-input-number
              v-for="sideKey in SIDES"
              :key="sideKey"
              :model-value="lengthValue"
              :min="0"
              :max="2000"
              :data-test="`spacing-side-${sideKey}`"
              @update:model-value="onLengthValueInput"
            />
          </div>
        </template>
        <el-select
          :model-value="lengthUnit || 'px'"
          class="si__unit"
          :data-test="`spacing-unit`"
          @update:model-value="onUnitInput"
        >
          <el-option label="rpx" value="rpx" />
          <el-option label="px" value="px" />
          <el-option label="percent" value="percent" />
        </el-select>
      </div>
      <div class="si__chips">
        <button
          v-for="preset in resolvedPresets"
          :key="preset"
          type="button"
          class="si-chip"
          :class="{ 'is-active': lengthValue === preset }"
          :data-test="`spacing-chip-${preset}`"
          @click="emitLengthValue(preset)"
        >{{ preset }}</button>
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
/**
 * 尺寸/间距配置器：把原来孤零零的 el-input-number 升级成「预设档 + 联动输入 + 可视化」。
 *
 * 数据形状与 style-spec 严格对齐，不发明协议外的存储：
 *  - number/radius：协议里 borderRadius/fontSize 是单一数字 ⇒ 四角输入同绑一个值（联动态）；
 *    2026-10-28 起四角独立键（borderTopLeftRadius 等）传 corner='tl' 等 ⇒ 只渲该角输入，
 *    回包仍是单一数字，协议形状不变；
 *  - spacing：padding/margin 协议形状是 {value, unit} ⇒ 四边同绑一个 value，单位三档原样保留
 *    （rpx/px/percent，发布校验同一出处，option 数量被单测钉死为 3）；
 *    2026-10-28 起单向键（marginTop 等）传 side='t' 等 ⇒ 只渲该向一个输入，回包仍是同一个
 *    {value, unit} 形状，只是落到对应单向键上。
 */
import { computed } from 'vue'

type SizeInputModel = number | { value?: number, unit?: string } | undefined

const props = withDefaults(defineProps<{
  kind: 'number' | 'radius' | 'spacing'
  modelValue?: SizeInputModel
  presets?: number[]
  min?: number
  max?: number
  step?: number
  /** spacing 模式下指定单向键（marginTop → 't'）：只渲该向一个输入。 */
  side?: 't' | 'r' | 'b' | 'l'
  /** radius 模式下指定单角键（borderTopLeftRadius → 'tl'）：只渲该角一个输入。 */
  corner?: 'tl' | 'tr' | 'br' | 'bl'
}>(), {
  min: 0,
  max: 200,
  step: 1,
})
const emit = defineEmits<{ 'update:modelValue': [value: SizeInputModel] }>()

const CORNERS = ['tl', 'tr', 'br', 'bl'] as const
const SIDES = ['t', 'r', 'b', 'l'] as const
/** 间距单位仅这三档在 style-spec 里合法；select 之外的回包（测试替身、手改文档）一律不落库。 */
const LENGTH_UNITS = ['rpx', 'px', 'percent'] as const

/** 单角预览：只高亮该角的圆角。 */
const CORNER_CSS_KEY: Record<string, string> = {
  tl: 'borderTopLeftRadius',
  tr: 'borderTopRightRadius',
  bl: 'borderBottomLeftRadius',
  br: 'borderBottomRightRadius',
}
const cornerPreviewStyle = computed<Record<string, string>>(() => {
  const key = props.corner ? CORNER_CSS_KEY[props.corner] : undefined
  return key ? { [key]: `${clampPreviewRadius(numericValue.value)}px` } : {}
})

const DEFAULT_PRESETS: Record<typeof props.kind, number[]> = {
  number: [12, 14, 16, 18, 20, 24],
  radius: [0, 4, 8, 12, 16, 24],
  spacing: [0, 4, 8, 12, 16, 24],
}
const resolvedPresets = computed<number[]>(() => props.presets ?? DEFAULT_PRESETS[props.kind] ?? [])

const numericValue = computed<number | undefined>(() =>
  typeof props.modelValue === 'number' && Number.isFinite(props.modelValue) ? props.modelValue : undefined,
)

const lengthRecord = computed<{ value?: number, unit?: string }>(() =>
  typeof props.modelValue === 'object' && props.modelValue !== null
    ? props.modelValue as { value?: number, unit?: string }
    : {},
)
const lengthValue = computed<number | undefined>(() =>
  typeof lengthRecord.value.value === 'number' ? lengthRecord.value.value : undefined,
)
const lengthUnit = computed<string | undefined>(() => lengthRecord.value.unit)

function clampPreviewRadius(value: number | undefined): number {
  if (value === undefined || !Number.isFinite(value)) return 0
  return Math.max(0, Math.min(24, value))
}

/**
 * 数字回包兜底钳制：Element Plus 自己会钳，但回包可能来自测试替身、程序化 set 或
 * 输入过程中的瞬时值；不管来源，落库前都按 min/max 收一次，避免把 -3 / 9999 写进
 * style（发布校验会判 STYLE_INVALID，而用户只看到"保存失败"）。
 */
function clampNumber(value: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, value))
}

function onNumberInput(value: number | null | undefined): void {
  if (value === null || value === undefined || !Number.isFinite(value)) {
    emit('update:modelValue', undefined)
    return
  }
  emit('update:modelValue', clampNumber(value, props.min, props.max))
}

function emitNumber(value: number): void {
  emit('update:modelValue', value)
}

function onLengthValueInput(value: number | null | undefined): void {
  if (value === null || value === undefined || !Number.isFinite(value)) {
    emit('update:modelValue', { ...lengthRecord.value, value: undefined })
    return
  }
  emit('update:modelValue', { ...lengthRecord.value, value: clampNumber(value, 0, 2000) })
}

function emitLengthValue(value: number): void {
  emit('update:modelValue', { ...lengthRecord.value, value })
}

function onUnitInput(unit: string): void {
  if (unit === '') {
    emit('update:modelValue', { ...lengthRecord.value, unit: undefined })
    return
  }
  if (!(LENGTH_UNITS as readonly string[]).includes(unit)) return
  emit('update:modelValue', { ...lengthRecord.value, unit })
}
</script>

<style scoped>
.si { display: flex; flex-direction: column; gap: 6px; flex: 1; min-width: 0; }
.si__chips { display: flex; flex-wrap: wrap; gap: 4px; }
.si-chip {
  min-width: 28px;
  height: 22px;
  padding: 0 6px;
  border: 1px solid var(--feige-border-color);
  border-radius: 4px;
  background: var(--feige-surface);
  color: var(--feige-text-secondary);
  font-size: 11px;
  cursor: pointer;
}
.si-chip:hover { border-color: var(--feige-primary-lighter); color: var(--feige-primary); }
.si-chip.is-active {
  border-color: var(--feige-primary);
  background: var(--feige-surface);
  color: var(--feige-primary);
  font-weight: 600;
}
.si__input { width: 130px; }

.si__radius, .si__spacing { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.si__radius-box {
  width: 44px;
  height: 34px;
  border: 2px solid var(--feige-primary);
  background: var(--feige-surface);
  flex: none;
}
.si__corners, .si__sides {
  display: grid;
  grid-template-columns: repeat(2, auto);
  gap: 4px;
}
.si__sides { grid-template-columns: repeat(4, auto); }
.si__unit { width: 92px; }
</style>
