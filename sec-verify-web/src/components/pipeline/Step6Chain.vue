<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import {
  getChains,
  getMatchResults,
  getRequirements,
  getFiles,
  type EvidenceChain,
  type MatchResult,
  type RequirementItem,
  type EvidenceFile,
} from '@/api/runs'
import { useRunStore } from '@/stores/runStore'

const props = defineProps<{ runId: number }>()
const store = useRunStore()

const chains = ref<EvidenceChain[]>([])
const matchResults = ref<MatchResult[]>([])
const requirements = ref<RequirementItem[]>([])
const files = ref<EvidenceFile[]>([])
const loading = ref(false)

/** 按需求分组的证据链数据 */
interface ChainGroup {
  requirementId: number
  reqCode: string
  reqName: string
  category: string
  verdict: string
  matchResult: MatchResult
  chainItems: Array<{
    chain: EvidenceChain
    fileName: string
    fileType: string
  }>
}

const chainGroups = computed<ChainGroup[]>(() => {
  return matchResults.value.map((mr) => {
    const req = requirements.value.find((r) => r.id === mr.requirementId)
    const relatedChains = chains.value.filter((c) => c.matchResultId === mr.id)
    const chainItems = relatedChains.map((c) => {
      const file = files.value.find((f) => f.id === c.evidenceFileId)
      return {
        chain: c,
        fileName: file?.fileName ?? '未知文件',
        fileType: file?.fileType ?? 'unknown',
      }
    })
    return {
      requirementId: mr.requirementId,
      reqCode: req?.reqCode ?? '-',
      reqName: req?.reqName ?? '-',
      category: req?.category ?? '',
      verdict: mr.manualVerdict || mr.verdict,
      matchResult: mr,
      chainItems,
    }
  })
})

onMounted(async () => {
  loading.value = true
  try {
    const [chainsRes, matchRes, reqRes, filesRes] = await Promise.all([
      getChains(props.runId).catch(() => ({ data: { data: [] } })),
      getMatchResults(props.runId).catch(() => ({ data: { data: [] } })),
      getRequirements(props.runId).catch(() => ({ data: { data: [] } })),
      getFiles(props.runId).catch(() => ({ data: { data: [] } })),
    ])
    chains.value = chainsRes.data.data
    matchResults.value = matchRes.data.data
    requirements.value = reqRes.data.data
    files.value = filesRes.data.data
  } finally {
    loading.value = false
  }
})

/** 命中类型标签 */
function hitTypeLabel(type: string) {
  const map: Record<string, string> = {
    keyword: '关键词',
    regex: '正则',
    timeliness: '时效',
    section_match: '章节匹配',
    semantic: 'LLM语义',
  }
  return map[type] ?? type
}

function hitTypeColor(type: string) {
  const map: Record<string, string> = {
    keyword: '',
    regex: 'success',
    timeliness: 'warning',
    section_match: 'info',
    semantic: '',
  }
  return (map[type] ?? 'info') as '' | 'success' | 'warning' | 'danger' | 'info'
}
</script>

