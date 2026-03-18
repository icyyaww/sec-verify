<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { listRuns, deleteRun, type RunDetail } from '@/api/runs'
import { ElMessage, ElMessageBox } from 'element-plus'

const router = useRouter()
const tableData = ref<RunDetail[]>([])
const total = ref(0)
const pageNum = ref(1)
const pageSize = ref(10)
const loading = ref(false)

onMounted(() => {
  fetchData()
})

async function fetchData() {
  loading.value = true
  try {
    const res = await listRuns(pageNum.value, pageSize.value)
    tableData.value = res.data.data.records
    total.value = res.data.data.total
  } finally {
    loading.value = false
  }
}

function handlePageChange(page: number) {
  pageNum.value = page
  fetchData()
}

function handleSizeChange(size: number) {
  pageSize.value = size
  pageNum.value = 1
  fetchData()
}

async function handleDelete(row: RunDetail) {
  try {
    await ElMessageBox.confirm(
      `确定删除任务「${row.name}」吗？此操作不可恢复。`,
      '删除确认',
      { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' },
    )
    await deleteRun(row.id)
    ElMessage.success('删除成功')
    fetchData()
  } catch {
    // 用户取消
  }
}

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

function formatSize(bytes: number | null) {
  if (!bytes) return '-'
  if (bytes < 1024) return bytes + ' B'
  if (bytes < 1048576) return (bytes / 1024).toFixed(1) + ' KB'
  return (bytes / 1048576).toFixed(1) + ' MB'
}
</script>

<template>
  <div class="history">
    <div class="history-header">
      <h2>历史记录</h2>
    </div>

    <el-card shadow="never">
      <el-table :data="tableData" v-loading="loading" stripe style="width: 100%">
        <el-table-column prop="name" label="任务名称" min-width="180" show-overflow-tooltip />
        <el-table-column label="状态" width="110" align="center">
          <template #default="{ row }">
            <el-tag :type="statusTagType(row.status)" size="small">
              {{ statusLabel(row.status) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="通过率" width="100" align="center">
          <template #default="{ row }">
            <span v-if="row.passRate !== null" :style="{ color: row.passRate >= 80 ? '#67c23a' : '#f56c6c', fontWeight: 600 }">
              {{ row.passRate }}%
            </span>
            <span v-else style="color: #c0c4cc">-</span>
          </template>
        </el-table-column>
        <el-table-column label="DOCX 文件" width="180" show-overflow-tooltip>
          <template #default="{ row }">
            <div v-if="row.docxOriginalName">
              <div>{{ row.docxOriginalName }}</div>
              <div style="font-size: 12px; color: #909399">{{ formatSize(row.docxFileSize) }}</div>
            </div>
            <span v-else style="color: #c0c4cc">未上传</span>
          </template>
        </el-table-column>
        <el-table-column label="创建时间" width="180">
          <template #default="{ row }">
            {{ formatDate(row.createdAt) }}
          </template>
        </el-table-column>
        <el-table-column label="操作" width="140" fixed="right" align="center">
          <template #default="{ row }">
            <el-button link type="primary" @click="router.push(`/pipeline/${row.id}`)">
              <el-icon><View /></el-icon> 查看
            </el-button>
            <el-button link type="danger" @click="handleDelete(row)">
              <el-icon><Delete /></el-icon> 删除
            </el-button>
          </template>
        </el-table-column>
      </el-table>

      <div class="pagination-wrap">
        <el-pagination
          v-model:current-page="pageNum"
          v-model:page-size="pageSize"
          :total="total"
          :page-sizes="[10, 20, 50]"
          layout="total, sizes, prev, pager, next, jumper"
          @current-change="handlePageChange"
          @size-change="handleSizeChange"
        />
      </div>
    </el-card>
  </div>
</template>

<style scoped>
.history-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 20px;
}

.history-header h2 {
  font-size: 22px;
  font-weight: 600;
}

.pagination-wrap {
  display: flex;
  justify-content: flex-end;
  padding-top: 16px;
}
</style>
