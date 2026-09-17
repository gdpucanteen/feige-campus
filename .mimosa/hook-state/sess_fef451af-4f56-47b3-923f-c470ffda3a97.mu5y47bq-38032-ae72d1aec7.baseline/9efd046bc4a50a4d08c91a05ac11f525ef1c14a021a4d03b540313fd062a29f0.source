import { describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'
import IconPicker from './icon-picker.vue'
import LinkPicker from './link-picker.vue'

vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (key: string) => key }) }))
vi.mock('@element-plus/icons-vue', () => createIconMock())

describe('page-builder picker change events', () => {
  it('icon selection emits update and one semantic change event', async () => {
    const wrapper = mount(IconPicker, {
      ...createGlobalConfig(),
      props: { modelValue: '' },
    })

    await wrapper.vm.select('★')

    expect(wrapper.emitted('update:modelValue')).toEqual([['★']])
    expect(wrapper.emitted('change')).toHaveLength(1)
    wrapper.unmount()
  })

  it('preset link selection emits update and one semantic change event', async () => {
    const wrapper = mount(LinkPicker, {
      ...createGlobalConfig(),
      props: { modelValue: '' },
    })

    await wrapper.vm.onPresetChange('/pages/index/index')

    expect(wrapper.emitted('update:modelValue')).toEqual([['/pages/index/index']])
    expect(wrapper.emitted('change')).toHaveLength(1)
    wrapper.unmount()
  })
})
