<template>
  <view class="form-validator">
    <slot :errors="errors" :validating="validating" :validate="validate" />
  </view>
</template>

<script setup lang="ts">
/**
 * N1: FormValidator 组件 — 包裹表单，提供验证能力
 * 使用 slot 透传 errors / validating / validate
 */
import { useFormValidation, type FieldConfig } from '@/composables/useFormValidation'

interface Props {
  model: Record<string, unknown>
  config: Record<string, FieldConfig>
}

const props = defineProps<Props>()

const { errors, validating, validate } = useFormValidation(props.model, props.config as never)

defineExpose({ validate, errors })
</script>

<style lang="scss">
.form-validator { width: 100%; }
</style>
