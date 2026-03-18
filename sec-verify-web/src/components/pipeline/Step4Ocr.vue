<script setup lang="ts">
import { ref, computed, onMounted, onUnmounted } from 'vue'
import {
  getAllSectionDetails,
  triggerOcr,
  getOcrStatus,
  getFileOcr,
  getFileContentUrl,
  type SectionDetail,
  type EvidenceFile,
  type OcrStatus,
  type OcrResult,
} from '@/api/runs'
import { useRunStore } from '@/stores/runStore'
import { ElMessage } from 'element-plus'

const props = defineProps<{ runId: number }>()
const store = useRunStore()

const sections = ref<SectionDetail[]>([])
const ocrStatus = ref<OcrStatus | null>(null)
const selectedFile = ref<EvidenceFile | null>(null)
const ocrResult = ref<OcrResult | null>(null)
const ocrLoading = ref(false)
const running = ref(false)
const loadingFiles = ref(false)

let pollTimer: ReturnType<typeof setInterval> | null = null

/** 需要隐藏的扩展名 */
const HIDDEN_EXTS = new Set(['.emf', '.wmf'])
function isHidden(ext: string | null) {
  return ext ? HIDDEN_EXTS.has(ext.toLowerCase()) : false
}
function isImage(f: EvidenceFile) {
  return f.fileType === 'image' && !isHidden(f.fileExtension)
}

/** 展开的章节 */
const expandedSections = ref<Set<string>>(new Set())
function toggleSection(sn: string) {
  if (expandedSections.value.has(sn)) expandedSections.value.delete(sn)
  else expandedSections.value.add(sn)
}

/** 按章节分组的图片文件（过滤 .emf/.wmf，只保留图片） */
const sectionImages = computed(() =>
  sections.value
    .map((d) => {
      const images = [
        ...d.directFiles.filter(isImage),
        ...d.archiveGroups.flatMap((ag) => ag.children.filter(isImage)),
      ]
      return { section: d.section, images }
    })
    .filter((s) => s.images.length > 0)
)

/** 图片文件总数 */
const totalImageCount = computed(() =>
  sectionImages.value.reduce((s, d) => s + d.images.length, 0)
)

/** OCR 进度百分比 */
const progressPercent = computed(() => {
  if (!ocrStatus.value || !ocrStatus.value.total) return 0
  const done = (ocrStatus.value.completed ?? 0) + (ocrStatus.value.failed ?? 0) + (ocrStatus.value.skipped ?? 0)
  return Math.round((done / ocrStatus.value.total) * 100)
})

onMounted(async () => {
  await loadFiles()
  await checkOcrStatus()
  if (ocrStatus.value?.status === 'ocr_running') {
    running.value = true
    startPolling()
  }
})

onUnmounted(() => {
  stopPolling()
})

async function loadFiles() {
  loadingFiles.value = true
  try {
    const res = await getAllSectionDetails(props.runId)
    sections.value = res.data.data
    // 默认展开有图片的章节
    for (const s of sectionImages.value) {
      expandedSections.value.add(s.section.sectionNumber)
    }
  } finally {
    loadingFiles.value = false
  }
}

async function checkOcrStatus() {
  try {
    const res = await getOcrStatus(props.runId)
    ocrStatus.value = res.data.data
  } catch {
    // 可能还没开始
  }
}

/** 触发 OCR */
async function handleOcr() {
  running.value = true
  try {
    await triggerOcr(props.runId)
    ElMessage.info('OCR 任务已启动')
    store.connectSSE(props.runId)
    startPolling()
  } catch {
    running.value = false
  }
}

function startPolling() {
  stopPolling()
  pollTimer = setInterval(async () => {
    await checkOcrStatus()
    const s = ocrStatus.value?.status
    if (s && s !== 'ocr_running') {
      stopPolling()
      store.disconnectSSE()
      running.value = false
      await store.fetchDetail(props.runId)
      if (s === 'ocr_done') {
        ElMessage.success('OCR 识别完成')
      }
    }
  }, 2000)
}

