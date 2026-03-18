<script setup lang="ts">
import { ref, onMounted, onUnmounted, nextTick } from 'vue'
import {
  triggerExtract,
  getExtractStatus,
  getSections,
  type ExtractStatus,
  type ChapterSection,
} from '@/api/runs'
import { useRunStore } from '@/stores/runStore'
import { ElMessage } from 'element-plus'

const props = defineProps<{ runId: number }>()
const store = useRunStore()

const extracting = ref(false)
const status = ref<ExtractStatus | null>(null)
const sections = ref<ChapterSection[]>([])
const logContainer = ref<HTMLDivElement | null>(null)

let pollTimer: ReturnType<typeof setInterval> | null = null

onMounted(async () => {
  await checkStatus()
  // 如果正在提取，自动开始轮询和 SSE
  if (status.value?.status === 'extracting') {
    startPolling()
    store.connectSSE(props.runId)
    extracting.value = true
  }
})

onUnmounted(() => {
  stopPolling()
})

async function checkStatus() {
  try {
    const res = await getExtractStatus(props.runId)
    status.value = res.data.data
    if (status.value?.status === 'extracted' || status.value?.status === 'ocr_running') {
      await loadSections()
    }
  } catch {
    // 可能还没开始提取
  }
}

/** 触发提取 */
async function handleExtract() {
  extracting.value = true
  store.clearLogs()
  store.connectSSE(props.runId)

  try {
    await triggerExtract(props.runId)
    ElMessage.info('提取任务已启动')
    startPolling()
  } catch {
    extracting.value = false
    store.disconnectSSE()
  }
}

/** 轮询提取状态 */
function startPolling() {
  stopPolling()
  pollTimer = setInterval(async () => {
    try {
      const res = await getExtractStatus(props.runId)
      status.value = res.data.data
      const s = status.value?.status
      if (s && s !== 'extracting') {
        stopPolling()
        store.disconnectSSE()
        extracting.value = false
        await store.fetchDetail(props.runId)
        if (s === 'extracted') {
          await loadSections()
          ElMessage.success('证据提取完成')
        } else if (s === 'failed') {
          ElMessage.error(status.value?.message ?? '提取失败')
        }
      }
    } catch {
      // 忽略轮询异常
    }
  }, 2000)
}

function stopPolling() {
  if (pollTimer) {
    clearInterval(pollTimer)
    pollTimer = null
  }
}

async function loadSections() {
  try {
    const res = await getSections(props.runId)
    sections.value = res.data.data
  } catch {
    // 忽略
  }
}

/** 自动滚动日志到底部 */
function scrollToBottom() {
  nextTick(() => {
    if (logContainer.value) {
      logContainer.value.scrollTop = logContainer.value.scrollHeight
    }
  })
}

// 监听日志变化滚动
import { watch } from 'vue'
watch(() => store.logs.length, () => {
  scrollToBottom()
})

const isDone = ref(false)
watch(
  () => status.value?.status,
  (val) => {
    isDone.value = val === 'extracted' || val === 'ocr_running' || val === 'ocr_done' || val === 'matching' || val === 'completed'
  },
  { immediate: true },
)
</script>

<template>
  <div>
    <el-card shadow="never">
      <template #header>
        <div style="display: flex; align-items: center; justify-content: space-between">
          <div style="display: flex; align-items: center; gap: 8px">
            <el-icon :size="20" color="#e6a23c"><MagicStick /></el-icon>
            <span style="font-weight: 600">证据提取</span>
          </div>
          <div style="display: flex; gap: 12px">
            <el-button
              type="primary"
              :loading="extracting"
              :disabled="extracting"
              @click="handleExtract"
            >
              {{ extracting ? '提取中...' : isDone ? '重新提取' : '开始提取' }}
            </el-button>
            <el-button
              v-if="isDone"
              type="success"
              @click="store.setStep(3)"
            >
              下一步：文件浏览
            </el-button>
          </div>
        </div>
      </template>

      <!-- 状态信息 -->
      <div v-if="status" class="status-bar">
        <el-descriptions :column="4" border size="small">
          <el-descriptions-item label="状态">
            <el-tag
              :type="status.status === 'extracted' ? 'success' : status.status === 'failed' ? 'danger' : 'warning'"
              size="small"
            >
              {{ status.status === 'extracting' ? '提取中' : status.status === 'extracted' ? '已完成' : status.status === 'failed' ? '失败' : status.status }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="章节数">
            {{ status.totalSections ?? '-' }}
          </el-descriptions-item>
          <el-descriptions-item label="文件数">
            {{ status.totalFiles ?? '-' }}
          </el-descriptions-item>
          <el-descriptions-item label="消息">
            {{ status.message ?? '-' }}
          </el-descriptions-item>
        </el-descriptions>
      </div>

      <!-- 实时日志 -->
      <div v-if="store.logs.length > 0 || extracting" class="log-section">
        <h4 style="margin-bottom: 8px; color: #606266">实时日志</h4>
        <div ref="logContainer" class="log-console">
          <div v-for="(line, idx) in store.logs" :key="idx" class="log-line">
            {{ line }}
          </div>
          <div v-if="extracting && store.logs.length === 0" class="log-line" style="color: #6a9955">
            等待日志输出...
          </div>
        </div>
      </div>

      <!-- 章节树 -->
      <div v-if="sections.length > 0" class="section-tree">
        <h4 style="margin-bottom: 12px; color: #606266">章节结构</h4>
        <el-table :data="sections" stripe size="small">
          <el-table-column prop="sectionNumber" label="编号" width="120" />
          <el-table-column prop="sectionTitle" label="章节标题" min-width="300" />
          <el-table-column prop="evidenceCount" label="证据文件数" width="120" align="center">
            <template #default="{ row }">
              <el-tag size="small" type="info">{{ row.evidenceCount }}</el-tag>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </el-card>
  </div>
</template>

<style scoped>
.status-bar {
  margin-bottom: 20px;
}

.log-section {
  margin-top: 20px;
}

.section-tree {
  margin-top: 24px;
}
</style>
