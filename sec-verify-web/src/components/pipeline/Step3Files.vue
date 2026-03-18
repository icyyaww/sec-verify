<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import {
  getAllSectionDetails,
  getFileContentUrl,
  type SectionDetail,
  type EvidenceFile,
} from '@/api/runs'
import { useRunStore } from '@/stores/runStore'

const props = defineProps<{ runId: number }>()
const store = useRunStore()

const sections = ref<SectionDetail[]>([])
const loading = ref(false)
const previewVisible = ref(false)
const previewUrl = ref('')
const previewName = ref('')

/** 展开的章节（sectionNumber） */
const expandedSections = ref<Set<string>>(new Set())

/** 展开的压缩包（archive id） */
const expandedArchives = ref<Set<number>>(new Set())

/** 需要隐藏的扩展名（不支持 OCR 和展示） */
const HIDDEN_EXTS = new Set(['.emf', '.wmf'])
function isHidden(ext: string | null) {
  return ext ? HIDDEN_EXTS.has(ext.toLowerCase()) : false
}

/** 过滤后的章节数据（排除 .emf/.wmf） */
const filteredSections = computed(() =>
  sections.value.map((d) => {
    const directFiles = d.directFiles.filter((f) => !isHidden(f.fileExtension))
    const archiveGroups = d.archiveGroups.map((ag) => ({
      ...ag,
      children: ag.children.filter((f) => !isHidden(f.fileExtension)),
    }))
    const totalFileCount = directFiles.length + archiveGroups.reduce((s, ag) => s + ag.children.length, 0)
    return { ...d, directFiles, archiveGroups, totalFileCount }
  })
)

/** 统计 */
const totalFiles = computed(() => filteredSections.value.reduce((s, d) => s + d.totalFileCount, 0))
const sectionsWithFiles = computed(() => filteredSections.value.filter((d) => d.totalFileCount > 0))

onMounted(async () => {
  await loadData()
})

async function loadData() {
  loading.value = true
  try {
    const res = await getAllSectionDetails(props.runId)
    sections.value = res.data.data
    // 默认展开有文件的章节
    for (const d of sections.value) {
      if (d.totalFileCount > 0) {
        expandedSections.value.add(d.section.sectionNumber)
      }
    }
  } finally {
    loading.value = false
  }
}

function toggleSection(sn: string) {
  if (expandedSections.value.has(sn)) {
    expandedSections.value.delete(sn)
  } else {
    expandedSections.value.add(sn)
  }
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
  return ['.png', '.jpg', '.jpeg', '.gif', '.bmp'].includes(ext.toLowerCase())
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
</script>

<template>
  <el-card shadow="never" v-loading="loading">
    <template #header>
      <div style="display: flex; align-items: center; justify-content: space-between">
        <div style="display: flex; align-items: center; gap: 8px">
          <el-icon :size="20" color="#409eff"><FolderOpened /></el-icon>
          <span style="font-weight: 600">文件浏览（按章节）</span>
          <el-tag size="small" type="info">{{ sectionsWithFiles.length }} 个章节</el-tag>
          <el-tag size="small">{{ totalFiles }} 个文件</el-tag>
        </div>
        <div style="display: flex; gap: 12px">
          <el-button @click="store.setStep(2)">上一步</el-button>
          <el-button type="primary" @click="store.setStep(4)">下一步：OCR识别</el-button>
        </div>
      </div>
    </template>

    <!-- 章节列表 -->
    <div v-if="sectionsWithFiles.length > 0" class="section-list">
      <div
        v-for="detail in sectionsWithFiles"
        :key="detail.section.id"
        class="section-block"
      >
        <!-- 章节头 -->
        <div class="section-header" @click="toggleSection(detail.section.sectionNumber)">
          <el-icon class="toggle-icon" :class="{ expanded: expandedSections.has(detail.section.sectionNumber) }">
            <ArrowRight />
          </el-icon>
          <span class="section-number">{{ detail.section.sectionNumber }}</span>
          <span class="section-title">{{ detail.section.sectionTitle }}</span>
          <el-tag size="small" type="info" style="margin-left: auto">
            {{ detail.totalFileCount }} 个文件
          </el-tag>
          <el-tag v-if="detail.archiveGroups.length > 0" size="small" type="warning" style="margin-left: 6px">
            {{ detail.archiveGroups.length }} 个压缩包
          </el-tag>
        </div>

        <!-- 章节内容（展开时） -->
        <div v-if="expandedSections.has(detail.section.sectionNumber)" class="section-body">

          <!-- 直接文件 -->
          <div v-if="detail.directFiles.length > 0" class="file-group">
            <div class="file-table">
              <div
                v-for="file in detail.directFiles"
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
          <div v-for="ag in detail.archiveGroups" :key="ag.archive.id" class="archive-group">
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
        </div>
      </div>
    </div>
    <el-empty v-else description="暂无文件" />

    <!-- 图片预览弹窗 -->
    <el-dialog v-model="previewVisible" :title="previewName" width="70%" top="5vh">
      <div style="text-align: center">
        <img :src="previewUrl" :alt="previewName" style="max-width: 100%; max-height: 70vh" />
      </div>
    </el-dialog>
  </el-card>
</template>

<style scoped>
.section-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.section-block {
  border: 1px solid #ebeef5;
  border-radius: 8px;
  overflow: hidden;
}

.section-header {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 12px 16px;
  background: #fafafa;
  cursor: pointer;
  user-select: none;
  transition: background 0.2s;
}

.section-header:hover {
  background: #f0f7ff;
}

.toggle-icon {
  transition: transform 0.2s;
  color: #909399;
  font-size: 14px;
}

.toggle-icon.expanded {
  transform: rotate(90deg);
}

.section-number {
  font-weight: 700;
  color: #409eff;
  font-size: 14px;
  min-width: 50px;
}

.section-title {
  font-weight: 600;
  color: #303133;
  font-size: 14px;
}

.section-body {
  padding: 8px 16px 12px;
}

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
</style>
