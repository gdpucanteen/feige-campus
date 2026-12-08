/**
 * SizeInput 回包校验（AD-8）：数字/间距在落库前必须钳进协议范围。
 *
 * 动机：Element Plus 自己会钳，但回包还会来自测试替身、程序化 set、输入瞬时值。
 * 之前 onNumberInput 原样透传，-3 / 9999 会写进 style，发布校验判 STYLE_INVALID，
 * 用户只看到"保存失败"却不知道是哪个字段。这里钉住：超界钳制、清空归一、单位白名单。
 */
import { mount } from '@vue/test-utils'
import { defineComponent } from 'vue'
import { describe, expect, it } from 'vitest'
import SizeInput from './SizeInput.vue'

const ElInputNumberStub = defineComponent({
  name: 'ElInputNumber',
  props: ['modelValue', 'min', 'max', 'step'],
  emits: ['update:modelValue'],
  template: '<div />',
})
const ElSelectStub = defineComponent({
  name: 'ElSelect',
  props: ['modelValue'],
  emits: ['update:modelValue'],
  template: '<div><slot /></div>',
})

function mountInput(props: Record<string, unknown>) {
  return mount(SizeInput, {
    props,
    global: {
      stubs: {
        'el-input-number': ElInputNumberStub,
        'el-select': ElSelectStub,
        'el-option': true,
      },
    },
  })
}

function lastPayload(wrapper: ReturnType<typeof mountInput>) {
  const events = wrapper.emitted('update:modelValue') ?? []
  return events[events.length - 1]?.[0]
}

describe('SizeInput 回包范围校验', () => {
  it('number 模式：超上限/超下限钳制，清空归一为未设置', async () => {
    const wrapper = mountInput({ kind: 'number', min: 10, max: 100, modelValue: 16 })

    await wrapper.findComponent(ElInputNumberStub).vm.$emit('update:modelValue', 999)
    expect(lastPayload(wrapper)).toBe(100)

    await wrapper.findComponent(ElInputNumberStub).vm.$emit('update:modelValue', -5)
    expect(lastPayload(wrapper)).toBe(10)

    // 清空输入框（EP 回 null）→ 未设置，不写 0，也不写 null
    await wrapper.findComponent(ElInputNumberStub).vm.$emit('update:modelValue', null)
    expect(lastPayload(wrapper)).toBeUndefined()
    wrapper.unmount()
  })

  it('spacing 模式：值钳在 0~2000，非法单位不回包，合法单位与既有单位保留', async () => {
    const wrapper = mountInput({ kind: 'spacing', modelValue: { value: 8, unit: 'px' } })

    await wrapper.findComponent(ElInputNumberStub).vm.$emit('update:modelValue', 9999)
    expect(lastPayload(wrapper)).toEqual({ value: 2000, unit: 'px' })

    await wrapper.findComponent(ElInputNumberStub).vm.$emit('update:modelValue', -1)
    expect(lastPayload(wrapper)).toEqual({ value: 0, unit: 'px' })

    const select = wrapper.findComponent(ElSelectStub)
    const before = (wrapper.emitted('update:modelValue') ?? []).length
    await select.vm.$emit('update:modelValue', 'em')
    expect((wrapper.emitted('update:modelValue') ?? []).length).toBe(before)

    await select.vm.$emit('update:modelValue', 'rpx')
    expect(lastPayload(wrapper)).toEqual({ value: 8, unit: 'rpx' })

    await select.vm.$emit('update:modelValue', '')
    expect(lastPayload(wrapper)).toEqual({ value: 8, unit: undefined })
    wrapper.unmount()
  })
})
