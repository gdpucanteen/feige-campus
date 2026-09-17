import { describe, expect, it, vi } from 'vitest'
import { defineComponent } from 'vue'
import { mount } from '@vue/test-utils'
import { commonStubs } from './mount-helper'

describe('common Element Plus stubs', () => {
  it('consumes size on input-like controls instead of forwarding it to native inputs', () => {
    const warningSpy = vi.spyOn(console, 'warn').mockImplementation(() => undefined)
    const wrapper = mount(defineComponent({
      template: `
        <div>
          <ElInput size="small" model-value="text" />
          <ElInputNumber size="small" model-value="1" />
          <ElDatePicker size="small" />
          <ElTimePicker size="small" />
          <ElSlider size="small" />
          <ElColorPicker size="small" />
          <ElSwitch size="small" model-value />
          <ElRadio size="small" />
          <ElCheckbox size="small" />
          <ElStatistic prefix="¥" value="1" />
          <ElOptionGroup label="group" />
          <ElPopconfirm title="confirm" />
        </div>
      `,
    }), {
      global: { stubs: commonStubs },
    })

    expect(wrapper.findAll('input')).toHaveLength(9)
    expect(wrapper.findAll('input[size]')).toHaveLength(0)
    expect(wrapper.find('.el-statistic').attributes('prefix')).toBeUndefined()
    expect(warningSpy.mock.calls.some(([message]) => String(message).includes('[Vue warn]'))).toBe(false)
    expect(warningSpy.mock.calls.some(([message]) => String(message).includes('Failed setting prop "size"'))).toBe(false)

    warningSpy.mockRestore()
    wrapper.unmount()
  })
})
