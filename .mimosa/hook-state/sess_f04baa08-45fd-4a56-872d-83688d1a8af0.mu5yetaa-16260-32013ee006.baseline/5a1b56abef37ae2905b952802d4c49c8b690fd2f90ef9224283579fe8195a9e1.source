/**
 * useFormValidation composable 单元测试
 * 覆盖 required/min/max/pattern/email/phone/url/number/validator 规则
 */
import { describe, it, expect } from 'vitest'
import { reactive } from 'vue'
import { useFormValidation } from './useFormValidation'

describe('useFormValidation', () => {
  it('required 规则：空值应返回错误', async () => {
    const form = reactive({ name: '' })
    const { validate, errors } = useFormValidation(form, {
      name: { rules: [{ required: true }], label: '姓名' },
    })
    const valid = await validate()
    expect(valid).toBe(false)
    expect(errors.name).toBeTruthy()
  })

  it('required 规则：自定义错误消息', async () => {
    const form = reactive({ name: '' })
    const { validate, errors } = useFormValidation(form, {
      name: { rules: [{ required: '请输入姓名' }] },
    })
    await validate()
    expect(errors.name).toBe('请输入姓名')
  })

  it('required 规则：有值应通过', async () => {
    const form = reactive({ name: '张三' })
    const { validate } = useFormValidation(form, {
      name: { rules: [{ required: true }] },
    })
    const valid = await validate()
    expect(valid).toBe(true)
  })

  it('min 规则：长度不足应报错', async () => {
    const form = reactive({ pwd: '123' })
    const { validate, errors } = useFormValidation(form, {
      pwd: { rules: [{ min: 6 }] },
    })
    await validate()
    expect(errors.pwd).toContain('6')
  })

  it('max 规则：超长应报错', async () => {
    const form = reactive({ name: '非常长的名字非常长的名字' })
    const { validate, errors } = useFormValidation(form, {
      name: { rules: [{ max: 5 }] },
    })
    await validate()
    expect(errors.name).toContain('5')
  })

  it('pattern 规则：不匹配应报错', async () => {
    const form = reactive({ code: 'abc' })
    const { validate, errors } = useFormValidation(form, {
      code: { rules: [{ pattern: /^\d+$/ }] },
    })
    await validate()
    expect(errors.code).toBeTruthy()
  })

  it('email 规则：非法邮箱应报错', async () => {
    const form = reactive({ email: 'not-email' })
    const { validate, errors } = useFormValidation(form, {
      email: { rules: [{ email: true }] },
    })
    await validate()
    expect(errors.email).toContain('邮箱')
  })

  it('email 规则：合法邮箱应通过', async () => {
    const form = reactive({ email: 'test@example.com' })
    const { validate } = useFormValidation(form, {
      email: { rules: [{ email: true }] },
    })
    const valid = await validate()
    expect(valid).toBe(true)
  })

  it('phone 规则：非法手机号应报错', async () => {
    const form = reactive({ phone: '12345' })
    const { validate, errors } = useFormValidation(form, {
      phone: { rules: [{ phone: true }] },
    })
    await validate()
    expect(errors.phone).toContain('手机号')
  })

  it('phone 规则：合法手机号应通过', async () => {
    const form = reactive({ phone: '13812345678' })
    const { validate } = useFormValidation(form, {
      phone: { rules: [{ phone: true }] },
    })
    const valid = await validate()
    expect(valid).toBe(true)
  })

  it('url 规则：非法 URL 应报错', async () => {
    const form = reactive({ url: 'not-url' })
    const { validate, errors } = useFormValidation(form, {
      url: { rules: [{ url: true }] },
    })
    await validate()
    expect(errors.url).toContain('URL')
  })

  it('number 规则：非数字应报错', async () => {
    const form = reactive({ age: 'abc' })
    const { validate, errors } = useFormValidation(form, {
      age: { rules: [{ number: true }] },
    })
    await validate()
    expect(errors.age).toContain('数字')
  })

  it('自定义 validator：返回错误消息', async () => {
    const form = reactive({ value: 'test' })
    const { validate, errors } = useFormValidation(form, {
      value: { rules: [{ validator: (v) => v === 'ok' ? null : '值必须是ok' }] },
    })
    await validate()
    expect(errors.value).toBe('值必须是ok')
  })

  it('多规则链式校验：第一个失败就返回', async () => {
    const form = reactive({ name: '' })
    const { validate, errors } = useFormValidation(form, {
      name: { rules: [{ required: true }, { min: 5 }] },
    })
    await validate()
    expect(errors.name).toBeTruthy()
    // required 先触发，不会到 min
  })

  it('validate 指定字段应只校验指定字段', async () => {
    const form = reactive({ name: '', email: 'bad' })
    const { validate, errors } = useFormValidation(form, {
      name: { rules: [{ required: true }] },
      email: { rules: [{ email: true }] },
    })
    await validate(['name'])
    expect(errors.name).toBeTruthy()
    expect(errors.email).toBeUndefined() // 未校验
  })

  it('clearErrors 应清除所有错误', async () => {
    const form = reactive({ name: '' })
    const { validate, errors, clearErrors } = useFormValidation(form, {
      name: { rules: [{ required: true }] },
    })
    await validate()
    expect(errors.name).toBeTruthy()
    clearErrors()
    expect(errors.name).toBeNull()
  })

  it('clearField 应清除指定字段错误', async () => {
    const form = reactive({ name: '' })
    const { validate, errors, clearField } = useFormValidation(form, {
      name: { rules: [{ required: true }] },
    })
    await validate()
    clearField('name')
    expect(errors.name).toBeNull()
  })
})
