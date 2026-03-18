<script setup lang="ts">
import { ref, onMounted, computed } from 'vue'
import { generateReport, getReportDownloadUrl } from '@/api/runs'
import { useRunStore } from '@/stores/runStore'
import { ElMessage } from 'element-plus'

const props = defineProps<{ runId: number }>()
const store = useRunStore()

interface ReportDetail {
  name: string
  verdict: string
  evidenceCount: number
  reason: string
  manualVerdict: string | null
  manualReason: string
}

interface ReportSummary {
  taskName: string
  generatedAt: string
  docxFileName: string | null
  xlsxFileName: string | null
  totalEvidenceFiles: number | null
  totalRequirements: number
  totalSections: number
  passCount: number | null
  failCount: number | null
  passRate: number | null
  details: ReportDetail[]
}

const reportData = ref<ReportSummary | null>(null)
const generating = ref(false)
const generated = ref(false)

const downloadUrl = computed(() => getReportDownloadUrl(props.runId))

onMounted(async () => {
  if (store.runDetail?.status === 'completed') {
    await handleGenerate()
  }
})

/** 生成报告 */
async function handleGenerate() {
  generating.value = true
  try {
    const res = await generateReport(props.runId)
    const raw = res.data.data
    // 后端返回 JSON 字符串
    reportData.value = typeof raw === 'string' ? JSON.parse(raw) : raw
    generated.value = true
    ElMessage.success('报告生成成功')
    await store.fetchDetail(props.runId)
  } catch {
    ElMessage.error('报告生成失败')
  } finally {
    generating.value = false
  }
}

/** 下载报告 */
function handleDownload() {
  const a = document.createElement('a')
  a.href = downloadUrl.value
  a.click()
}

/** 判定结果标签类型 */
function verdictType(v: string) {
  return v === 'PASS' ? 'success' : 'danger'
}
function verdictLabel(v: string) {
  return v === 'PASS' ? '通过' : '未通过'
}
</script>

<template>
  <el-card shadow="never">
    <template #header>
      <div style="display: flex; align-items: center; justify-content: space-between">
        <div style="display: flex; align-items: center; gap: 8px">
          <el-icon :size="20" color="#409eff"><Document /></el-icon>
          <span style="font-weight: 600">核验报告</span>
        </div>
        <div style="display: flex; gap: 12px">
          <el-button @click="store.setStep(6)">上一步</el-button>
          <el-button
            type="primary"
            :loading="generating"
            @click="handleGenerate"
          >
            {{ generating ? '生成中...' : generated ? '重新生成' : '生成报告' }}
          </el-button>
          <el-button
            v-if="generated"
            type="success"
            @click="handleDownload"
          >
            <el-icon><Download /></el-icon>
            下载报告
          </el-button>
        </div>
      </div>
    </template>

    <!-- 报告预览 -->
    <div v-if="reportData" class="report-preview">
      <!-- 基本信息 -->
      <h3 class="section-title">任务信息</h3>
      <el-descriptions :column="2" border size="small">
        <el-descriptions-item label="任务名称">{{ reportData.taskName }}</el-descriptions-item>
        <el-descriptions-item label="生成时间">{{ reportData.generatedAt }}</el-descriptions-item>
        <el-descriptions-item label="DOCX 文件">{{ reportData.docxFileName || '-' }}</el-descriptions-item>
        <el-descriptions-item label="XLSX 文件">{{ reportData.xlsxFileName || '-' }}</el-descriptions-item>
        <el-descriptions-item label="证据文件数">{{ reportData.totalEvidenceFiles ?? '-' }}</el-descriptions-item>
        <el-descriptions-item label="章节数">{{ reportData.totalSections }}</el-descriptions-item>
      </el-descriptions>

      <!-- 统计概览 -->
      <h3 class="section-title">核验结果统计</h3>
      <div class="stat-cards">
        <div class="stat-card">
          <div class="stat-value">{{ reportData.totalRequirements }}</div>
          <div class="stat-label">需求总数</div>
        </div>
        <div class="stat-card stat-pass">
          <div class="stat-value">{{ reportData.passCount ?? 0 }}</div>
          <div class="stat-label">通过</div>
        </div>
        <div class="stat-card stat-fail">
          <div class="stat-value">{{ reportData.failCount ?? 0 }}</div>
          <div class="stat-label">未通过</div>
        </div>
        <div class="stat-card stat-rate">
          <div class="stat-value">{{ reportData.passRate ?? 0 }}%</div>
          <div class="stat-label">通过率</div>
        </div>
      </div>

      <!-- 核验明细表 -->
      <h3 class="section-title">核验明细</h3>
      <el-table
        :data="reportData.details"
        border
        size="small"
        stripe
        style="width: 100%"
        max-height="500"
      >
        <el-table-column type="index" label="序号" width="60" align="center" />
        <el-table-column prop="name" label="验收项" min-width="200" show-overflow-tooltip />
        <el-table-column label="判定结果" width="100" align="center">
          <template #default="{ row }">
            <el-tag
              :type="verdictType(row.manualVerdict || row.verdict)"
              effect="dark"
              size="small"
            >
              {{ verdictLabel(row.manualVerdict || row.verdict) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="evidenceCount" label="证据数" width="80" align="center" />
        <el-table-column prop="reason" label="判定原因" min-width="240" show-overflow-tooltip />
        <el-table-column label="人工修改" width="100" align="center">
          <template #default="{ row }">
            <el-tag
              v-if="row.manualVerdict"
              type="warning"
              size="small"
              effect="plain"
            >
              {{ row.manualVerdict === 'PASS' ? '人工通过' : '人工未通过' }}
            </el-tag>
            <span v-else style="color: #c0c4cc">-</span>
          </template>
        </el-table-column>
        <el-table-column prop="manualReason" label="人工原因" min-width="160" show-overflow-tooltip />
      </el-table>
    </div>

    <el-empty v-else-if="!generating" description="点击「生成报告」查看核验报告">
      <template #image>
        <el-icon :size="64" color="#c0c4cc"><Document /></el-icon>
      </template>
    </el-empty>

    <div v-else style="text-align: center; padding: 60px 0">
      <el-icon :size="48" class="is-loading" color="#409eff"><Loading /></el-icon>
      <p style="margin-top: 16px; color: #909399">正在生成报告...</p>
    </div>
  </el-card>
</template>

<style scoped>
.report-preview {
  padding: 8px 0;
}

.section-title {
  font-size: 15px;
  font-weight: 600;
  color: #303133;
  margin: 20px 0 12px;
  padding-left: 8px;
  border-left: 3px solid #409eff;
}

.section-title:first-child {
  margin-top: 0;
}

.stat-cards {
  display: flex;
  gap: 16px;
  margin-bottom: 8px;
}

.stat-card {
  flex: 1;
  text-align: center;
  padding: 16px;
  border-radius: 8px;
  background: #f5f7fa;
  border: 1px solid #ebeef5;
}

.stat-card.stat-pass {
  background: #f0f9eb;
  border-color: #e1f3d8;
}

.stat-card.stat-fail {
  background: #fef0f0;
  border-color: #fde2e2;
}

.stat-card.stat-rate {
  background: #ecf5ff;
  border-color: #d9ecff;
}

.stat-value {
  font-size: 28px;
  font-weight: 700;
  color: #303133;
}

.stat-pass .stat-value { color: #67c23a; }
.stat-fail .stat-value { color: #f56c6c; }
.stat-rate .stat-value { color: #409eff; }

.stat-label {
  font-size: 13px;
  color: #909399;
  margin-top: 4px;
}
</style>