function stopPolling() {
  if (pollTimer) {
    clearInterval(pollTimer)
    pollTimer = null
  }
}

/** 选中文件，加载 OCR 结果 */
async function selectFile(file: EvidenceFile) {
  selectedFile.value = file
  ocrResult.value = null
  ocrLoading.value = true
  try {
    const res = await getFileOcr(props.runId, file.id)
    ocrResult.value = res.data.data
  } catch {
    // 可能还没 OCR
  } finally {
    ocrLoading.value = false
  }
}

const isDone = computed(() => {
  const s = ocrStatus.value?.status
  return s === 'ocr_done' || store.runDetail?.status === 'ocr_done' || store.runDetail?.status === 'matching' || store.runDetail?.status === 'completed'
})
</script>

<template>
  <el-card shadow="never" v-loading="loadingFiles">
    <template #header>
      <div style="display: flex; align-items: center; justify-content: space-between">
        <div style="display: flex; align-items: center; gap: 8px">
          <el-icon :size="20" color="#e6a23c"><Picture /></el-icon>
          <span style="font-weight: 600">OCR 识别</span>
        </div>
        <div style="display: flex; gap: 12px">
          <el-button @click="store.setStep(3)">上一步</el-button>
          <el-button type="primary" :loading="running" @click="handleOcr" :disabled="running">
            {{ running ? 'OCR 识别中...' : isDone ? '重新识别' : '开始 OCR' }}
          </el-button>
          <el-button v-if="isDone" type="success" @click="store.setStep(5)">
            下一步：匹配判定
          </el-button>
        </div>
      </div>
    </template>

    <!-- 进度条 -->
    <div v-if="ocrStatus" class="ocr-progress">
      <el-progress
        :percentage="progressPercent"
        :status="ocrStatus.status === 'ocr_done' ? 'success' : ocrStatus.status === 'failed' ? 'exception' : undefined"
        :stroke-width="16"
        style="margin-bottom: 12px"
      />
      <el-descriptions :column="4" border size="small">
        <el-descriptions-item label="总数">{{ ocrStatus.total ?? '-' }}</el-descriptions-item>
        <el-descriptions-item label="已完成">{{ ocrStatus.completed ?? '-' }}</el-descriptions-item>
        <el-descriptions-item label="失败">{{ ocrStatus.failed ?? '-' }}</el-descriptions-item>
        <el-descriptions-item label="跳过">{{ ocrStatus.skipped ?? '-' }}</el-descriptions-item>
      </el-descriptions>
    </div>

    <!-- 三栏布局 -->
    <el-row :gutter="16" class="ocr-layout" style="margin-top: 20px">
      <!-- 左：按章节分组的文件列表 -->
      <el-col :span="6">
        <div class="panel">
          <div class="panel-title">
            图片文件（{{ sectionImages.length }} 个章节 / {{ totalImageCount }} 个）
          </div>
          <div class="file-list">
            <div v-for="group in sectionImages" :key="group.section.id" class="section-group">
              <!-- 章节头 -->
              <div class="section-header" @click="toggleSection(group.section.sectionNumber)">
                <el-icon class="toggle-icon" :class="{ expanded: expandedSections.has(group.section.sectionNumber) }">
                  <ArrowRight />
                </el-icon>
                <span class="section-number">{{ group.section.sectionNumber }}</span>
                <span class="section-title">{{ group.section.sectionTitle }}</span>
                <el-tag size="small" type="info" style="margin-left: auto; flex-shrink: 0">{{ group.images.length }}</el-tag>
              </div>
              <!-- 章节下的文件 -->
              <div v-if="expandedSections.has(group.section.sectionNumber)" class="section-files">
                <div
                  v-for="file in group.images"
                  :key="file.id"
                  class="file-item"
                  :class="{ active: selectedFile?.id === file.id }"
                  @click="selectFile(file)"
                >
                  <el-icon :size="14" color="#409eff"><Picture /></el-icon>
                  <span class="file-item-name">{{ file.fileName }}</span>
                </div>
              </div>
            </div>
            <el-empty v-if="sectionImages.length === 0" description="无图片文件" :image-size="60" />
          </div>
        </div>
      </el-col>

      <!-- 中：图片预览 -->
      <el-col :span="10">
        <div class="panel">
          <div class="panel-title">图片预览</div>
          <div class="preview-area">
            <img
              v-if="selectedFile"
              :src="getFileContentUrl(props.runId, selectedFile.id)"
              :alt="selectedFile.fileName"
              style="max-width: 100%; max-height: 500px"
            />
            <el-empty v-else description="点击左侧文件查看预览" :image-size="80" />
          </div>
        </div>
      </el-col>

      <!-- 右：OCR 文本 -->
      <el-col :span="8">
        <div class="panel">
          <div class="panel-title">OCR 结果</div>
          <div class="ocr-text-area" v-loading="ocrLoading">
            <template v-if="ocrResult">
              <div v-if="ocrResult.status === 'done'" class="ocr-text">
                <div v-if="ocrResult.confidence" class="ocr-confidence">
                  置信度: {{ (ocrResult.confidence * 100).toFixed(1) }}%
                </div>
                <pre>{{ ocrResult.ocrText || '（无文本）' }}</pre>
              </div>
              <div v-else-if="ocrResult.status === 'skipped'" style="color: #909399; padding: 20px">
                已跳过：{{ ocrResult.skipReason ?? '非图片文件' }}
              </div>
              <div v-else-if="ocrResult.status === 'failed'" style="color: #f56c6c; padding: 20px">
                识别失败
              </div>
              <div v-else style="color: #e6a23c; padding: 20px">
                状态：{{ ocrResult.status }}
              </div>
            </template>
            <el-empty v-else-if="!selectedFile" description="请先选择文件" :image-size="60" />
            <el-empty v-else description="暂无 OCR 结果" :image-size="60" />
          </div>
        </div>
      </el-col>
    </el-row>
  </el-card>
