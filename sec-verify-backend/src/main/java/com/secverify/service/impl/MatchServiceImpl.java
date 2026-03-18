package com.secverify.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.secverify.entity.*;
import com.secverify.mapper.*;
import com.secverify.service.LogService;
import com.secverify.service.MatchService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.io.FileInputStream;
import java.math.BigDecimal;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class MatchServiceImpl implements MatchService {

    private final VerificationRunMapper runMapper;
    private final RequirementItemMapper reqMapper;
    private final MatchResultMapper matchMapper;
    private final EvidenceChainMapper chainMapper;
    private final ChapterSectionMapper sectionMapper;
    private final EvidenceFileMapper fileMapper;
    private final OcrResultMapper ocrMapper;
    private final LogService logService;
    private final ObjectMapper objectMapper;

    @Value("${app.ocr-service-url:http://localhost:8100}")
    private String ocrServiceUrl;

    /** LLM 判定引擎：local=本地Ollama, api=第三方API */
    @Value("${app.llm-engine:local}")
    private String llmEngine;

    @Override
    @Async("taskExecutor")
    public void triggerMatch(Long runId) {
        VerificationRun run = runMapper.selectById(runId);
        if (run == null) return;

        run.setStatus("matching");
        run.setUpdatedAt(LocalDateTime.now());
        runMapper.updateById(run);
        logService.info(runId, "match", "开始 RAG 全文检索匹配... (引擎: " + llmEngine + ")");

        try {
            // 0. 清理旧数据（支持重新匹配）
            List<MatchResult> oldResults = matchMapper.selectList(
                    new LambdaQueryWrapper<MatchResult>().eq(MatchResult::getRunId, runId));
            if (!oldResults.isEmpty()) {
                List<Long> oldMatchIds = oldResults.stream().map(MatchResult::getId).collect(Collectors.toList());
                chainMapper.delete(new LambdaQueryWrapper<EvidenceChain>()
                        .in(EvidenceChain::getMatchResultId, oldMatchIds));
                matchMapper.delete(new LambdaQueryWrapper<MatchResult>().eq(MatchResult::getRunId, runId));
                logService.info(runId, "match", "已清理 " + oldResults.size() + " 条旧匹配记录");
            }
            reqMapper.delete(new LambdaQueryWrapper<RequirementItem>().eq(RequirementItem::getRunId, runId));

            // 1. 解析 XLSX 需求清单
            if (run.getXlsxStoredPath() != null) {
                parseXlsx(runId, run.getXlsxStoredPath());
            }

            List<RequirementItem> requirements = reqMapper.selectList(
                    new LambdaQueryWrapper<RequirementItem>()
                            .eq(RequirementItem::getRunId, runId)
                            .orderByAsc(RequirementItem::getSortOrder));

            logService.info(runId, "match", "共 " + requirements.size() + " 条需求");
            run.setTotalRequirements(requirements.size());

            // 2. 构建 RAG 全局向量索引
            logService.info(runId, "match", "正在构建全局 OCR 向量索引...");
            buildRagIndex(runId);

            // 3. 逐个需求通过 RAG 检索 + LLM 判定
            int passCount = 0;
            int failCount = 0;
            RestTemplate restTemplate = new RestTemplate();
            int total = requirements.size();

            for (int idx = 0; idx < total; idx++) {
                RequirementItem req = requirements.get(idx);

                boolean semanticHit = false;
                double semanticScore = 0.0;
                String llmReason = null;
                List<String> hitDetails = new ArrayList<>();
                List<Map<String, Object>> sources = new ArrayList<>();

                if (req.getKeywords() != null && !req.getKeywords().isEmpty()) {
                    // 调用 RAG 检索 + LLM 判定
                    try {
                        Map<String, Object> body = new HashMap<>();
                        body.put("run_id", runId);
                        body.put("checkpoint", req.getKeywords());
                        body.put("top_k", 20);
                        body.put("engine", llmEngine);

                        HttpHeaders headers = new HttpHeaders();
                        headers.setContentType(MediaType.APPLICATION_JSON);
                        HttpEntity<String> request = new HttpEntity<>(
                                objectMapper.writeValueAsString(body), headers);

                        ResponseEntity<Map> response = restTemplate.exchange(
                                ocrServiceUrl + "/rag/match",
                                HttpMethod.POST, request, Map.class);

                        Map<String, Object> result = response.getBody();
                        if (result != null) {
                            semanticHit = Boolean.TRUE.equals(result.get("matched"));
                            Object scoreObj = result.get("score");
                            if (scoreObj instanceof Number) {
                                semanticScore = ((Number) scoreObj).doubleValue();
                            }

                            // 获取 LLM 判定理由
                            Object reasonObj = result.get("reason");
                            if (reasonObj instanceof String && !((String) reasonObj).isEmpty()) {
                                llmReason = (String) reasonObj;
                            }

                            // 获取来源章节信息
                            Object sourcesObj = result.get("sources");
                            if (sourcesObj instanceof List) {
                                sources = (List<Map<String, Object>>) sourcesObj;
                            }

                            // 构建证据链详情
                            if (semanticHit) {
                                String sourceDesc = buildSourceDescription(sources);
                                hitDetails.add(String.format("LLM判定通过(%.0f%%): %s%s",
                                        semanticScore * 100,
                                        llmReason != null ? llmReason : "符合检查要求",
                                        sourceDesc));
                            } else if (llmReason != null) {
                                hitDetails.add(String.format("LLM判定不通过(%.0f%%): %s",
                                        semanticScore * 100, llmReason));
                            }

                            // 提取匹配详情
                            Object detailsObj = result.get("details");
                            if (detailsObj instanceof List) {
                                for (Object d : (List<?>) detailsObj) {
                                    if (d instanceof Map) {
                                        Map<String, Object> dm = (Map<String, Object>) d;
                                        boolean itemMatched = Boolean.TRUE.equals(dm.get("matched"));
                                        String cpItem = (String) dm.get("checkpoint_item");
                                        String bestMatch = (String) dm.get("best_match_text");
                                        Object simObj = dm.get("similarity");
                                        double sim = simObj instanceof Number ? ((Number) simObj).doubleValue() : 0;

                                        if (itemMatched && cpItem != null) {
                                            String detail = String.format(
                                                    "语义匹配(%.0f%%): [%s] ↔ [%s]",
                                                    sim * 100,
                                                    cpItem.length() > 40 ? cpItem.substring(0, 40) + "..." : cpItem,
                                                    bestMatch != null && bestMatch.length() > 40
                                                            ? bestMatch.substring(0, 40) + "..." : bestMatch);
                                            hitDetails.add(detail);
                                        }
                                    }
                                }
                            }
                        }
                    } catch (Exception e) {
                        log.warn("RAG 匹配服务调用失败: reqId={}, error={}", req.getId(), e.getMessage());
                        hitDetails.add("RAG 匹配服务调用失败: " + e.getMessage());
                    }
                } else {
                    // 没有检查点内容，标记为无法判定
                    hitDetails.add("无具体检查点内容");
                }

                String verdict = semanticHit ? "PASS" : "FAIL";
                String missReason;
                if (semanticHit) {
                    missReason = String.format("LLM判定通过(%.0f%%): %s",
                            semanticScore * 100,
                            llmReason != null ? llmReason : "符合检查要求");
                } else {
                    if (req.getKeywords() == null || req.getKeywords().isEmpty()) {
                        missReason = "无具体检查点内容";
                    } else if (llmReason != null && !llmReason.isEmpty()) {
                        missReason = String.format("LLM判定不通过(%.0f%%): %s",
                                semanticScore * 100, llmReason);
                    } else {
                        missReason = String.format("语义相似度不足(%.0f%%)", semanticScore * 100);
                    }
                }

                if ("PASS".equals(verdict)) passCount++;
                else failCount++;

                // 保存匹配结果
                MatchResult mr = new MatchResult();
                mr.setRunId(runId);
                mr.setRequirementId(req.getId());
                mr.setKeywordHit(semanticHit);
                mr.setRegexHit(true);
                mr.setTimelinessHit(true);
                mr.setVerdict(verdict);
                mr.setMissReason(missReason);
                mr.setMatchedEvidenceCount(hitDetails.isEmpty() ? 0 : hitDetails.size());
                matchMapper.insert(mr);

                // 保存证据链
                for (String detail : hitDetails) {
                    EvidenceChain chain = new EvidenceChain();
                    chain.setMatchResultId(mr.getId());
                    chain.setHitType("semantic");
                    chain.setHitDetail(detail);
                    chain.setConfidence(BigDecimal.valueOf(semanticScore));
                    chainMapper.insert(chain);
                }

                // 每5条或最后一条输出进度
                if ((idx + 1) % 5 == 0 || idx == total - 1) {
                    logService.info(runId, "match", String.format(
                            "RAG 匹配进度: %d/%d (通过%d, 失败%d)",
                            idx + 1, total, passCount, failCount));
                }
            }

            // 清除 RAG 索引释放内存
            try {
                restTemplate.delete(ocrServiceUrl + "/rag/index/" + runId);
            } catch (Exception ignored) {}

            // 更新任务
            run.setPassCount(passCount);
            run.setFailCount(failCount);
            if (requirements.size() > 0) {
                run.setPassRate(BigDecimal.valueOf((double) passCount / requirements.size() * 100)
                        .setScale(2, BigDecimal.ROUND_HALF_UP));
            }
            run.setStatus("completed");
            run.setCompletedAt(LocalDateTime.now());
            run.setUpdatedAt(LocalDateTime.now());
            runMapper.updateById(run);

            logService.success(runId, "match", String.format(
                    "RAG 匹配完成: %d 通过, %d 失败, 通过率 %.1f%%",
                    passCount, failCount,
                    requirements.size() > 0 ? (double) passCount / requirements.size() * 100 : 0));

        } catch (Exception e) {
            log.error("匹配失败: runId={}", runId, e);
            run.setStatus("failed");
            run.setUpdatedAt(LocalDateTime.now());
            runMapper.updateById(run);
            logService.error(runId, "match", "匹配失败: " + e.getMessage());
        }
    }

    /**
     * 构建 RAG 全局向量索引：收集所有章节的 OCR 文本，按文件粒度发送给 Python 端
     */
    private void buildRagIndex(Long runId) {
        List<ChapterSection> sections = sectionMapper.selectList(
                new LambdaQueryWrapper<ChapterSection>().eq(ChapterSection::getRunId, runId));

        // 收集所有 OCR 段落（按文件粒度，保留来源信息）
        List<Map<String, Object>> segments = new ArrayList<>();
        for (ChapterSection section : sections) {
            List<EvidenceFile> files = fileMapper.selectList(
                    new LambdaQueryWrapper<EvidenceFile>()
                            .eq(EvidenceFile::getSectionId, section.getId()));

            for (EvidenceFile f : files) {
                OcrResult ocr = ocrMapper.selectOne(
                        new LambdaQueryWrapper<OcrResult>()
                                .eq(OcrResult::getEvidenceFileId, f.getId())
                                .eq(OcrResult::getStatus, "done")
                                .orderByDesc(OcrResult::getId)
                                .last("LIMIT 1"));

                if (ocr != null && ocr.getOcrText() != null && !ocr.getOcrText().trim().isEmpty()) {
                    Map<String, Object> seg = new HashMap<>();
                    seg.put("text", ocr.getOcrText());
                    seg.put("section_number", section.getSectionNumber());
                    seg.put("section_title", section.getSectionTitle());
                    seg.put("file_name", f.getFileName());
                    seg.put("file_id", f.getId());
                    segments.add(seg);
                }
            }
        }

        logService.info(runId, "match", "收集到 " + segments.size() + " 个 OCR 文件段落，开始构建向量索引...");

        // 调用 Python /rag/build 接口
        try {
            RestTemplate restTemplate = new RestTemplate();
            Map<String, Object> body = new HashMap<>();
            body.put("run_id", runId);
            body.put("segments", segments);

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<String> request = new HttpEntity<>(
                    objectMapper.writeValueAsString(body), headers);

            ResponseEntity<Map> response = restTemplate.exchange(
                    ocrServiceUrl + "/rag/build",
                    HttpMethod.POST, request, Map.class);

            Map<String, Object> result = response.getBody();
            if (result != null) {
                Object count = result.get("segment_count");
                Object buildTime = result.get("build_time_ms");
                logService.info(runId, "match", String.format(
                        "RAG 索引构建完成: %s 个段落, 耗时 %sms", count, buildTime));
            }
        } catch (Exception e) {
            log.error("RAG 索引构建失败: runId={}", runId, e);
            throw new RuntimeException("RAG 索引构建失败: " + e.getMessage(), e);
        }
    }

    /** 构建来源章节描述（用于证据链展示） */
    private String buildSourceDescription(List<Map<String, Object>> sources) {
        if (sources == null || sources.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(" [来源: ");
        int count = 0;
        for (Map<String, Object> src : sources) {
            if (count >= 3) break;  // 最多显示3个来源
            if (count > 0) sb.append(", ");
            String secNum = (String) src.get("section_number");
            String secTitle = (String) src.get("section_title");
            if (secNum != null && !secNum.isEmpty()) {
                sb.append(secNum);
                if (secTitle != null && !secTitle.isEmpty()) {
                    sb.append(" ").append(secTitle);
                }
            }
            count++;
        }
        sb.append("]");
        return sb.toString();
    }

    /** 解析 XLSX 需求清单 */
    private void parseXlsx(Long runId, String xlsxPath) throws Exception {
        logService.info(runId, "match", "解析 XLSX 需求清单: " + Paths.get(xlsxPath).getFileName());

        try (FileInputStream fis = new FileInputStream(xlsxPath);
             Workbook workbook = new XSSFWorkbook(fis)) {

            Sheet sheet = workbook.getSheetAt(0);
            int sortOrder = 0;

            // 跳过表头，从第2行开始
            for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                Row row = sheet.getRow(i);
                if (row == null) continue;

                String reqCode = getCellString(row, 0);
                String reqName = getCellString(row, 1);
                if (reqCode.isEmpty() && reqName.isEmpty()) continue;

                RequirementItem item = new RequirementItem();
                item.setRunId(runId);
                item.setReqCode(reqCode);
                item.setReqName(reqName);
                // Col 2: 子项名
                item.setCategory(getCellString(row, 2));
                // Col 6: 具体检查点 — 真正的匹配关键词/检查依据
                String checkPoints = getCellString(row, 6);
                if (!checkPoints.isEmpty()) {
                    item.setKeywords(checkPoints);
                } else {
                    // 兜底：用验收项目描述（Col 3）作为关键词
                    item.setKeywords(getCellString(row, 3));
                }
                item.setSortOrder(sortOrder++);
                reqMapper.insert(item);
            }

            logService.info(runId, "match", "解析到 " + sortOrder + " 条需求");
        }
    }

    private String getCellString(Row row, int col) {
        Cell cell = row.getCell(col);
        if (cell == null) return "";
        cell.setCellType(CellType.STRING);
        return cell.getStringCellValue().trim();
    }

    /** 从文本中提取章节号 */
    private String extractSectionNumber(String text) {
        if (text == null || text.isEmpty()) return null;
        java.util.regex.Matcher m = Pattern.compile("(\\d+\\.\\d+(?:\\.\\d+)*)").matcher(text);
        return m.find() ? m.group(1) : null;
    }

    @Override
    public List<RequirementItem> listRequirements(Long runId) {
        return reqMapper.selectList(
                new LambdaQueryWrapper<RequirementItem>()
                        .eq(RequirementItem::getRunId, runId)
                        .orderByAsc(RequirementItem::getSortOrder));
    }

    @Override
    public List<MatchResult> listResults(Long runId) {
        return matchMapper.selectList(
                new LambdaQueryWrapper<MatchResult>()
                        .eq(MatchResult::getRunId, runId)
                        .orderByAsc(MatchResult::getCreatedAt));
    }

    @Override
    public List<EvidenceChain> listChains(Long runId) {
        List<MatchResult> results = listResults(runId);
        if (results.isEmpty()) return Collections.emptyList();

        List<Long> matchIds = results.stream().map(MatchResult::getId).collect(Collectors.toList());
        return chainMapper.selectList(
                new LambdaQueryWrapper<EvidenceChain>()
                        .in(EvidenceChain::getMatchResultId, matchIds));
    }

    @Override
    public MatchResult updateVerdict(Long runId, Long resultId, String verdict, String reason) {
        MatchResult mr = matchMapper.selectById(resultId);
        if (mr == null || !mr.getRunId().equals(runId)) {
            throw new IllegalArgumentException("匹配结果不存在");
        }
        mr.setManualVerdict(verdict);
        mr.setManualReason(reason);
        matchMapper.updateById(mr);

        // 重新统计通过率
        List<MatchResult> all = listResults(runId);
        int passCount = 0;
        int failCount = 0;
        for (MatchResult r : all) {
            String effective = r.getManualVerdict() != null ? r.getManualVerdict() : r.getVerdict();
            if ("PASS".equals(effective)) passCount++;
            else failCount++;
        }
        VerificationRun vRun = runMapper.selectById(runId);
        if (vRun != null) {
            vRun.setPassCount(passCount);
            vRun.setFailCount(failCount);
            if (!all.isEmpty()) {
                vRun.setPassRate(BigDecimal.valueOf((double) passCount / all.size() * 100)
                        .setScale(2, BigDecimal.ROUND_HALF_UP));
            }
            vRun.setUpdatedAt(LocalDateTime.now());
            runMapper.updateById(vRun);
        }

        return matchMapper.selectById(resultId);
    }

    @Override
    public List<EvidenceFile> getFilesForRequirement(Long runId, Long requirementId) {
        RequirementItem req = reqMapper.selectById(requirementId);
        if (req == null || !req.getRunId().equals(runId)) {
            return Collections.emptyList();
        }

        // 从 category/reqName 提取章节号，查找对应章节下的文件
        String sectionNum = null;
        if (req.getCategory() != null) {
            sectionNum = extractSectionNumber(req.getCategory());
        }
        if (sectionNum == null) {
            sectionNum = extractSectionNumber(req.getReqName());
        }
        if (sectionNum == null) return Collections.emptyList();

        // 查找匹配的章节（精确或前缀匹配）
        List<ChapterSection> sections = sectionMapper.selectList(
                new LambdaQueryWrapper<ChapterSection>()
                        .eq(ChapterSection::getRunId, runId));

        List<Long> matchedSectionIds = new ArrayList<>();
        for (ChapterSection cs : sections) {
            if (cs.getSectionNumber().equals(sectionNum)
                    || cs.getSectionNumber().startsWith(sectionNum + ".")) {
                matchedSectionIds.add(cs.getId());
            }
        }

        // 如果精确匹配无结果，向上回退到父级
        String parent = sectionNum;
        while (matchedSectionIds.isEmpty() && parent.contains(".")) {
            parent = parent.substring(0, parent.lastIndexOf('.'));
            for (ChapterSection cs : sections) {
                if (cs.getSectionNumber().equals(parent)
                        || cs.getSectionNumber().startsWith(parent + ".")) {
                    matchedSectionIds.add(cs.getId());
                }
            }
        }

        if (matchedSectionIds.isEmpty()) return Collections.emptyList();

        return fileMapper.selectList(
                new LambdaQueryWrapper<EvidenceFile>()
                        .in(EvidenceFile::getSectionId, matchedSectionIds)
                        .orderByAsc(EvidenceFile::getSeq));
    }
}
