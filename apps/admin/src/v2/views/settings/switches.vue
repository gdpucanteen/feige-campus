<template>
  <div class="v2-switches">
    <el-card>
      <template #header>
        <div class="v2-switches__bar">
          <span class="v2-switches__title">功能开关</span>
          <el-tag size="small">版本 {{ version }}</el-tag>
          <el-button :disabled="loading" @click="load">刷新</el-button>
        </div>
      </template>

      <el-alert
        type="info"
        :closable="false"
        show-icon
        title="所有开关均接真（GET/PUT /api/v2/admin/forum/settings）"
        description="每个开关落 forum_setting 键（int 0/1），保存后经装配层 Supplier 在每次请求热读，命令路径在落库前如实拒绝。默认全部开启；关闭某项即立即停用对应能力，不是假开关。提现为 fail-closed：关闭时拒绝提现申请，不冻结资金、不改账。"
      />

      <el-form v-if="values" label-width="180px" class="v2-switches__form">
        <div v-for="group in groups" :key="group.title" class="v2-switches__group">
          <div class="v2-switches__group-title">{{ group.title }}</div>
          <el-form-item v-for="item in group.items" :key="item.key" :label="item.label">
            <el-switch v-model="draft[item.key]" :active-value="1" :inactive-value="0" />
            <span class="v2-switches__hint">{{ item.hint }}</span>
          </el-form-item>
        </div>

        <el-form-item label="变更理由">
          <el-input v-model="reason" type="textarea" :rows="2" maxlength="200"
                    placeholder="必填，2~200 字，进 forum_setting 行内审计" />
        </el-form-item>

        <el-form-item>
          <el-button type="primary" :disabled="loading || saving || !dirty" @click="save">
            {{ saving ? '保存中…' : '保存开关' }}
          </el-button>
        </el-form-item>
      </el-form>
    </el-card>
  </div>
</template>

<script setup lang="ts">
/**
 * 功能开关总览（2026-10-28 backlog 补齐）。
 *
 * 后端事实：
 *  - 复用通用设置端点 GET/PUT /api/v2/admin/forum/settings（不改 openapi）；
 *  - 每个开关为 forum_setting 键（int 0=关 / 1=开，默认 1）；
 *  - 保存走 expectedVersion 乐观锁 + reason 必填（落 forum_setting.reason 行内审计）；
 *  - 各域应用服务每次请求经装配 Supplier 热读，关闭即在命令路径落库前如实拒绝。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { getForumSettings, updateForumSettings } from '../../api/admin'
import type { AdminForumSettings } from '../../api/admin'
import { describeActionFailure } from '../shared/errors'

interface SwitchItem {
  key: string
  label: string
  hint: string
}

const groups: Array<{ title: string; items: SwitchItem[] }> = [
  {
    title: '账号与登录',
    items: [
      { key: 'identity.registrationEnabled', label: '新用户注册', hint: '关闭后注册请求如实拒绝' },
      { key: 'identity.loginEnabled', label: '登录 / 停服维护', hint: '关闭后拒绝一切新登录并提示系统维护中（不撤销既有会话）' },
    ],
  },
  {
    title: '内容与社交',
    items: [
      { key: 'content.postingEnabled', label: '发帖', hint: '关闭后发帖/转发如实拒绝' },
      { key: 'social.commentingEnabled', label: '评论', hint: '关闭后评论/回复如实拒绝' },
      { key: 'social.dmEnabled', label: '私信 / IM', hint: '关闭后发起会话与发消息如实拒绝' },
    ],
  },
  {
    title: '交易与跑腿',
    items: [
      { key: 'commerce.secondhandPublishEnabled', label: '二手发布', hint: '关闭后二手商品发布如实拒绝' },
      { key: 'commerce.secondhandOrderEnabled', label: '二手下单', hint: '关闭后二手下单如实拒绝' },
      { key: 'errand.publishEnabled', label: '跑腿发布', hint: '关闭后跑腿任务发布如实拒绝' },
      { key: 'errand.acceptEnabled', label: '跑腿接单', hint: '关闭后骑手接单如实拒绝' },
    ],
  },
  {
    title: '积分与资金',
    items: [
      { key: 'reward.checkinEnabled', label: '每日签到', hint: '关闭后签到如实拒绝' },
      { key: 'money.withdrawalEnabled', label: '提现', hint: 'fail-closed：关闭后拒绝提现申请，不冻结资金、不改账' },
    ],
  },
]

const allKeys = groups.flatMap((g) => g.items.map((i) => i.key))

const loading = ref(false)
const saving = ref(false)
const version = ref(0)
const values = ref<AdminForumSettings['values'] | null>(null)
const reason = ref('')
const draft = reactive<Record<string, number>>({})

const dirty = computed(() => {
  if (values.value === null) return false
  return allKeys.some((k) => (Number(values.value?.[k] ?? 1)) !== (draft[k] ?? 1))
})

async function load(): Promise<void> {
  loading.value = true
  try {
    const data = await getForumSettings()
    values.value = data.values
    version.value = data.version
    for (const k of allKeys) {
      draft[k] = Number(data.values?.[k] ?? 1) === 0 ? 0 : 1
    }
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    loading.value = false
  }
}

async function save(): Promise<void> {
  const text = reason.value.trim()
  if (text.length < 2) {
    ElMessage.warning('变更理由为必填项（2~200 字）')
    return
  }
  if (!dirty.value) return
  saving.value = true
  try {
    const overrides: Record<string, number> = {}
    for (const k of allKeys) {
      overrides[k] = draft[k] ?? 1
    }
    const saved = await updateForumSettings({
      expectedVersion: version.value,
      reason: text,
      overrides,
    })
    values.value = saved.values
    version.value = saved.version
    reason.value = ''
    ElMessage.success(`功能开关已保存（版本 ${saved.version}），60s 内全实例收敛`)
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    saving.value = false
  }
}

defineExpose({ load, save, values, version, reason, draft, dirty, groups })

onMounted(() => {
  void load()
})
</script>

<style scoped>
.v2-switches__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-switches__title {
  font-weight: 600;
}
.v2-switches__form {
  margin-top: 20px;
  max-width: 720px;
}
.v2-switches__group-title {
  margin: 18px 0 8px;
  font-weight: 600;
  color: var(--feige-text-primary, #1f2329);
}
.v2-switches__hint {
  margin-left: 12px;
  color: var(--feige-text-secondary, #646a73);
  font-size: 12px;
}
</style>
