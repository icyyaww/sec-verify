import client from './client'

/* ============ 类型定义 ============ */

/** 后端统一响应包装 */
export interface R<T> {
  code: number
  message: string
  data: T
}

/** 核验任务详情 */
export interface RunDetail {
  id: number
  name: string
  status: string
  docxOriginalName: string | null
  docxFileSize: number | null
  xlsxOriginalName: string | null
  xlsxFileSize: number | null
  totalEvidenceFiles: number | null
  totalRequirements: number | null
  passCount: number | null
  failCount: number | null
  passRate: number | null
  startedAt: string | null
  completedAt: string | null
  createdAt: string
}

/** 分页结果 */
export interface PageResult {
  records: RunDetail[]
  total: number
  pageNum: number
  pageSize: number
}

/** 提取状态 */
export interface ExtractStatus {
  status: string
  totalFiles: number | null
  totalSections: number | null
  message: string | null
}

/** 章节 */
export interface ChapterSection {
  id: number
  runId: number
  sectionNumber: string
  sectionTitle: string
  evidenceCount: number
  sortOrder: number
  createdAt: string
}

/** 证据文件 */
export interface EvidenceFile {
  id: number
  runId: number
  sectionId: number
  seq: number
  fileType: string
  sourceMethod: string
  originalRid: string | null
  originalTarget: string | null
  storedPath: string
  fileName: string
  fileExtension: string
  fileSize: number
  parentFileId: number | null
  containsRar: boolean
  extractStatus: string
  extractNote: string | null
  createdAt: string
}

/** OCR 状态 */
export interface OcrStatus {
  status: string
  total: number | null
  completed: number | null
  failed: number | null
  skipped: number | null
}

/** OCR 结果 */
export interface OcrResult {
  id: number
  evidenceFileId: number
  runId: number
  ocrText: string | null
  confidence: number | null
  ocrEngine: string | null
  processingTimeMs: number | null
  status: string
  skipReason: string | null
  detailJson: Record<string, unknown> | null
  createdAt: string
}

/** 需求项 */
export interface RequirementItem {
  id: number
  runId: number
  reqCode: string
  reqName: string
  category: string | null
  keywords: string | null
  regexPattern: string | null
  timelinessDays: number | null
  sortOrder: number
  createdAt: string
}

/** 匹配结果 */
export interface MatchResult {
  id: number
  runId: number
  requirementId: number
  keywordHit: boolean
  regexHit: boolean
  timelinessHit: boolean
  verdict: string
  missReason: string | null
  manualVerdict: string | null
  manualReason: string | null
  matchedEvidenceCount: number
  createdAt: string
}

/** 证据链 */
export interface EvidenceChain {
  id: number
  matchResultId: number
  evidenceFileId: number
  ocrResultId: number | null
  hitType: string
  hitDetail: string | null
  confidence: number | null
  createdAt: string
}

/* ============ API 调用 ============ */

/** 创建核验任务 */
export function createRun(name: string) {
  return client.post<R<RunDetail>>('/runs', { name })
}

/** 历史列表（分页） */
export function listRuns(pageNum = 1, pageSize = 10) {
  return client.get<R<PageResult>>('/runs', { params: { pageNum, pageSize } })
}

/** 任务详情 */
export function getRun(id: number) {
  return client.get<R<RunDetail>>(`/runs/${id}`)
}

/** 删除任务 */
export function deleteRun(id: number) {
  return client.delete<R<void>>(`/runs/${id}`)
}

/** 上传 DOCX */
export function uploadDocx(runId: number, file: File) {
  const form = new FormData()
  form.append('file', file)
  return client.post<R<void>>(`/runs/${runId}/upload/docx`, form, {
    headers: { 'Content-Type': 'multipart/form-data' },
    timeout: 120000,
  })
}

/** 上传 XLSX */
export function uploadXlsx(runId: number, file: File) {
  const form = new FormData()
  form.append('file', file)
  return client.post<R<void>>(`/runs/${runId}/upload/xlsx`, form, {
    headers: { 'Content-Type': 'multipart/form-data' },
    timeout: 120000,
  })
}

/** 触发提取 */
export function triggerExtract(runId: number) {
  return client.post<R<void>>(`/runs/${runId}/extract`)
}

/** 提取进度 */
export function getExtractStatus(runId: number) {
  return client.get<R<ExtractStatus>>(`/runs/${runId}/extract/status`)
}

/** 章节列表 */
export function getSections(runId: number) {
  return client.get<R<ChapterSection[]>>(`/runs/${runId}/sections`)
}

/** 章节下文件 */
export function getSectionFiles(runId: number, sectionId: number) {
  return client.get<R<EvidenceFile[]>>(`/runs/${runId}/sections/${sectionId}/files`)
}

/** 全部证据文件 */
export function getFiles(runId: number, type?: string, ext?: string) {
  return client.get<R<EvidenceFile[]>>(`/runs/${runId}/files`, {
    params: { type, ext },
  })
}

/** 压缩包分组 */
export interface ArchiveGroup {
  archive: EvidenceFile
  children: EvidenceFile[]
}

/** 章节详情（含文件层级） */
export interface SectionDetail {
  section: ChapterSection
  directFiles: EvidenceFile[]
  archiveGroups: ArchiveGroup[]
  totalFileCount: number
}

/** 获取全部章节详情（含文件层级结构） */
export function getAllSectionDetails(runId: number) {
  return client.get<R<SectionDetail[]>>(`/runs/${runId}/sections-detail`)
}

/** 文件内容 URL（用于 img/iframe 预览） */
export function getFileContentUrl(runId: number, fileId: number) {
  return `/api/v1/runs/${runId}/files/${fileId}/content`
}

/** 触发 OCR */
export function triggerOcr(runId: number) {
  return client.post<R<void>>(`/runs/${runId}/ocr`)
}

/** OCR 进度 */
export function getOcrStatus(runId: number) {
  return client.get<R<OcrStatus>>(`/runs/${runId}/ocr/status`)
}

/** 单文件 OCR 结果 */
export function getFileOcr(runId: number, fileId: number) {
  return client.get<R<OcrResult>>(`/runs/${runId}/files/${fileId}/ocr`)
}

/** 触发匹配 */
export function triggerMatch(runId: number) {
  return client.post<R<void>>(`/runs/${runId}/match`)
}

/** 需求清单 */
export function getRequirements(runId: number) {
  return client.get<R<RequirementItem[]>>(`/runs/${runId}/requirements`)
}

/** 匹配结果 */
export function getMatchResults(runId: number) {
  return client.get<R<MatchResult[]>>(`/runs/${runId}/match/results`)
}

/** 人工修改判定结果 */
export function updateMatchVerdict(runId: number, resultId: number, verdict: string, reason: string) {
  return client.put<R<MatchResult>>(`/runs/${runId}/match/results/${resultId}`, { verdict, reason })
}

/** 获取匹配结果对应的证据文件 */
export function getMatchResultFiles(runId: number, resultId: number) {
  return client.get<R<EvidenceFile[]>>(`/runs/${runId}/match/results/${resultId}/files`)
}

/** 证据链 */
export function getChains(runId: number) {
  return client.get<R<EvidenceChain[]>>(`/runs/${runId}/chains`)
}

/** 生成报告 */
export function generateReport(runId: number) {
  return client.post<R<string>>(`/runs/${runId}/report`)
}

/** 报告下载 URL */
export function getReportDownloadUrl(runId: number) {
  return `/api/v1/runs/${runId}/report/download`
}