<template>
  <el-card shadow="never" v-loading="loading">
    <template #header>
      <div style="display: flex; align-items: center; justify-content: space-between">
        <div style="display: flex; align-items: center; gap: 8px">
          <el-icon :size="20" color="#e6a23c"><Connection /></el-icon>
          <span style="font-weight: 600">证据链</span>
          <el-tag size="small" type="info">{{ chainGroups.length }} 条需求</el-tag>
        </div>
        <div style="display: flex; gap: 12px">
          <el-button @click="store.setStep(5)">上一步</el-button>
          <el-button type="primary" @click="store.setStep(7)">
            下一步：生成报告
          </el-button>
        </div>
      </div>
    </template>

    <el-collapse v-if="chainGroups.length > 0" accordion>
      <el-collapse-item
        v-for="group in chainGroups"
        :key="group.requirementId"
        :name="group.requirementId"
      >
        <template #title>
          <div class="chain-title">
            <el-tag
              :type="group.verdict === 'PASS' ? 'success' : 'danger'"
              effect="dark"
              size="small"
              style="margin-right: 4px"
            >
              {{ group.verdict === 'PASS' ? '通过' : '未通过' }}
            </el-tag>
            <el-tag
              v-if="group.matchResult.manualVerdict"
              type="warning"
              size="small"
              effect="plain"
              style="margin-right: 12px"
            >
              人工
            </el-tag>
            <span class="chain-code">{{ group.category || group.reqName || group.reqCode }}</span>
            <el-tag size="small" type="info" style="margin-left: auto; margin-right: 16px">
              {{ group.chainItems.length }} 条证据
            </el-tag>
          </div>
        </template>

        <div class="chain-content">
          <!-- 判定结果摘要 -->
          <div class="chain-req-info">
            <el-descriptions :column="2" border size="small">
              <el-descriptions-item label="判定结果">
                <el-tag
                  :type="group.verdict === 'PASS' ? 'success' : 'danger'"
                  size="small"
                  effect="dark"
                >
                  {{ group.verdict === 'PASS' ? '通过' : '未通过' }}
                </el-tag>
                <el-tag
                  v-if="group.matchResult.manualVerdict"
                  type="warning"
                  size="small"
                  effect="plain"
                  style="margin-left: 6px"
                >
                  人工修改
                </el-tag>
              </el-descriptions-item>
              <el-descriptions-item label="匹配证据数">
                {{ group.matchResult.matchedEvidenceCount ?? group.chainItems.length }}
              </el-descriptions-item>
            </el-descriptions>
          </div>

          <!-- 证据详情列表 -->
          <div v-if="group.chainItems.length > 0" class="chain-items">
            <div
              v-for="item in group.chainItems"
              :key="item.chain.id"
              class="chain-item"
            >
              <div class="chain-item-header">
                <el-icon :size="16" :color="item.chain.confidence >= 0.6 ? '#67c23a' : '#e6a23c'">
                  <CircleCheck v-if="item.chain.confidence >= 0.6" />
                  <Warning v-else />
                </el-icon>
                <el-tag :type="hitTypeColor(item.chain.hitType)" size="small">
                  {{ hitTypeLabel(item.chain.hitType) }}
                </el-tag>
                <span v-if="item.chain.confidence != null" class="chain-item-conf">
                  置信度: {{ (item.chain.confidence * 100).toFixed(0) }}%
                </span>
                <span v-if="item.fileName !== '未知文件'" class="chain-item-file">
                  <el-icon :size="14" color="#909399"><Document /></el-icon>
                  {{ item.fileName }}
                </span>
              </div>
              <div v-if="item.chain.hitDetail" class="chain-item-detail">
                {{ item.chain.hitDetail }}
              </div>
            </div>
          </div>
          <el-empty v-else description="无关联证据" :image-size="40" />

          <!-- 人工修改原因 -->
          <el-alert
            v-if="group.matchResult.manualVerdict"
            :title="'[人工修改] ' + (group.matchResult.manualVerdict === 'PASS' ? '通过' : '未通过') + '：' + (group.matchResult.manualReason || '')"
            :type="group.matchResult.manualVerdict === 'PASS' ? 'success' : 'error'"
            show-icon
            :closable="false"
            style="margin-top: 12px"
          />
          <!-- AI判定原因 -->
          <el-alert
            v-if="group.matchResult.missReason"
            :title="(group.matchResult.manualVerdict ? 'AI原判：' : (group.verdict === 'PASS' ? '通过原因：' : '未通过原因：')) + group.matchResult.missReason"
            :type="group.matchResult.manualVerdict ? 'info' : (group.verdict === 'PASS' ? 'success' : 'error')"
            show-icon
            :closable="false"
            style="margin-top: 12px"
          />
        </div>
      </el-collapse-item>
    </el-collapse>

    <el-empty v-else description="暂无证据链数据" />
  </el-card>
</template>

<style scoped>
.chain-title {
  display: flex;
  align-items: center;
  width: 100%;
  padding-right: 12px;
}

.chain-code {
  font-weight: 600;
  font-size: 13px;
  color: #409eff;
  margin-right: 10px;
  flex-shrink: 0;
}

.chain-name {
  font-size: 14px;
  color: #303133;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.chain-content {
  padding: 8px 0;
}

.chain-req-info {
  margin-bottom: 16px;
}

.chain-items {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.chain-item {
  background: #fafafa;
  border: 1px solid #ebeef5;
  border-radius: 6px;
  padding: 12px 16px;
}

.chain-item-header {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 4px;
}

.chain-item-file {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 12px;
  color: #909399;
  margin-left: 8px;
}

.chain-item-conf {
  font-size: 12px;
  color: #909399;
}

.chain-item-detail {
  margin-top: 6px;
  margin-left: 26px;
  font-size: 13px;
  color: #606266;
  background: #fff;
  border-radius: 4px;
  padding: 8px 12px;
  border: 1px solid #ebeef5;
}
</style>
