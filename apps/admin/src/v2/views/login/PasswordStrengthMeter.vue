<template>
  <div
    class="v2-pw-strength"
    data-test="password-strength"
  >
    <el-progress
      :percentage="percentage"
      :color="color"
      :stroke-width="8"
      :show-text="false"
      class="v2-pw-strength__bar"
    />
    <div class="v2-pw-strength__body">
      <span
        v-if="levelLabel !== ''"
        class="v2-pw-strength__level"
        :style="{ color }"
      >{{ levelLabel }}</span>
      <ul class="v2-pw-strength__rules">
        <li
          v-for="rule in rules"
          :key="rule.key"
          class="v2-pw-strength__rule"
          :class="rule.met ? 'is-met' : 'is-unmet'"
        >
          <span class="v2-pw-strength__mark">{{ rule.met ? '✓' : '✗' }}</span>
          {{ rule.label }}
        </li>
      </ul>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 密码强度实时提示条（v-model 只读展示）。
 *
 * 四条硬规则全部来自产品口径，不在组件内自创：
 *  - 长度 ≥ 8；同时含大小写字母；含数字；含特殊符号。
 * 等级：满足 1-2 条 = 弱（红），3 条 = 中（黄），4 条 = 强（绿），
 *       4 条且长度 ≥ 12 = 极强（深绿）。
 *
 * 组件只读取 `modelValue` 做展示，不回写——输入框仍由父表单 v-model 持有，
 * 避免一个口令被两条 v-model 各管一半。
 */
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'

const props = defineProps<{ modelValue: string }>()

const { t } = useI18n()

const hasLength = computed(() => props.modelValue.length >= 8)
const hasCase = computed(() => /[a-z]/.test(props.modelValue) && /[A-Z]/.test(props.modelValue))
const hasDigit = computed(() => /\d/.test(props.modelValue))
const hasSpecial = computed(() => /[^A-Za-z0-9]/.test(props.modelValue))

const score = computed(() =>
  [hasLength.value, hasCase.value, hasDigit.value, hasSpecial.value].filter(Boolean).length)

const isVeryStrong = computed(() => score.value === 4 && props.modelValue.length >= 12)

interface Level {
  color: string
  percent: number
  labelKey: string
}

// 等级配色遵循组件注释里的产品口径：弱=红、中=黄、强=绿、极强=深绿。
// 全部取 styles/index.css 里已定义的 Element Plus 桥接变量（含 dark-2 深色变体）。
const level = computed<Level>(() => {
  if (props.modelValue === '') return { color: 'var(--feige-text-primary)', percent: 0, labelKey: '' }
  if (score.value <= 2) {
    return { color: 'var(--el-color-danger)', percent: score.value === 1 ? 25 : 50, labelKey: 'admin.v2.security.passwordStrength.weak' }
  }
  if (score.value === 3) {
    return { color: 'var(--el-color-warning)', percent: 66, labelKey: 'admin.v2.security.passwordStrength.medium' }
  }
  if (isVeryStrong.value) {
    return { color: 'var(--el-color-success-dark-2, var(--el-color-success))', percent: 100, labelKey: 'admin.v2.security.passwordStrength.veryStrong' }
  }
  return { color: 'var(--el-color-success)', percent: 80, labelKey: 'admin.v2.security.passwordStrength.strong' }
})

const color = computed(() => level.value.color)
const percentage = computed(() => level.value.percent)
const levelLabel = computed(() => (level.value.labelKey === '' ? '' : t(level.value.labelKey)))

const rules = computed(() => [
  { key: 'length', met: hasLength.value, label: t('admin.v2.security.passwordStrength.ruleLength') },
  { key: 'case', met: hasCase.value, label: t('admin.v2.security.passwordStrength.ruleCase') },
  { key: 'digit', met: hasDigit.value, label: t('admin.v2.security.passwordStrength.ruleDigit') },
  { key: 'special', met: hasSpecial.value, label: t('admin.v2.security.passwordStrength.ruleSpecial') },
])
</script>

<style scoped>
.v2-pw-strength {
  width: 100%;
  margin-top: 6px;
}
.v2-pw-strength__bar {
  margin-bottom: 6px;
}
.v2-pw-strength__body {
  display: flex;
  align-items: flex-start;
  gap: 12px;
}
.v2-pw-strength__level {
  flex-shrink: 0;
  min-width: 2.5em;
  font-size: 12px;
  font-weight: 600;
  line-height: 1.8;
}
.v2-pw-strength__rules {
  margin: 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-wrap: wrap;
  gap: 4px 16px;
}
.v2-pw-strength__rule {
  font-size: 12px;
  line-height: 1.8;
  color: var(--feige-text-secondary, #5a6e8a);
}
.v2-pw-strength__mark {
  margin-right: 4px;
  font-weight: 600;
}
.v2-pw-strength__rule.is-met .v2-pw-strength__mark {
  color: var(--feige-text-primary);
}
.v2-pw-strength__rule.is-unmet .v2-pw-strength__mark {
  color: var(--feige-text-secondary);
}
</style>
