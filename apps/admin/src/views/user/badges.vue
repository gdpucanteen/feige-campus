<template>
  <div class="badge-manage">
    <el-card>
      <template #header>
        <div class="badge-manage__header">
          <span>{{ t('勋章管理') }}</span>
          <div class="badge-manage__actions">
            <el-select v-model="filters.category" :placeholder="t('分类')" clearable style="width: 140px" @change="loadList">
              <el-option :label="t('全部')" value="" />
              <el-option :label="t('新人')" value="newcomer" />
              <el-option :label="t('活跃')" value="active" />
              <el-option :label="t('质量')" value="quality" />
              <el-option :label="t('社交')" value="social" />
              <el-option :label="t('活动')" value="event" />
            </el-select>
            <el-select v-model="filters.state" :placeholder="t('状态')" clearable style="width: 120px" @change="loadList">
              <el-option :label="t('全部')" :value="-1" />
              <el-option :label="t('启用')" :value="0" />
              <el-option :label="t('禁用')" :value="1" />
            </el-select>
            <el-button type="primary" @click="showDialog()">{{ t('新增勋章') }}</el-button>
          </div>
        </div>
      </template>

      <el-table v-loading="loading" :data="tableData" border>
        <el-table-column prop="name" :label="t('名称')" width="140" />
        <el-table-column prop="description" :label="t('描述')" min-width="200" show-overflow-tooltip />
        <el-table-column prop="category" :label="t('分类')" width="100">
          <template #default="{ row }">
            <el-tag size="small">{{ row.category }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="conditionType" :label="t('条件类型')" width="120" />
        <el-table-column prop="conditionValue" :label="t('条件值')" width="90" />
        <el-table-column prop="sortOrder" :label="t('排序')" width="70" />
        <el-table-column :label="t('状态')" width="80">
          <template #default="{ row }">
            <el-tag :type="row.state === 0 ? 'success' : 'danger'" size="small">
              {{ row.state === 0 ? t('启用') : t('禁用') }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('操作')" width="280" fixed="right">
          <template #default="{ row }">
            <el-button size="small" @click="showDialog(row as BadgeRow)">{{ t('编辑') }}</el-button>
            <el-button size="small" :type="row.state === 0 ? 'warning' : 'success'" @click="toggleState(row as BadgeRow)">
              {{ row.state === 0 ? t('禁用') : t('启用') }}
            </el-button>
            <el-button size="small" type="danger" @click="handleDelete(row as BadgeRow)">{{ t('删除') }}</el-button>
          </template>
        </el-table-column>
      </el-table>

      <div class="badge-manage__pagination">
        <el-pagination
          v-model:current-page="pagination.page"
          v-model:page-size="pagination.pageSize"
          :total="pagination.total"
          layout="total, prev, pager, next"
          @current-change="loadList"
        />
      </div>
    </el-card>

    <!-- 手动颁发区域 -->
    <el-card style="margin-top: 16px">
      <template #header>
        <span>{{ t('手动颁发/撤销勋章') }}</span>
      </template>
      <el-form :inline="true">
        <el-form-item :label="t('用户ID')">
          <el-input v-model="awardForm.userId" :placeholder="t('输入用户ID')" style="width: 240px" />
        </el-form-item>
        <el-form-item :label="t('勋章')">
          <el-select v-model="awardForm.badgeId" :placeholder="t('选择勋章')" style="width: 200px">
            <el-option v-for="b in allBadges" :key="b.id" :label="b.name" :value="b.id" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :loading="awarding" @click="handleAward">{{ t('颁发') }}</el-button>
          <el-button type="warning" :loading="revoking" @click="handleRevoke">{{ t('撤销') }}</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <!-- 编辑弹窗 -->
    <el-dialog v-model="dialogVisible" :title="editForm.id ? t('编辑勋章') : t('新增勋章')" width="500px">
      <el-form :model="editForm" label-width="90px">
        <el-form-item :label="t('名称')" required>
          <el-input v-model="editForm.name" :placeholder="t('勋章名称')" />
        </el-form-item>
        <el-form-item :label="t('描述')">
          <el-input v-model="editForm.description" type="textarea" :rows="2" :placeholder="t('勋章描述')" />
        </el-form-item>
        <el-form-item :label="t('图标URL')">
          <el-input v-model="editForm.iconUrl" :placeholder="t('图标URL（可选）')" />
        </el-form-item>
        <el-form-item :label="t('分类')" required>
          <el-select v-model="editForm.category" style="width: 100%">
            <el-option :label="t('新人')" value="newcomer" />
            <el-option :label="t('活跃')" value="active" />
            <el-option :label="t('质量')" value="quality" />
            <el-option :label="t('社交')" value="social" />
            <el-option :label="t('活动')" value="event" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('条件类型')" required>
          <el-select v-model="editForm.conditionType" style="width: 100%">
            <el-option :label="t('发帖数')" value="post_count" />
            <el-option :label="t('评论数')" value="comment_count" />
            <el-option :label="t('被赞数')" value="liked_count" />
            <el-option :label="t('签到天数')" value="signin_days" />
            <el-option :label="t('手动颁发')" value="manual" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="editForm.conditionType !== 'manual'" :label="t('条件阈值')">
          <el-input-number v-model="editForm.conditionValue" :min="0" />
        </el-form-item>
        <el-form-item :label="t('排序权重')">
          <el-input-number v-model="editForm.sortOrder" :min="0" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">{{ t('取消') }}</el-button>
        <el-button type="primary" :loading="saving" @click="handleSave">{{ t('保存') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { adminApi } from '@/api/modules'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()

interface BadgeRow {
  id: string
  name: string
  description: string | null
  iconUrl: string | null
  category: string
  conditionType: string
  conditionValue: number
  state: number
  sortOrder: number
}

const loading = ref(false)
const tableData = ref<BadgeRow[]>([])
const allBadges = ref<BadgeRow[]>([])

const filters = reactive({
  category: '',
  state: -1 as number,
})

const pagination = reactive({
  page: 1,
  pageSize: 20,
  total: 0,
})

const loadList = async () => {
  loading.value = true
  try {
    const res = await adminApi.getBadges({
      page: pagination.page,
      pageSize: pagination.pageSize,
      category: filters.category || undefined,
      state: filters.state === -1 ? undefined : filters.state,
    }) as unknown as { list: BadgeRow[]; total: number }
    tableData.value = res.list || []
    pagination.total = res.total || 0
  } catch {
    ElMessage.error(t('加载勋章列表失败'))
  } finally {
    loading.value = false
  }
}

// V6-R2-3: 后端全局 PaginationInnerInterceptor maxLimit=100 会把 pageSize>100 的请求
// 静默截为 100（HTTP 200 无告警），"pageSize=1000 一次拉全"是失效语义。
// 改为循环分页拉全：每页 100（≤maxLimit），按 hasMore 翻页追加，上限 10 页防接口异常时失控。
const BADGE_FETCH_PAGE_SIZE = 100
const BADGE_FETCH_MAX_PAGES = 10

const loadAllBadges = async () => {
  try {
    const acc: BadgeRow[] = []
    for (let page = 1; page <= BADGE_FETCH_MAX_PAGES; page++) {
      const res = await adminApi.getBadges({ page, pageSize: BADGE_FETCH_PAGE_SIZE, state: 0 }) as unknown as { list?: BadgeRow[]; hasMore?: boolean }
      const list = res.list || []
      acc.push(...list)
      if (list.length === 0 || !res.hasMore) break
    }
    allBadges.value = acc
  } catch { /* ignore */ }
}

// 编辑弹窗
const dialogVisible = ref(false)
// BUG-12修复: 保存防重复提交标志
const saving = ref(false)
const editForm = reactive({
  id: '',
  name: '',
  description: '',
  iconUrl: '',
  category: 'active',
  conditionType: 'post_count',
  conditionValue: 0,
  state: 0,
  sortOrder: 0,
})

const showDialog = (row?: BadgeRow) => {
  if (row) {
    Object.assign(editForm, {
      id: row.id,
      name: row.name,
      description: row.description || '',
      iconUrl: row.iconUrl || '',
      category: row.category,
      conditionType: row.conditionType,
      conditionValue: row.conditionValue,
      state: row.state,
      sortOrder: row.sortOrder,
    })
  } else {
    Object.assign(editForm, {
      id: '', name: '', description: '', iconUrl: '',
      category: 'active', conditionType: 'post_count',
      conditionValue: 0, state: 0, sortOrder: 0,
    })
  }
  dialogVisible.value = true
}

const handleSave = async () => {
  if (!editForm.name) {
    ElMessage.warning(t('请输入勋章名称'))
    return
  }
  // BUG-12修复: 防重复提交守卫（创建勋章双击会重复创建）
  if (saving.value) return
  saving.value = true
  try {
    if (editForm.id) {
      await adminApi.updateBadge(editForm.id, { ...editForm })
    } else {
      await adminApi.createBadge({ ...editForm })
    }
    ElMessage.success(t('保存成功'))
    dialogVisible.value = false
    loadList()
    loadAllBadges()
  } catch {
    ElMessage.error(t('保存失败'))
  } finally {
    saving.value = false
  }
}

const toggleState = async (row: BadgeRow) => {
  try {
    await adminApi.toggleBadgeState(row.id, row.state === 0 ? 1 : 0)
    ElMessage.success(t('状态已更新'))
    loadList()
  } catch {
    ElMessage.error(t('操作失败'))
  }
}

const handleDelete = async (row: BadgeRow) => {
  try {
    await ElMessageBox.confirm(t('确定删除勋章「{name}」吗？', { name: row.name }), t('提示'), { type: 'warning' })
    await adminApi.deleteBadge(row.id)
    ElMessage.success(t('删除成功'))
    loadList()
    loadAllBadges()
  } catch (e) {
    // BUG-15修复: 区分用户取消与接口真实失败（403/404/网络错误），删除失败必须暴露错误
    if (e !== 'cancel' && e !== 'close') ElMessage.error(t('删除失败'))
  }
}

// 手动颁发/撤销
const awardForm = reactive({
  userId: '',
  badgeId: '',
})

// BUG-12修复: 颁发/撤销防重复提交（后端 award 未承诺幂等，连点会重复颁发）
const awarding = ref(false)
const revoking = ref(false)

const handleAward = async () => {
  if (!awardForm.userId || !awardForm.badgeId) {
    ElMessage.warning(t('请填写用户ID和选择勋章'))
    return
  }
  if (awarding.value) return
  awarding.value = true
  try {
    await adminApi.awardBadge(awardForm.userId, awardForm.badgeId)
    ElMessage.success(t('勋章颁发成功'))
  } catch {
    ElMessage.error(t('颁发失败'))
  } finally {
    awarding.value = false
  }
}

const handleRevoke = async () => {
  if (!awardForm.userId || !awardForm.badgeId) {
    ElMessage.warning(t('请填写用户ID和选择勋章'))
    return
  }
  if (revoking.value) return
  revoking.value = true
  try {
    await ElMessageBox.confirm(t('确定撤销该用户的此勋章吗？'), t('提示'), { type: 'warning' })
    await adminApi.revokeBadge(awardForm.userId, awardForm.badgeId)
    ElMessage.success(t('勋章已撤销'))
  } catch (e) {
    // 同 BUG-15: 用户取消静默返回，真实失败给出提示
    if (e !== 'cancel' && e !== 'close') ElMessage.error(t('撤销失败'))
  } finally {
    revoking.value = false
  }
}

onMounted(() => {
  loadList()
  loadAllBadges()
})
</script>

<style scoped>
.badge-manage__header {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.badge-manage__actions {
  display: flex;
  gap: 8px;
}
.badge-manage__pagination {
  margin-top: 16px;
  display: flex;
  justify-content: flex-end;
}
</style>
