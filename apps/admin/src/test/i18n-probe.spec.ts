import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import { defineComponent, h } from 'vue'
import { useI18n } from 'vue-i18n'
import { createGlobalConfig } from '@/test/mount-helper'

const Probe = defineComponent({
  setup() {
    const { t } = useI18n()
    return () => h('div', t('admin.v2.topic.created', { name: 'X' }))
  },
})

describe('i18n probe', () => {
  it('组件拿到的 t 是真实译文', () => {
    const w = mount(Probe, createGlobalConfig())
    console.log('TEXT =', w.text())
    expect(w.text()).toBe('已创建「X」')
  })
})
