# Page Editor UI Fixes Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task.

**Goal:** Make page editor changes durable and predictable, align editor control events, and reduce dynamic-page countdown timer overhead.

**Architecture:** Route all page-settings edits through the existing editor state pipeline so dirty state, history, autosave, and navigation protection share one source of truth. Extend the history composable with an optional settings snapshot synchronized to the block history index. Keep reusable picker/editor components backward-compatible while adding a semantic `change` event. Extract countdown scheduling into one page-level ticker with lifecycle cleanup and typed view models.

**Tech Stack:** Vue 3 Composition API, TypeScript, Vitest, Taro mini-program runtime.

## Global Constraints

- Preserve existing API contracts and schema version 1.
- Do not change forum business behavior outside the targeted UI/editor and dynamic-page fixes.
- Every behavior change must have a failing regression test before production code changes.
- All existing targeted tests, type checks, and frontend builds must remain green.

### Task 1: Page-settings editor state pipeline

**Files:**
- Modify: `apps/admin/src/views/page-builder/composables/usePageEditor.ts`
- Modify: `apps/admin/src/views/page-builder/composables/useEditorHistory.ts`
- Test: `apps/admin/src/views/page-builder/composables/useEditorHistory.spec.ts`
- Test: `apps/admin/src/views/page-builder/composables/usePageEditorV2.spec.ts`

**Interfaces:**
- `usePageEditor` continues exposing `pageSettings` as a `Ref<PageSettings>`.
- Add an internal settings watcher that applies dirty state, debounced history, and autosave scheduling without treating server hydration as user input.

- [x] Write a failing test proving a page-settings edit marks the editor dirty and enters history after the debounce.
- [x] Run the focused Vitest test and confirm it fails because page-settings edits are currently invisible to the watcher.
- [x] Implement the smallest shared change path; the existing `editor.vue` v-model update now flows through the settings watcher.
- [x] Run the focused test and the existing `usePageEditor*` suite.

### Task 2: Semantic change events for editor controls

**Files:**
- Modify: `apps/admin/src/views/page-builder/rich-text-editor.vue`
- Modify: `apps/admin/src/views/page-builder/icon-picker.vue`
- Modify: `apps/admin/src/views/page-builder/link-picker.vue`
- Test: `apps/admin/src/views/page-builder/rich-text-editor-coverage.spec.ts`
- Test: `apps/admin/src/views/page-builder/picker-events.spec.ts`

**Interfaces:**
- Each control emits `update:modelValue` for value changes and `change` after a committed user action.
- Existing consumers remain valid when they only listen to `update:modelValue`.

- [x] Add failing tests for change emission from rich-text commit, icon selection, and preset link selection.
- [x] Run the focused tests and confirm the missing event failures.
- [x] Add typed emits and emit `change` exactly once per committed action; keep continuous text input on `update:modelValue`.
- [x] Run focused component tests and type-check.

### Task 3: Single countdown ticker and typed dynamic state

**Files:**
- Modify: `apps/mini-program/src/pages/dynamic/index.vue`
- Create: `apps/mini-program/src/pages/dynamic/countdown-ticker.ts`
- Test: `apps/mini-program/src/pages/dynamic/countdown-ticker.spec.ts`

**Interfaces:**
- `createCountdownTicker(getTargets, onUpdate, now?, endedText?)` returns `start()`, `stop()`, and `refresh()`.
- Dynamic page stores `ContentVO[]` and `CountdownViewModel` instead of explicit `any` maps.

- [x] Add failing tests proving multiple countdowns use one interval and stop releases it.
- [x] Run the focused test and confirm current per-block scheduling cannot satisfy it.
- [x] Implement the ticker and wire page load/unmount/background cleanup through it.
- [x] Run ticker tests, dynamic renderer tests, mini-program type-check, and build.

### Task 4: Verification and handoff

**Files:**
- No production changes.

- [x] Run admin page-builder tests, mini-program dynamic tests, workspace type checks, and relevant builds.
- [x] Inspect the diff for unrelated changes and document residual browser/real-device verification requirements.
