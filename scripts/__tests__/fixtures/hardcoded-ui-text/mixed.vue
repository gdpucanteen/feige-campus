<template>
  <!-- 模板注释里的中文不应算命中 -->
  <section>
    <p>待审核列表</p>
    <el-input placeholder="请输入理由" />
    <el-button :title="t('common.ok')">确定</el-button>
    <span>{{ t('content.state.published') }}</span>
    <span>{{ t('x') }}旁挂中文</span>
  </section>
</template>

<script setup lang="ts">
// 行注释里的"带引号注释文字"不应算命中
/* 块注释里的中文
   第二行同样不应算命中 */
import { ref } from 'vue'
const { t } = useI18n()

const busy = ref(false)

/** 文档注释里的中文不应算命中 */

async function fail() {
  ElMessage.error('加载失败，请重试')
  await ElMessageBox.confirm(
    '确认删除该记录？此操作不可撤销。',
    '删除确认',
    { confirmButtonText: '删除', cancelButtonText: '取消' },
  )
}

const title = decision === 'APPROVE' ? '通过媒体' : '驳回媒体'
const placeholder = decision === 'APPROVE' ? '例如：内容合规' : '例如：含二维码'
const LABEL: Record<string, string> = { APPROVE: '通过', REJECT: '拒绝' }

formError.value = '表单校验未通过，请检查必填项'
function statusText() { return '操作已完成' }
const err = errorTextOf(cause, '网络异常，请稍后重试')
const QUICK = ['同意', '驳回']
type Verdict = '批准' | '退回'
const hint = computed(() => '至少 4 个字')
switch (state) { case '待审核': break }
const nested = `发布单 ${id} 已受理${ok ? ` · 生效时刻 ${at}` : ' · 生效时刻待事件回填'}`

function only() {
  console.log('调试用中文，不应算 ui')
  const key = 'admin.some.key'
  return key
}
</script>

<style scoped>
.pe3::after {
  /* 样式块整体不扫，这里写中文也不该命中 */
  content: '中文装饰';
  color: red;
}
</style>
