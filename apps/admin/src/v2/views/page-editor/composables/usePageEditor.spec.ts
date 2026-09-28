import { defineComponent, nextTick } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { usePageEditor } from './usePageEditor'
import { createInitialDocument } from '../types'

function mountEditor(initial = createInitialDocument()) {
  let editor!: ReturnType<typeof usePageEditor>
  const wrapper = mount(defineComponent({
    setup() {
      editor = usePageEditor(initial)
      return () => null
    },
  }))
  return { wrapper, editor }
}

beforeEach(() => {
  window.localStorage.clear()
  vi.useRealTimers()
})

describe('usePageEditor', () => {
  it('tracks global and page edits as dirty without overwriting other pages', async () => {
    const initial = createInitialDocument()
    initial.pages.about = { schemaVersion: 1, settings: { navTitle: '关于校园' }, blocks: [] }
    const { wrapper, editor } = mountEditor(initial)

    editor.updateGlobal('radius', 24)
    editor.switchPage('about')
    editor.updatePageSetting('navTitle', '校园指南')

    expect(editor.document.value.global.radius).toBe(24)
    expect(editor.document.value.pages.home.settings?.navTitle).toBe('校园首页')
    expect(editor.document.value.pages.about.settings?.navTitle).toBe('校园指南')
    expect(editor.status.value).toBe('dirty')
    wrapper.unmount()
    await nextTick()
  })

  it('supports add, duplicate, move, remove and undo/redo for blocks', () => {
    const { wrapper, editor } = mountEditor()
    const initialCount = editor.blocks.value.length

    editor.addBlock('notice')
    const addedId = editor.selectedId.value
    expect(editor.blocks.value).toHaveLength(initialCount + 1)
    expect(addedId).toBeTruthy()

    editor.duplicateBlock()
    expect(editor.blocks.value).toHaveLength(initialCount + 2)
    editor.moveBlock(editor.selectedId.value as string, -1)
    editor.removeBlock()
    expect(editor.blocks.value).toHaveLength(initialCount + 1)

    editor.undo()
    expect(editor.blocks.value).toHaveLength(initialCount + 2)
    editor.redo()
    expect(editor.blocks.value).toHaveLength(initialCount + 1)
    wrapper.unmount()
  })

  it('persists snapshots separately from the current document and can restore one', async () => {
    vi.useFakeTimers()
    const { wrapper, editor } = mountEditor()
    editor.updateGlobal('radius', 28)
    editor.createSnapshot('圆角探索')
    expect(editor.snapshots.value).toHaveLength(1)
    expect(JSON.parse(window.localStorage.getItem('feige-admin-page-editor:snapshots') ?? '[]')[0].label).toBe('圆角探索')

    editor.updateGlobal('radius', 4)
    const id = editor.snapshots.value[0]?.id
    expect(id).toBeTruthy()
    editor.restoreSnapshot(id as string)
    expect(editor.document.value.global.radius).toBe(28)
    expect(editor.status.value).toBe('dirty')
    vi.runAllTimers()
    await flushPromises()
    wrapper.unmount()
  })

  it('supports page lifecycle operations without deleting the last page', () => {
    const { wrapper, editor } = mountEditor()
    editor.addPage('secondhand')
    expect(editor.document.value.pages.secondhand).toBeTruthy()
    editor.renamePage('secondhand', 'market')
    expect(editor.document.value.pages.secondhand).toBeUndefined()
    expect(editor.document.value.pages.market).toBeTruthy()
    editor.duplicatePage('market', 'market-copy')
    expect(editor.document.value.pages['market-copy']).toBeTruthy()
    editor.deletePage('market-copy')
    editor.deletePage('home')
    expect(Object.keys(editor.document.value.pages)).toEqual(['market'])
    editor.deletePage('market')
    expect(Object.keys(editor.document.value.pages)).toEqual(['market'])
    wrapper.unmount()
  })
})
