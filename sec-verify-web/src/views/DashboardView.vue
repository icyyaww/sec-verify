<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { listRuns, createRun, type RunDetail } from '@/api/runs'
import { ElMessage, ElMessageBox } from 'element-plus'

const router = useRouter()
const runs = ref<RunDetail[]>([])
const total = ref(0)
const loading = ref(false)

/** 统计数据 */
const totalRuns = computed(() => total.value)
const avgPassRate = computed(() => {
  const completed = runs.value.filter(r => r.passRate !== null)
  if (completed.length === 0) return 0
  const sum = completed.reduce((acc, r) => acc + (r.passRate ?? 0), 0)
  return Math.round((sum / completed.length) * 100) / 100
})
const completedCount = computed(() =>
  runs.value.filter(r => r.status === 'completed').length,
)
const runningCount = computed(() =>
  runs.value.filter(r => !['completed', 'failed'].includes(r.status)).length,
)

/** 最近任务（取前5） */
const recentRuns = computed(() => runs.value.slice(0, 5))

onMounted(async () => {
  await fetchRuns()
})

async function fetchRuns() {
  loading.value = true
  try {
    const res = await listRuns(1, 20)
    runs.value = res.data.data.records
    total.value = res.data.data.total
  } finally {
    loading.value = false
  }
}

/** 新建核验任务 */
async function handleCreate() {
  try {
    const { value } = await ElMessageBox.prompt('请输入任务名称', '新建核验任务', {
      confirmButtonText: '创建',
      cancelButtonText: '取消',
      inputPattern: /^.{1,100}$/,
      inputErrorMessage: '任务名称不能为空，且不超过100个字符',
    })
    const res = await createRun(value)
    ElMessage.success('任务创建成功')
    router.push(`/pipeline/${res.data.data.id}`)
  } catch {
    // 用户取消
  }
}

/** 状态标签类型映射 */
function statusTagType(status: string) {
  const map: Record<string, string> = {
    uploading: '',
    extracting: 'warning',
    extracted: 'success',
    ocr_running: 'warning',
    ocr_done: 'success',
    matching: 'warning',
    completed: 'success',
    failed: 'danger',
  }
  return (map[status] ?? 'info') as '' | 'success' | 'warning' | 'danger' | 'info'
}

function statusLabel(status: string) {
  const map: Record<string, string> = {
    uploading: '上传中',
    extracting: '提取中',
    extracted: '已提取',
    ocr_running: 'OCR中',
    ocr_done: 'OCR完成',
    matching: '匹配中',
    completed: '已完成',
    failed: '失败',
  }
  return map[status] ?? status
}

function formatDate(d: string | null) {
  if (!d) return '-'
  return new Date(d).toLocaleString('zh-CN')
}
</script>

<template>
  <div class="dashboard">
    <!-- 标题栏 -->
    <div class="dash-header">
      <h2>工作台</h2>
      <el-button type="primary" size="large" @click="handleCreate">
        <el-icon><Plus /></el-icon>
        <span>新建核验任务</span>
      </el-button>
    </div>

    <!-- 统计卡片 -->
    <el-row :gutter="20" class="stat-row">
      <el-col :span="6">
        <el-card shadow="hover" class="stat-card">
          <div class="stat-icon" style="background: #ecf5ff; color: #409eff">
            <el-icon :size="28"><Folder /></el-icon>
          </div>
          <div class="stat-info">
            <div class="stat-value">{{ totalRuns }}</div>
            <div class="stat-label">总任务数</div>
          </div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover" class="stat-card">
          <div class="stat-icon" style="background: #f0f9eb; color: #67c23a">
            <el-icon :size="28"><CircleCheck /></el-icon>
          </div>
          <div class="stat-info">
            <div class="stat-value">{{ completedCount }}</div>
            <div class="stat-label">已完成</div>
          </div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover" class="stat-card">
          <div class="stat-icon" style="background: #fdf6ec; color: #e6a23c">
            <el-icon :size="28"><Loading /></el-icon>
          </div>
          <div class="stat-info">
            <div class="stat-value">{{ runningCount }}</div>
            <div class="stat-label">进行中</div>
          </div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover" class="stat-card">
          <div class="stat-icon" style="background: #ecf5ff; color: #409eff">
            <el-icon :size="28"><TrendCharts /></el-icon>
          </div>
          <div class="stat-info">
            <div class="stat-value">{{ avgPassRate }}%</div>
            <div class="stat-label">平均通过率</div>
          </div>
        </el-card>
      </el-col>
    </el-row>

    <!-- 最近任务 -->
    <el-card shadow="never" class="recent-card">
      <template #header>
        <div class="card-header">
          <span>最近任务</span>
          <router-link to="/history" class="view-all">
            查看全部 <el-icon><ArrowRight /></el-icon>
          </router-link>
        </div>
      </template>
      <el-table :data="recentRuns" v-loading="loading" stripe>
        <el-table-column prop="name" label="任务名称" min-width="200" />
        <el-table-column label="状态" width="120">
          <template #default="{ row }">
            <el-tag :type="statusTagType(row.status)" size="small">
              {{ statusLabel(row.status) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="通过率" width="100">
          <template #default="{ row }">
            {{ row.passRate !== null ? row.passRate + '%' : '-' }}
          </template>
        </el-table-column>
        <el-table-column label="创建时间" width="180">
          <template #default="{ row }">
            {{ formatDate(row.createdAt) }}
          </template>
        </el-table-column>
        <el-table-column label="操作" width="100" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="router.push(`/pipeline/${row.id}`)">
              查看
            </el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>
  </div>
</template>

<style scoped>
.dashboard {
  max-width: 1200px;
}

.dash-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 24px;
}

.dash-header h2 {
  font-size: 22px;
  font-weight: 600;
}

.stat-row {
  margin-bottom: 24px;
}

.stat-card {
  cursor: default;
}

.stat-card :deep(.el-card__body) {
  display: flex;
  align-items: center;
  gap: 16px;
  padding: 20px;
}

.stat-icon {
  width: 56px;
  height: 56px;
  border-radius: 12px;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.stat-value {
  font-size: 28px;
  font-weight: 700;
  line-height: 1.2;
  color: #303133;
}

.stat-label {
  font-size: 13px;
  color: #909399;
  margin-top: 4px;
}

.recent-card {
  margin-bottom: 24px;
}

.card-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-weight: 600;
}

.view-all {
  font-size: 13px;
  font-weight: 400;
  color: #409eff;
  text-decoration: none;
  display: flex;
  align-items: center;
  gap: 4px;
}

.view-all:hover {
  text-decoration: underline;
}
</style>
