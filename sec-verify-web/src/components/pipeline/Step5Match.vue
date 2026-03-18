<script setup lang="ts">
import { ref, computed, onMounted, onUnmounted } from 'vue'
import {
  triggerMatch,
  getMatchResults,
  getRequirements,
  getMatchResultFiles,
  updateMatchVerdict,
  getFileContentUrl,
  type MatchResult,
  type RequirementItem,
  type EvidenceFile,
} from '@/api/runs'
import { useRunStore } from '@/stores/runStore'
import { ElMessage, ElMessageBox } from 'element-plus'

const props = defineProps<{ runId: number }>()
const store = useRunStore()

const requirements = ref<RequirementItem[]>([])
const matchResults = ref<MatchResult[]>([])
const loading = ref(false)
const matching = ref(false)

/** 展开行的文件缓存: resultId -> EvidenceFile[] */
const expandedFiles = ref<Record<number, EvidenceFile[]>>({})
const expandLoading = ref<Record<number, boolean>>({})
/** 展开的压缩包: archiveId -> boolean */
const expandedArchives = ref<Set<number>>(new Set())

/** 图片预览 */
const previewVisible = ref(false)
const previewUrl = ref('')
const previewName = ref('')

let pollTimer: ReturnType<typeof setInterval> | null = null

/** 需要隐藏的扩展名 */
const HIDDEN_EXTS = new Set(['.emf', '.wmf'])
function isHidden(ext: string | null) {
  return ext ? HIDDEN_EXTS.has(('.' + ext).toLowerCase()) || HIDDEN_EXTS.has(ext.toLowerCase()) : false
}

/** 统计（考虑人工覆盖） */
const passCount = computed(() =>
  matchResults.value.filter((r) => effectiveVerdict(r) === 'PASS').length,
)
const failCount = computed(() =>
  matchResults.value.filter((r) => effectiveVerdict(r) === 'FAIL').length,
)
const passRate = computed(() => {
  if (matchResults.value.length === 0) return 0
  return Math.round((passCount.value / matchResults.value.length) * 10000) / 100
})

/** 获取生效的判定结果（人工优先） */
function effectiveVerdict(row: MatchResult): string {
  return row.manualVerdict || row.verdict
}

/** 表格数据：合并需求+结果 */
const tableData = computed(() => {
  return matchResults.value.map((mr) => {
    const req = requirements.value.find((r) => r.id === mr.requirementId)
    return {
      ...mr,
      reqCode: req?.reqCode ?? '-',
      reqName: req?.reqName ?? '-',
      category: req?.category ?? '-',
    }
  })
})

const isDone = computed(() => {
  const s = store.runDetail?.status
  return s === 'completed' || matchResults.value.length > 0
})

onMounted(async () => {
  await loadData()
  if (store.runDetail?.status === 'matching') {
    matching.value = true
    startPolling()
  }
})

onUnmounted(() => {
  stopPolling()
})

async function loadData() {
  loading.value = true
  try {
    const [reqRes, matchRes] = await Promise.all([
      getRequirements(props.runId),
      getMatchResults(props.runId).catch(() => ({ data: { data: [] } })),
    ])
    requirements.value = reqRes.data.data
    matchResults.value = matchRes.data.data
  } finally {
    loading.value = false
  }
}

/** 触发匹配 */
async function handleMatch() {
  matching.value = true
  try {
    await triggerMatch(props.runId)
    ElMessage.info('匹配任务已启动')
    store.connectSSE(props.runId)
    startPolling()
  } catch {
    matching.value = false
  }
}

