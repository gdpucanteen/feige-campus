<template>
  <div>
    <div class="page-header">
      <h2>{{ t('操作日志') }}</h2>
      <el-button
        :icon="Refresh"
        @click="loadData"
      >{{ t('刷新') }}</el-button>
    </div>
    <!-- A18修复: 添加搜索筛选 -->
    <el-form
      :inline="true"
      style="margin-bottom: 12px"
    >
      <el-form-item :label="t('操作人')">
        <el-input
          v-model="filterUserId"
          clearable
          :placeholder="t('用户ID')"
          style="width: 160px"
          @clear="loadData"
          @keyup.enter="loadData"
        />
      </el-form-item>
      <el-form-item :label="t('操作类型')">
        <el-select
          v-model="filterAction"
          clearable
          :placeholder="t('全部')"
          style="width: 140px"
          @change="handleFilter"
        >
          <el-option
            :label="t('全部')"
            value=""
          />
          <el-option
            :label="t('创建')"
            value="create"
          />
          <el-option
            :label="t('更新')"
            value="update"
          />
          <el-option
            :label="t('删除')"
            value="delete"
          />
          <el-option
            :label="t('登录')"
            value="login"
          />
        </el-select>
      </el-form-item>
      <el-form-item>
        <el-button
          type="primary"
          :icon="Search"
          @click="loadData"
        >{{ t('搜索') }}</el-button>
      </el-form-item>
    </el-form>
    <el-table
      v-loading="loading"
      :data="filteredData"
      stripe
      border
    >
      <el-table-column
        :label="t('操作人')"
        width="120"
        prop="operator"
      />
      <el-table-column
        :label="t('操作类型')"
        width="120"
      >
        <template #default="{ row }">
          <el-tag>{{ kindLabel(row.targetKind) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column
        :label="t('操作对象')"
        min-width="200"
        show-overflow-tooltip
        prop="targetId"
      />
      <el-table-column
        :label="t('详情')"
        min-width="200"
        show-overflow-tooltip
        prop="changeInfo"
      />
      <el-table-column
        :label="t('备注')"
        min-width="160"
        show-overflow-tooltip
        prop="note"
      />
      <el-table-column
        :label="t('时间')"
        width="180"
        prop="operateTime"
      />
    </el-table>
    <el-empty
      v-if="!loading && filteredData.length === 0"
      :description="t('暂无操作日志')"
    />
    <div style="margin-top: 16px; text-align: right">
      <el-pagination
        v-model:current-page="page"
        v-model:page-size="pageSize"
        :total="total"
        layout="total, prev, pager, next"
        @current-change="loadData"
      />
    </div>
  </div>
</template>
<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { Refresh, Search } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { logApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(false)
const tableData = ref<TableRecord[]>([])
const page = ref(1)
const pageSize = ref(20)
const total = ref(0)

// A18修复: 搜索筛选参数
const filterUserId = ref('')
const filterAction = ref('')

// 审计P1-18修复: bbs_operation_record 实体字段为 targetKind(int)，前端此前绑定的
// userId/target/detail/ip/createTime 均为不存在字段——即便后端有记录页面也全列空白。
const KIND_LABELS: Record<number, string> = {
  10: '用户',
  20: '内容',
  30: '二手',
  40: '跑腿',
  50: '结算模式',
  90: '反馈',
}
const kindLabel = (kind?: number) => {
  if (kind === undefined || kind === null) return t('操作')
  return KIND_LABELS[kind] || t('操作') + `#${kind}`
}

// FEAT-16: 筛选条件交给后端分页查询，避免只过滤当前页导致漏审计记录。
const filteredData = computed(() => tableData.value)

// P1修复: 筛选/页大小变化时重置到第一页
const handleFilter = () => { page.value = 1; loadData() }

const loadData = async () => {
  loading.value = true
  try {
    const res = await logApi.list({
      page: page.value,
      pageSize: pageSize.value,
      userId: filterUserId.value.trim() || undefined,
      action: filterAction.value || undefined,
    })
    // BUG-3修复: 后端返回 MyBatis-Plus Page 对象（{records,total}），已被 logApi 解包为 {list,total}；
    // 此处兼容数组（旧调用方/mock）与 Page 对象两种形态，total 取服务端总数而非本页条数
    const pageData = res as unknown as { records?: TableRecord[]; list?: TableRecord[]; total?: number } | TableRecord[] | null
    const list = Array.isArray(pageData)
      ? pageData
      : Array.isArray(pageData?.list)
        ? pageData.list
        : Array.isArray(pageData?.records)
          ? pageData.records
          : []
    tableData.value = list
    total.value = Array.isArray(pageData) ? list.length : (typeof pageData?.total === 'number' ? pageData.total : list.length)
  } catch { ElMessage.error(t('加载失败')) } finally { loading.value = false }
}

onMounted(loadData)
</script>
<style scoped>.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; } .page-header h2 { font-size: 24px; font-weight: 700; letter-spacing: -0.5px; }</style>
