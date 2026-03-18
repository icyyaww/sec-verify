<script setup lang="ts">
import { onMounted, onUnmounted, computed, defineAsyncComponent } from 'vue'
import { useRoute } from 'vue-router'
import { useRunStore } from '@/stores/runStore'

const route = useRoute()
const store = useRunStore()

const runId = computed(() => Number(route.params.runId))

/** 步骤定义 */
const steps = [
  { title: '上传文件', icon: 'Upload' },
  { title: '证据提取', icon: 'MagicStick' },
  { title: '文件浏览', icon: 'FolderOpened' },
  { title: 'OCR识别', icon: 'Picture' },
  { title: '匹配判定', icon: 'Select' },
  { title: '证据链', icon: 'Connection' },
  { title: '生成报告', icon: 'Document' },
]

/** 动态组件映射 */
const stepComponents: Record<number, ReturnType<typeof defineAsyncComponent>> = {
  1: defineAsyncComponent(() => import('@/components/pipeline/Step1Upload.vue')),
  2: defineAsyncComponent(() => import('@/components/pipeline/Step2Extract.vue')),
  3: defineAsyncComponent(() => import('@/components/pipeline/Step3Files.vue')),
  4: defineAsyncComponent(() => import('@/components/pipeline/Step4Ocr.vue')),
  5: defineAsyncComponent(() => import('@/components/pipeline/Step5Match.vue')),
  6: defineAsyncComponent(() => import('@/components/pipeline/Step6Chain.vue')),
  7: defineAsyncComponent(() => import('@/components/pipeline/Step7Report.vue')),
}

const currentComponent = computed(() => stepComponents[store.currentStep])

onMounted(async () => {
  await store.fetchDetail(runId.value)
})

onUnmounted(() => {
  store.disconnectSSE()
})

function handleStepClick(step: number) {
  store.setStep(step)
}
</script>

<template>
  <div class="pipeline" v-loading="store.loading">
    <!-- 任务标题 -->
    <div class="pipeline-header">
      <div class="pipeline-title">
        <router-link to="/history" class="back-link">
          <el-icon><ArrowLeft /></el-icon>
        </router-link>
        <h2>{{ store.runDetail?.name ?? '加载中...' }}</h2>
        <el-tag v-if="store.runDetail" :type="store.statusType as any" size="small">
          {{ store.statusText }}
        </el-tag>
      </div>
    </div>

    <!-- 步骤条 -->
    <div class="steps-wrap">
      <el-steps :active="store.currentStep - 1" align-center finish-status="success">
        <el-step
          v-for="(s, idx) in steps"
          :key="idx"
          :title="s.title"
          class="clickable-step"
          @click.native="handleStepClick(idx + 1)"
        />
      </el-steps>
    </div>

    <!-- 步骤内容 -->
    <div class="step-content">
      <component :is="currentComponent" :run-id="runId" />
    </div>
  </div>
</template>

<style scoped>
.pipeline-header {
  margin-bottom: 20px;
}

.pipeline-title {
  display: flex;
  align-items: center;
  gap: 12px;
}

.pipeline-title h2 {
  font-size: 20px;
  font-weight: 600;
}

.back-link {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 36px;
  height: 36px;
  border-radius: 8px;
  color: #606266;
  text-decoration: none;
  transition: all 0.2s;
}

.back-link:hover {
  background: #ecf5ff;
  color: #409eff;
}

.steps-wrap {
  background: #fff;
  padding: 24px 32px;
  border-radius: 8px;
  margin-bottom: 20px;
  box-shadow: 0 1px 3px rgba(0, 0, 0, 0.04);
}

.clickable-step {
  cursor: pointer;
}

.step-content {
  min-height: 400px;
}
</style>
