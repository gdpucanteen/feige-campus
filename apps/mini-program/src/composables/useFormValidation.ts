/**
 * N1: 表单验证 composable — 统一的表单校验逻辑
 * 支持链式规则、自定义校验器、异步校验
 */
import { ref, reactive, type Ref } from 'vue'

export type ValidationResult = string | null
export type Validator = (value: unknown) => ValidationResult | Promise<ValidationResult>

export interface FieldRule {
  required?: boolean | string
  min?: number | string
  max?: number | string
  pattern?: RegExp | string
  email?: boolean | string
  phone?: boolean | string
  url?: boolean | string
  number?: boolean | string
  validator?: Validator
  trigger?: 'blur' | 'input'
}

export interface FieldConfig {
  rules: FieldRule[]
  label?: string
}

export function useFormValidation<T extends Record<string, unknown>>(
  formData: T,
  config: Record<keyof T, FieldConfig>,
) {
  const errors = reactive<Record<string, ValidationResult>>({} as Record<string, ValidationResult>)
  const validating = ref(false)

  // 内置校验器
  const emailPattern = /^[^\s@]+@[^\s@]+\.[^\s@]+$/
  const phonePattern = /^1[3-9]\d{9}$/
  const urlPattern = /^https?:\/\/.+/

  const validateField = async (field: keyof T, value: unknown): Promise<ValidationResult> => {
    const fieldConfig = config[field]
    if (!fieldConfig) return null

    for (const rule of fieldConfig.rules) {
      // required
      if (rule.required) {
        const msg = typeof rule.required === 'string' ? rule.required : `${fieldConfig.label || String(field)}不能为空`
        if (value === null || value === undefined || value === '') return msg
      }

      // min length
      if (rule.min !== undefined) {
        const min = typeof rule.min === 'number' ? rule.min : parseInt(rule.min, 10)
        // 修复: parseInt 可能返回 NaN，需防护
        if (!Number.isNaN(min)) {
          const msg = typeof rule.min === 'string' ? rule.min : `最少${min}个字符`
          if (typeof value === 'string' && value.length < min) return msg
        }
      }

      // max length
      if (rule.max !== undefined) {
        const max = typeof rule.max === 'number' ? rule.max : parseInt(rule.max, 10)
        // 修复: parseInt 可能返回 NaN，需防护
        if (!Number.isNaN(max)) {
          const msg = typeof rule.max === 'string' ? rule.max : `最多${max}个字符`
          if (typeof value === 'string' && value.length > max) return msg
        }
      }

      // pattern
      if (rule.pattern) {
        const regex = rule.pattern instanceof RegExp ? rule.pattern : new RegExp(rule.pattern)
        if (typeof value === 'string' && !regex.test(value)) {
          return '格式不正确'
        }
      }

      // email
      if (rule.email) {
        const msg = typeof rule.email === 'string' ? rule.email : '邮箱格式不正确'
        if (typeof value === 'string' && !emailPattern.test(value)) return msg
      }

      // phone
      if (rule.phone) {
        const msg = typeof rule.phone === 'string' ? rule.phone : '手机号格式不正确'
        if (typeof value === 'string' && !phonePattern.test(value)) return msg
      }

      // url
      if (rule.url) {
        const msg = typeof rule.url === 'string' ? rule.url : 'URL格式不正确'
        if (typeof value === 'string' && !urlPattern.test(value)) return msg
      }

      // number
      if (rule.number) {
        const msg = typeof rule.number === 'string' ? rule.number : '必须为数字'
        if (isNaN(Number(value))) return msg
      }

      // custom validator
      if (rule.validator) {
        const result = await rule.validator(value)
        if (result) return result
      }
    }

    return null
  }

  const validate = async (fields?: (keyof T)[]): Promise<boolean> => {
    validating.value = true
    const fieldsToValidate = fields || (Object.keys(config) as (keyof T)[])
    let valid = true

    await Promise.all(
      fieldsToValidate.map(async (field) => {
        const error = await validateField(field, formData[field])
        ;(errors as Record<string, ValidationResult>)[field as string] = error
        if (error) valid = false
      }),
    )

    validating.value = false
    return valid
  }

  const clearErrors = () => {
    Object.keys(errors).forEach(key => {
      (errors as Record<string, ValidationResult>)[key] = null
    })
  }

  const clearField = (field: keyof T) => {
    (errors as Record<string, ValidationResult>)[field as string] = null
  }

  return {
    errors,
    validating: validating as Ref<boolean>,
    validate,
    validateField,
    clearErrors,
    clearField,
  }
}