function startPolling() {
  stopPolling()
  pollTimer = setInterval(async () => {
    await store.fetchDetail(props.runId)
    const s = store.runDetail?.status
    if (s && s !== 'matching') {
      stopPolling()
      store.disconnectSSE()
      matching.value = false
      await loadData()
      if (s === 'completed') {
        ElMessage.success('匹配判定完成')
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

/** 展开行：加载对应章节文件 */
async function handleExpand(row: any, expanded: any[]) {
  const isExpanding = expanded.some((r: any) => r.id === row.id)
  if (!isExpanding) return
  if (expandedFiles.value[row.id]) return

  expandLoading.value[row.id] = true
  try {
    const res = await getMatchResultFiles(props.runId, row.id)
    expandedFiles.value[row.id] = res.data.data
  } catch {
    expandedFiles.value[row.id] = []
  } finally {
    expandLoading.value[row.id] = false
  }
}

/** 从扁平文件列表构建分组：直接文件 + 压缩包组 */
interface ArchiveGroup {
  archive: EvidenceFile
  children: EvidenceFile[]
}

function getDirectFiles(resultId: number): EvidenceFile[] {
  const files = expandedFiles.value[resultId] || []
  return files.filter(
    (f) => !f.parentFileId && f.fileType !== 'archive' && !isHidden(f.fileExtension),
  )
}

function getArchiveGroups(resultId: number): ArchiveGroup[] {
  const files = expandedFiles.value[resultId] || []
  const archives = files.filter((f) => f.fileType === 'archive')
  return archives.map((archive) => ({
    archive,
    children: files.filter(
      (f) => f.parentFileId === archive.id && !isHidden(f.fileExtension),
    ),
  }))
}

function getVisibleFileCount(resultId: number): number {
  const direct = getDirectFiles(resultId)
  const groups = getArchiveGroups(resultId)
  return direct.length + groups.reduce((s, g) => s + g.children.length, 0)
}

function toggleArchive(id: number) {
  if (expandedArchives.value.has(id)) {
    expandedArchives.value.delete(id)
  } else {
    expandedArchives.value.add(id)
  }
}

function isImage(ext: string | null) {
  if (!ext) return false
  const e = ext.toLowerCase().replace(/^\./, '')
  return ['png', 'jpg', 'jpeg', 'gif', 'bmp'].includes(e)
}

function handlePreview(file: EvidenceFile) {
  if (isImage(file.fileExtension)) {
    previewUrl.value = getFileContentUrl(props.runId, file.id)
    previewName.value = file.fileName
    previewVisible.value = true
  }
}

function formatSize(bytes: number | null) {
  if (!bytes) return '-'
  if (bytes < 1024) return bytes + ' B'
  if (bytes < 1048576) return (bytes / 1024).toFixed(1) + ' KB'
  return (bytes / 1048576).toFixed(1) + ' MB'
}

function fileTypeTag(type: string) {
  switch (type) {
    case 'image': return { label: '图片', color: '#409eff' }
    case 'table': return { label: '表格', color: '#67c23a' }
    case 'archive': return { label: '压缩包', color: '#e6a23c' }
    default: return { label: type, color: '#909399' }
  }
}

/** 人工修改判定 */
async function handleManualVerdict(row: any, newVerdict: string) {
  const label = newVerdict === 'PASS' ? '通过' : '未通过'
  try {
    const { value: reason } = await ElMessageBox.prompt(
      `确认将「${row.category}」手动改为「${label}」？请输入原因：`,
      '人工修改判定',
      {
        confirmButtonText: '确认',
        cancelButtonText: '取消',
        inputPlaceholder: '请输入修改原因',
        inputValidator: (val: string) => (val && val.trim() ? true : '请输入原因'),
      },
    )
    await updateMatchVerdict(props.runId, row.id, newVerdict, reason)
    ElMessage.success('判定已修改')
    await loadData()
    await store.fetchDetail(props.runId)
  } catch {
    // 取消
  }
}
</script>

<template>
  <el-card shadow="never" v-loading="loading">
    <template #header>
      <div style="display: flex; align-items: center; justify-content: space-between">
        <div style="display: flex; align-items: center; gap: 8px">
          <el-icon :size="20" color="#67c23a"><Select /></el-icon>
          <span style="font-weight: 600">匹配判定</span>
        </div>
        <div style="display: flex; gap: 12px">
          <el-button @click="store.setStep(4)">上一步</el-button>
          <el-button type="primary" :loading="matching" @click="handleMatch" :disabled="matching">
            {{ matching ? '匹配中...' : isDone ? '重新匹配' : '开始匹配' }}
          </el-button>
          <el-button v-if="isDone" type="success" @click="store.setStep(6)">
            下一步：证据链
          </el-button>
        </div>
      </div>
    </template>

    <!-- 统计卡片 -->
    <el-row :gutter="16" v-if="matchResults.length > 0" style="margin-bottom: 20px">
      <el-col :span="8">
        <el-card shadow="hover" class="mini-stat" style="border-left: 4px solid #67c23a">
          <div class="mini-stat-value" style="color: #67c23a">{{ passCount }}</div>
          <div class="mini-stat-label">通过</div>
        </el-card>
      </el-col>
      <el-col :span="8">
        <el-card shadow="hover" class="mini-stat" style="border-left: 4px solid #f56c6c">
          <div class="mini-stat-value" style="color: #f56c6c">{{ failCount }}</div>
          <div class="mini-stat-label">未通过</div>
        </el-card>
      </el-col>
      <el-col :span="8">
        <el-card shadow="hover" class="mini-stat" style="border-left: 4px solid #409eff">
          <div class="mini-stat-value" style="color: #409eff">{{ passRate }}%</div>
          <div class="mini-stat-label">通过率</div>
        </el-card>
      </el-col>
    </el-row>

    <!-- 结果表格（带展开行） -->
    <el-table
      v-if="tableData.length > 0"
      :data="tableData"
      stripe
      border
      row-key="id"
      @expand-change="handleExpand"
    >
      <!-- 展开行：与 Step3Files 一致的文件浏览区 -->
      <el-table-column type="expand">
        <template #default="{ row }">
          <div class="expand-content">
            <!-- 加载中 -->
            <div v-if="expandLoading[row.id]" style="padding: 20px; text-align: center">
              <el-icon class="is-loading"><Loading /></el-icon>
              <span style="margin-left: 8px; color: #909399">加载文件中...</span>
            </div>

            <div v-else-if="expandedFiles[row.id]">
              <div class="expand-header">
                <el-icon color="#409eff"><FolderOpened /></el-icon>
                <span>对应章节证据文件</span>
                <el-tag size="small" type="info">{{ getVisibleFileCount(row.id) }} 个文件</el-tag>
                <el-tag v-if="getArchiveGroups(row.id).length > 0" size="small" type="warning" style="margin-left: 4px">
                  {{ getArchiveGroups(row.id).length }} 个压缩包
                </el-tag>
              </div>

              <!-- 直接文件 -->
              <div v-if="getDirectFiles(row.id).length > 0" class="file-group">
                <div class="file-table">
                  <div
                    v-for="file in getDirectFiles(row.id)"
                    :key="file.id"
                    class="file-row"
                    :class="{ clickable: isImage(file.fileExtension) }"
                    @click="handlePreview(file)"
                  >
                    <span class="file-type-dot" :style="{ background: fileTypeTag(file.fileType).color }"></span>
                    <span class="file-name" :title="file.fileName">{{ file.fileName }}</span>
                    <el-tag size="small" :color="fileTypeTag(file.fileType).color" effect="dark" style="color: #fff; border: none; font-size: 11px">
                      {{ fileTypeTag(file.fileType).label }}
                    </el-tag>
                    <span class="file-size">{{ formatSize(file.fileSize) }}</span>
                    <el-icon v-if="isImage(file.fileExtension)" :size="14" color="#409eff"><ZoomIn /></el-icon>
                  </div>
                </div>
              </div>

              <!-- 压缩包分组 -->
              <div
                v-for="ag in getArchiveGroups(row.id)"
                :key="ag.archive.id"
                class="archive-group"
              >
                <div class="archive-header" @click="toggleArchive(ag.archive.id)">
                  <el-icon class="toggle-icon" :class="{ expanded: expandedArchives.has(ag.archive.id) }">
                    <ArrowRight />
                  </el-icon>
                  <el-icon :size="16" color="#e6a23c"><Files /></el-icon>
                  <span class="archive-name">{{ ag.archive.fileName }}</span>
                  <el-tag size="small" type="warning">{{ ag.children.length }} 个子文件</el-tag>
                  <span class="file-size">{{ formatSize(ag.archive.fileSize) }}</span>
                </div>

                <!-- 压缩包子文件 -->
                <div v-if="expandedArchives.has(ag.archive.id) && ag.children.length > 0" class="archive-children">
                  <div
                    v-for="child in ag.children"
                    :key="child.id"
                    class="file-row child-row"
                    :class="{ clickable: isImage(child.fileExtension) }"
                    @click="handlePreview(child)"
                  >
                    <span class="tree-line">├─</span>
                    <span class="file-type-dot" :style="{ background: fileTypeTag(child.fileType).color }"></span>
                    <span class="file-name" :title="child.fileName">{{ child.fileName }}</span>
                    <el-tag size="small" :color="fileTypeTag(child.fileType).color" effect="dark" style="color: #fff; border: none; font-size: 11px">
                      {{ fileTypeTag(child.fileType).label }}
                    </el-tag>
                    <span class="file-size">{{ formatSize(child.fileSize) }}</span>
                    <el-icon v-if="isImage(child.fileExtension)" :size="14" color="#409eff"><ZoomIn /></el-icon>
                  </div>
                </div>
              </div>

              <!-- 无文件 -->
              <div
                v-if="getDirectFiles(row.id).length === 0 && getArchiveGroups(row.id).length === 0"
                style="padding: 16px; color: #909399; text-align: center"
              >
                暂无对应章节文件
              </div>
            </div>
          </div>
        </template>
      </el-table-column>

      <el-table-column prop="category" label="分类" width="180" show-overflow-tooltip />
      <el-table-column label="判定结果" width="130" align="center">
        <template #default="{ row }">
          <div style="display: flex; align-items: center; justify-content: center; gap: 4px">
            <el-tag
              :type="effectiveVerdict(row) === 'PASS' ? 'success' : 'danger'"
              effect="dark"
              size="small"
            >
              {{ effectiveVerdict(row) === 'PASS' ? '通过' : '未通过' }}
            </el-tag>
            <el-tag
              v-if="row.manualVerdict"
              type="warning"
              size="small"
              effect="plain"
            >
              人工
            </el-tag>
          </div>
        </template>
      </el-table-column>
      <el-table-column prop="missReason" label="原因" min-width="280" show-overflow-tooltip>
        <template #default="{ row }">
          <div v-if="row.manualVerdict">
            <span :style="{ color: row.manualVerdict === 'PASS' ? '#67c23a' : '#f56c6c' }">
              [人工] {{ row.manualReason }}
            </span>
            <div style="font-size: 12px; color: #909399; margin-top: 2px">
              AI原判: {{ row.missReason || '-' }}
            </div>
          </div>
          <span v-else-if="row.missReason && row.verdict === 'PASS'" style="color: #67c23a">
            {{ row.missReason }}
          </span>
          <span v-else-if="row.missReason" style="color: #f56c6c">
            {{ row.missReason }}
          </span>
          <span v-else style="color: #c0c4cc">-</span>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="140" align="center" fixed="right">
        <template #default="{ row }">
          <el-button-group size="small">
            <el-button
              v-if="effectiveVerdict(row) !== 'PASS'"
              type="success"
              plain
              @click="handleManualVerdict(row, 'PASS')"
            >
              改通过
            </el-button>
            <el-button
              v-if="effectiveVerdict(row) !== 'FAIL'"
              type="danger"
              plain
              @click="handleManualVerdict(row, 'FAIL')"
            >
              改不通过
            </el-button>
          </el-button-group>
        </template>
      </el-table-column>
    </el-table>

    <!-- 需求清单（匹配前） -->
    <div v-else-if="requirements.length > 0 && matchResults.length === 0">
      <el-alert title="已解析需求清单，请点击「开始匹配」" type="info" show-icon :closable="false" style="margin-bottom: 16px" />
      <el-table :data="requirements" stripe size="small">
        <el-table-column prop="reqCode" label="编号" width="120" />
        <el-table-column prop="reqName" label="需求名称" min-width="250" />
        <el-table-column prop="category" label="分类" width="120" />
        <el-table-column prop="keywords" label="关键词" min-width="200" show-overflow-tooltip />
      </el-table>
    </div>

    <el-empty v-else description="暂无匹配数据" />

    <!-- 图片预览弹窗 -->
    <el-dialog v-model="previewVisible" :title="previewName" width="70%" top="5vh">
      <div style="text-align: center">
        <img :src="previewUrl" :alt="previewName" style="max-width: 100%; max-height: 70vh" />
      </div>
    </el-dialog>
  </el-card>
</template>

<style scoped>
.mini-stat :deep(.el-card__body) {
  padding: 16px 20px;
  display: flex;
  align-items: center;
  gap: 16px;
}

.mini-stat-value {
  font-size: 28px;
  font-weight: 700;
}

.mini-stat-label {
  font-size: 14px;
  color: #909399;
}

/* 展开区域 */
.expand-content {
  padding: 8px 16px 12px;
}

.expand-header {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 14px;
  font-weight: 500;
  color: #606266;
  margin-bottom: 10px;
}

/* 文件行样式 — 与 Step3Files 一致 */
.file-group {
  margin-bottom: 8px;
}

.file-table {
  display: flex;
  flex-direction: column;
}

.file-row {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 6px 8px;
  border-radius: 4px;
  transition: background 0.15s;
}

.file-row:hover {
  background: #f5f7fa;
}

.file-row.clickable {
  cursor: pointer;
}

.file-row.clickable:hover {
  background: #ecf5ff;
}

.file-type-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  flex-shrink: 0;
}

.file-name {
  flex: 1;
  font-size: 13px;
  color: #303133;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.file-size {
  font-size: 12px;
  color: #909399;
  min-width: 60px;
  text-align: right;
}

/* 压缩包分组 */
.archive-group {
  margin: 4px 0;
  border: 1px dashed #e6a23c;
  border-radius: 6px;
  overflow: hidden;
}

.archive-header {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 12px;
  background: #fdf6ec;
  cursor: pointer;
  user-select: none;
  transition: background 0.2s;
}

.archive-header:hover {
  background: #faecd8;
}

.archive-name {
  font-weight: 500;
  font-size: 13px;
  color: #e6a23c;
  flex: 1;
}

.archive-children {
  padding: 4px 12px 8px 24px;
  background: #fffdf5;
}

.child-row {
  padding-left: 4px;
}

.tree-line {
  color: #dcdfe6;
  font-family: monospace;
  font-size: 12px;
  flex-shrink: 0;
}

.toggle-icon {
  transition: transform 0.2s;
  color: #909399;
  font-size: 14px;
}

.toggle-icon.expanded {
  transform: rotate(90deg);
}
</style>
