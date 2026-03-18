<script setup lang="ts">
import { ref, watch } from 'vue'
import { uploadDocx, uploadXlsx } from '@/api/runs'
import { useRunStore } from '@/stores/runStore'
import { ElMessage } from 'element-plus'
import { Upload, Document, CircleCheck, Loading, UploadFilled, Grid } from '@element-plus/icons-vue'
import type { UploadFile } from 'element-plus'

const props = defineProps<{ runId: number }>()
const store = useRunStore()

const docxUploading = ref(false)
const xlsxUploading = ref(false)
const docxDone = ref(false)
const xlsxDone = ref(false)

/** 当 runDetail 更新时（fetchDetail 返回），同步上传状态 */
watch(() => store.runDetail, (detail) => {
  if (detail) {
    docxDone.value = !!detail.docxOriginalName
    xlsxDone.value = !!detail.xlsxOriginalName
  }
}, { immediate: true })

/** 处理 DOCX 上传 — on-change 签名: (file, fileList) */
async function handleDocxUpload(file: UploadFile) {
  if (!file.raw) return
  docxUploading.value = true
  try {
    await uploadDocx(props.runId, file.raw)
    docxDone.value = true
    ElMessage.success('DOCX 上传成功')
    await store.fetchDetail(props.runId)
    tryAdvance()
  } catch (e: any) {
    console.error('DOCX 上传失败', e)
    ElMessage.error('DOCX 上传失败: ' + (e?.message || '未知错误'))
  } finally {
    docxUploading.value = false
  }
}

/** 处理 XLSX 上传 */
async function handleXlsxUpload(file: UploadFile) {
  if (!file.raw) return
  xlsxUploading.value = true
  try {
    await uploadXlsx(props.runId, file.raw)
    xlsxDone.value = true
    ElMessage.success('XLSX 上传成功')
    await store.fetchDetail(props.runId)
    tryAdvance()
  } catch (e: any) {
    console.error('XLSX 上传失败', e)
    ElMessage.error('XLSX 上传失败: ' + (e?.message || '未知错误'))
  } finally {
    xlsxUploading.value = false
  }
}

/** 两个文件都上传后自动进入下一步 */
function tryAdvance() {
  if (docxDone.value && xlsxDone.value) {
    store.setStep(2)
  }
}
</script>

<template>
  <el-card shadow="never">
    <template #header>
      <div style="display: flex; align-items: center; gap: 8px">
        <el-icon :size="20" color="#409eff"><Upload /></el-icon>
        <span style="font-weight: 600">上传验收文件</span>
      </div>
    </template>

    <el-row :gutter="24">
      <!-- DOCX 上传区 -->
      <el-col :span="12">
        <div class="upload-section">
          <h3 class="upload-title">
            <el-icon color="#409eff"><Document /></el-icon>
            安全验收报告（DOCX）
          </h3>
          <el-upload
            drag
            :auto-upload="false"
            :show-file-list="false"
            accept=".docx"
            :on-change="handleDocxUpload"
            :disabled="docxUploading"
          >
            <div v-if="docxDone" class="upload-done">
              <el-icon :size="40" color="#67c23a"><CircleCheck /></el-icon>
              <p>{{ store.runDetail?.docxOriginalName ?? '已上传' }}</p>
              <p class="upload-hint">点击或拖拽可重新上传</p>
            </div>
            <div v-else-if="docxUploading" class="upload-loading">
              <el-icon :size="40" class="is-loading"><Loading /></el-icon>
              <p>上传中...</p>
            </div>
            <div v-else>
              <el-icon :size="40" color="#c0c4cc"><UploadFilled /></el-icon>
              <p>将 DOCX 文件拖到此处，或<em>点击上传</em></p>
              <p class="upload-hint">仅支持 .docx 格式</p>
            </div>
          </el-upload>
        </div>
      </el-col>

      <!-- XLSX 上传区 -->
      <el-col :span="12">
        <div class="upload-section">
          <h3 class="upload-title">
            <el-icon color="#67c23a"><Grid /></el-icon>
            需求清单（XLSX）
          </h3>
          <el-upload
            drag
            :auto-upload="false"
            :show-file-list="false"
            accept=".xlsx,.xls"
            :on-change="handleXlsxUpload"
            :disabled="xlsxUploading"
          >
            <div v-if="xlsxDone" class="upload-done">
              <el-icon :size="40" color="#67c23a"><CircleCheck /></el-icon>
              <p>{{ store.runDetail?.xlsxOriginalName ?? '已上传' }}</p>
              <p class="upload-hint">点击或拖拽可重新上传</p>
            </div>
            <div v-else-if="xlsxUploading" class="upload-loading">
              <el-icon :size="40" class="is-loading"><Loading /></el-icon>
              <p>上传中...</p>
            </div>
            <div v-else>
              <el-icon :size="40" color="#c0c4cc"><UploadFilled /></el-icon>
              <p>将 XLSX 文件拖到此处，或<em>点击上传</em></p>
              <p class="upload-hint">仅支持 .xlsx / .xls 格式</p>
            </div>
          </el-upload>
        </div>
      </el-col>
    </el-row>

    <!-- 提示 -->
    <el-alert
      v-if="docxDone && xlsxDone"
      title="两个文件已上传完成，可进入下一步"
      type="success"
      show-icon
      :closable="false"
      style="margin-top: 20px"
    />
    <el-alert
      v-else
      title="请分别上传安全验收报告（DOCX）和需求清单（XLSX），上传完成后将自动进入下一步"
      type="info"
      show-icon
      :closable="false"
      style="margin-top: 20px"
    />
  </el-card>
</template>

<style scoped>
.upload-section {
  text-align: center;
}

.upload-title {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  font-size: 15px;
  font-weight: 600;
  margin-bottom: 16px;
  color: #303133;
}

.upload-done p,
.upload-loading p {
  margin-top: 8px;
  font-size: 14px;
  color: #606266;
}

.upload-hint {
  font-size: 12px !important;
  color: #909399 !important;
  margin-top: 4px !important;
}

:deep(.el-upload-dragger) {
  padding: 40px 20px;
  min-height: 200px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
}

:deep(.el-upload-dragger em) {
  color: #409eff;
  font-style: normal;
}
</style>