</template>

<style scoped>
.ocr-progress {
  margin-bottom: 16px;
}

.panel {
  border: 1px solid #ebeef5;
  border-radius: 8px;
  overflow: hidden;
  height: 560px;
  display: flex;
  flex-direction: column;
}

.panel-title {
  padding: 10px 14px;
  font-weight: 600;
  font-size: 13px;
  color: #606266;
  background: #fafafa;
  border-bottom: 1px solid #ebeef5;
}

.file-list {
  flex: 1;
  overflow-y: auto;
  padding: 4px;
}

/* 章节分组 */
.section-group {
  margin-bottom: 2px;
}

.section-header {
  display: flex;
  align-items: center;
  gap: 4px;
  padding: 6px 8px;
  cursor: pointer;
  user-select: none;
  border-radius: 4px;
  font-size: 12px;
  color: #606266;
  transition: background 0.15s;
}

.section-header:hover {
  background: #f0f7ff;
}

.toggle-icon {
  transition: transform 0.2s;
  color: #909399;
  font-size: 12px;
  flex-shrink: 0;
}

.toggle-icon.expanded {
  transform: rotate(90deg);
}

.section-number {
  font-weight: 700;
  color: #409eff;
  font-size: 12px;
  flex-shrink: 0;
}

.section-title {
  font-weight: 500;
  font-size: 12px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.section-files {
  padding-left: 12px;
}

.file-item {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 5px 8px;
  border-radius: 4px;
  cursor: pointer;
  font-size: 12px;
  color: #606266;
  transition: all 0.15s;
}

.file-item:hover {
  background: #ecf5ff;
}

.file-item.active {
  background: #409eff;
  color: #fff;
}

.file-item.active .el-icon {
  color: #fff !important;
}

.file-item-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.preview-area {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 16px;
  overflow: auto;
}

.ocr-text-area {
  flex: 1;
  overflow-y: auto;
  padding: 12px;
}

.ocr-text pre {
  white-space: pre-wrap;
  word-break: break-all;
  font-size: 13px;
  line-height: 1.8;
  color: #303133;
}

.ocr-confidence {
  font-size: 12px;
  color: #67c23a;
  margin-bottom: 8px;
  font-weight: 500;
}
</style>
