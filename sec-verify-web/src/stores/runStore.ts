import { defineStore } from 'pinia'
import { ref, computed } from 'vue'
import { getRun, type RunDetail } from '@/api/runs'

/**
 * 核验任务状态管理
 * 管理当前 runId、步骤、任务详情、SSE 连接
 */
export const useRunStore = defineStore('run', () => {
  /* ---- 状态 ---- */
  const currentRunId = ref<number | null>(null)
  const currentStep = ref(1)
  const runDetail = ref<RunDetail | null>(null)
  const loading = ref(false)
  const logs = ref<string[]>([])

  /** SSE EventSource 实例 */
  let eventSource: EventSource | null = null

  /* ---- 计算属性 ---- */
  const statusText = computed(() => {
    const map: Record<string, string> = {
      uploading: '上传中',
      extracting: '提取中',
      extracted: '提取完成',
      ocr_running: 'OCR 识别中',
      ocr_done: 'OCR 完成',
      matching: '匹配判定中',
      completed: '已完成',
      failed: '失败',
    }
    return map[runDetail.value?.status ?? ''] ?? runDetail.value?.status ?? ''
  })

  const statusType = computed(() => {
    const map: Record<string, string> = {
      uploading: 'primary',
      extracting: 'warning',
      extracted: 'success',
      ocr_running: 'warning',
      ocr_done: 'success',
      matching: 'warning',
      completed: 'success',
      failed: 'danger',
    }
    return map[runDetail.value?.status ?? ''] ?? 'info'
  })

  /* ---- 操作 ---- */

  /** 加载任务详情 */
  async function fetchDetail(id: number) {
    loading.value = true
    try {
      const res = await getRun(id)
      runDetail.value = res.data.data
      currentRunId.value = id
      // 根据状态推断步骤
      inferStep()
    } finally {
      loading.value = false
    }
  }

  /** 根据任务状态推断当前步骤 */
  function inferStep() {
    const status = runDetail.value?.status
    if (!status) {
      currentStep.value = 1
      return
    }
    const stepMap: Record<string, number> = {
      uploading: 1,
      extracting: 2,
      extracted: 3,
      ocr_running: 4,
      ocr_done: 5,
      matching: 5,
      completed: 7,
      failed: currentStep.value,
    }
    currentStep.value = stepMap[status] ?? 1
  }

  /** 手动设置步骤 */
  function setStep(step: number) {
    currentStep.value = step
  }

  /** 连接 SSE 日志流 */
  function connectSSE(runId: number) {
    disconnectSSE()
    logs.value = []
    eventSource = new EventSource(`/api/v1/runs/${runId}/logs`)
    eventSource.onmessage = (event) => {
      logs.value.push(event.data)
      // 限制日志数量，避免内存溢出
      if (logs.value.length > 2000) {
        logs.value = logs.value.slice(-1500)
      }
    }
    eventSource.onerror = () => {
      // SSE 断开后自动关闭，不重连
      disconnectSSE()
    }
  }

  /** 断开 SSE */
  function disconnectSSE() {
    if (eventSource) {
      eventSource.close()
      eventSource = null
    }
  }

  /** 清空日志 */
  function clearLogs() {
    logs.value = []
  }

  /** 重置所有状态 */
  function $reset() {
    disconnectSSE()
    currentRunId.value = null
    currentStep.value = 1
    runDetail.value = null
    loading.value = false
    logs.value = []
  }

  return {
    currentRunId,
    currentStep,
    runDetail,
    loading,
    logs,
    statusText,
    statusType,
    fetchDetail,
    setStep,
    connectSSE,
    disconnectSSE,
    clearLogs,
    $reset,
  }
})
