package com.secverify.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.secverify.dto.resp.ExtractStatusResp;
import com.secverify.dto.resp.SectionDetailResp;
import com.secverify.entity.ChapterSection;
import com.secverify.entity.EvidenceFile;
import com.secverify.entity.VerificationRun;
import com.secverify.mapper.ChapterSectionMapper;
import com.secverify.mapper.EvidenceFileMapper;
import com.secverify.mapper.VerificationRunMapper;
import com.secverify.entity.OcrResult;
import com.secverify.mapper.OcrResultMapper;
import com.secverify.service.ExtractService;
import com.secverify.service.LogService;
import com.secverify.util.ArchiveExtractor;
import com.secverify.util.DocxExtractor;
import com.secverify.util.ExcelAnalyzer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.io.File;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class ExtractServiceImpl implements ExtractService {

    @Value("${app.upload-dir:./uploads}")
    private String uploadDir;

    private final VerificationRunMapper runMapper;
    private final ChapterSectionMapper sectionMapper;
    private final EvidenceFileMapper fileMapper;
    private final OcrResultMapper ocrMapper;
    private final LogService logService;

    /** 支持 OCR 的图片扩展名 */
    private static final Set<String> IMAGE_EXTENSIONS = new HashSet<>(Arrays.asList(
            ".png", ".jpg", ".jpeg", ".bmp", ".tiff", ".tif", ".gif"
    ));

    /** 支持分析的 Excel 扩展名 */
    private static final Set<String> EXCEL_EXTENSIONS = new HashSet<>(Arrays.asList(
            ".xlsx", ".xls"
    ));

    @Override
    @Async("taskExecutor")
    public void triggerExtract(Long runId) {
        VerificationRun run = runMapper.selectById(runId);
        if (run == null || run.getDocxStoredPath() == null) {
            logService.error(runId, "extract", "DOCX 文件未上传");
            return;
        }

        // 更新状态
        run.setStatus("extracting");
        run.setStartedAt(LocalDateTime.now());
        run.setUpdatedAt(LocalDateTime.now());
        runMapper.updateById(run);
        logService.info(runId, "extract", "开始提取 DOCX 证据文件...");

        try {
            Path docxPath = Paths.get(run.getDocxStoredPath());
            Path outputDir = Paths.get(uploadDir, String.valueOf(runId), "extracted");

            DocxExtractor.ExtractResult result = DocxExtractor.extract(
                    docxPath, outputDir,
                    (level, msg) -> logService.log(runId, level, msg, "extract")
            );

            // 保存章节到数据库
            Map<String, Long> sectionIdMap = new HashMap<>();
            for (DocxExtractor.SectionInfo si : result.getSections()) {
                ChapterSection section = new ChapterSection();
                section.setRunId(runId);
                section.setSectionNumber(si.getSectionNumber());
                section.setSectionTitle(si.getSectionTitle());
                section.setSortOrder(si.getSortOrder());
                section.setEvidenceCount(si.getEvidenceCount());
                sectionMapper.insert(section);
                sectionIdMap.put(si.getSectionNumber(), section.getId());
            }

            // 保存文件到数据库
            int seq = 0;
            for (DocxExtractor.FileInfo fi : result.getFiles()) {
                EvidenceFile ef = new EvidenceFile();
                ef.setRunId(runId);
                ef.setSeq(++seq);
                ef.setFileType(fi.getFileType());
                ef.setSourceMethod(fi.getSourceMethod());
                ef.setOriginalRid(fi.getOriginalRid());
                ef.setOriginalTarget(fi.getOriginalTarget());
                ef.setStoredPath(fi.getStoredPath());
                ef.setFileName(fi.getFileName());
                ef.setFileExtension(fi.getFileExtension());
                ef.setFileSize(fi.getFileSize());
                ef.setContainsRar(fi.isContainsRar());
                ef.setExtractStatus(fi.getExtractStatus());
                ef.setExtractNote(fi.getExtractNote());

                // 关联章节
                if (fi.getSectionNumber() != null && sectionIdMap.containsKey(fi.getSectionNumber())) {
                    ef.setSectionId(sectionIdMap.get(fi.getSectionNumber()));
                }

                fileMapper.insert(ef);
            }

            // 统计有效文件数
            int totalFiles = (int) result.getFiles().stream()
                    .filter(f -> "ok".equals(f.getExtractStatus()))
                    .count();

            logService.success(runId, "extract",
                    String.format("DOCX提取完成: %d 个章节, %d 个有效文件", result.getSections().size(), totalFiles));

            // ===== 第二阶段：压缩包解压 =====
            int archiveExtractedFiles = extractArchives(runId, outputDir);
            totalFiles += archiveExtractedFiles;

            run.setStatus("extracted");
            run.setTotalEvidenceFiles(totalFiles);
            run.setUpdatedAt(LocalDateTime.now());
            runMapper.updateById(run);

            logService.success(runId, "extract",
                    String.format("全部提取完成: %d 个章节, %d 个有效文件（含压缩包解压 %d 个）",
                            result.getSections().size(), totalFiles, archiveExtractedFiles));

        } catch (Exception e) {
            log.error("DOCX 提取失败: runId={}", runId, e);
            run.setStatus("failed");
            run.setUpdatedAt(LocalDateTime.now());
            runMapper.updateById(run);
            logService.error(runId, "extract", "提取失败: " + e.getMessage());
        }
    }

    @Override
    public ExtractStatusResp getStatus(Long runId) {
        VerificationRun run = runMapper.selectById(runId);
        ExtractStatusResp resp = new ExtractStatusResp();
        resp.setStatus(run.getStatus());
        resp.setTotalFiles(run.getTotalEvidenceFiles());

        long sectionCount = sectionMapper.selectCount(
                new LambdaQueryWrapper<ChapterSection>().eq(ChapterSection::getRunId, runId));
        resp.setTotalSections((int) sectionCount);
        return resp;
    }

    @Override
    public List<ChapterSection> listSections(Long runId) {
        return sectionMapper.selectList(
                new LambdaQueryWrapper<ChapterSection>()
                        .eq(ChapterSection::getRunId, runId)
                        .orderByAsc(ChapterSection::getSortOrder)
        );
    }

    @Override
    public List<EvidenceFile> listFilesBySection(Long runId, Long sectionId) {
        return fileMapper.selectList(
                new LambdaQueryWrapper<EvidenceFile>()
                        .eq(EvidenceFile::getRunId, runId)
                        .eq(EvidenceFile::getSectionId, sectionId)
                        .orderByAsc(EvidenceFile::getSeq)
        );
    }

    @Override
    public SectionDetailResp getSectionDetail(Long runId, Long sectionId) {
        ChapterSection section = sectionMapper.selectById(sectionId);
        if (section == null) {
            return null;
        }

        // 查询章节下所有有效文件（包含 ok 和 extracted 状态的压缩包）
        List<EvidenceFile> allFiles = fileMapper.selectList(
                new LambdaQueryWrapper<EvidenceFile>()
                        .eq(EvidenceFile::getRunId, runId)
                        .eq(EvidenceFile::getSectionId, sectionId)
                        .in(EvidenceFile::getExtractStatus, "ok", "extracted")
                        .orderByAsc(EvidenceFile::getSeq)
        );

        return buildSectionDetail(section, allFiles, runId);
    }

    @Override
    public List<SectionDetailResp> getAllSectionDetails(Long runId) {
        List<ChapterSection> sections = sectionMapper.selectList(
                new LambdaQueryWrapper<ChapterSection>()
                        .eq(ChapterSection::getRunId, runId)
                        .orderByAsc(ChapterSection::getSortOrder)
        );

        // 一次性查出所有文件（包含 ok 和 extracted 状态），避免 N+1 查询
        List<EvidenceFile> allFiles = fileMapper.selectList(
                new LambdaQueryWrapper<EvidenceFile>()
                        .eq(EvidenceFile::getRunId, runId)
                        .in(EvidenceFile::getExtractStatus, "ok", "extracted")
                        .orderByAsc(EvidenceFile::getSeq)
        );

        // 按 sectionId 分组
        Map<Long, List<EvidenceFile>> filesBySectionId = new HashMap<>();
        for (EvidenceFile f : allFiles) {
            if (f.getSectionId() != null) {
                filesBySectionId.computeIfAbsent(f.getSectionId(), k -> new ArrayList<>()).add(f);
            }
        }

        List<SectionDetailResp> result = new ArrayList<>();
        for (ChapterSection section : sections) {
            List<EvidenceFile> sectionFiles = filesBySectionId.getOrDefault(section.getId(), Collections.emptyList());
            result.add(buildSectionDetail(section, sectionFiles, runId));
        }
        return result;
    }

    /**
     * 构建章节详情：将平铺文件列表组织为层级结构
     * - 直接文件（非压缩包解压的）
     * - 压缩包分组（压缩包 + 其子文件）
     */
    private SectionDetailResp buildSectionDetail(ChapterSection section, List<EvidenceFile> allFiles, Long runId) {
        SectionDetailResp resp = new SectionDetailResp();
        resp.setSection(section);

        // 收集本章节下的压缩包 ID
        Set<Long> archiveIds = new HashSet<>();
        for (EvidenceFile f : allFiles) {
            if ("archive".equals(f.getFileType())) {
                archiveIds.add(f.getId());
            }
        }

        // 分类文件
        List<EvidenceFile> directFiles = new ArrayList<>();
        Map<Long, List<EvidenceFile>> childrenByParent = new HashMap<>();

        for (EvidenceFile f : allFiles) {
            if (f.getParentFileId() != null && archiveIds.contains(f.getParentFileId())) {
                // 从压缩包解压出来的子文件
                childrenByParent.computeIfAbsent(f.getParentFileId(), k -> new ArrayList<>()).add(f);
            } else if (!"archive".equals(f.getFileType())) {
                // 非压缩包的直接文件
                directFiles.add(f);
            }
        }

        // 构建压缩包分组
        List<SectionDetailResp.ArchiveGroup> archiveGroups = new ArrayList<>();
        for (EvidenceFile f : allFiles) {
            if ("archive".equals(f.getFileType())) {
                SectionDetailResp.ArchiveGroup group = new SectionDetailResp.ArchiveGroup();
                group.setArchive(f);
                group.setChildren(childrenByParent.getOrDefault(f.getId(), Collections.emptyList()));
                archiveGroups.add(group);
            }
        }

        // 如果有子文件的父压缩包不在当前章节（跨章节继承的情况），也需要处理
        // 查找 parentFileId 指向其他章节压缩包的子文件
        for (EvidenceFile f : allFiles) {
            if (f.getParentFileId() != null && !archiveIds.contains(f.getParentFileId())) {
                // 父压缩包不在当前章节，作为直接文件展示
                directFiles.add(f);
            }
        }

        resp.setDirectFiles(directFiles);
        resp.setArchiveGroups(archiveGroups);

        // 总文件数 = 直接文件 + 压缩包子文件
        int total = directFiles.size();
        for (SectionDetailResp.ArchiveGroup g : archiveGroups) {
            total += g.getChildren().size();
        }
        resp.setTotalFileCount(total);

        return resp;
    }

    @Override
    public List<EvidenceFile> listFiles(Long runId, String type, String ext) {
        LambdaQueryWrapper<EvidenceFile> wrapper = new LambdaQueryWrapper<EvidenceFile>()
                .eq(EvidenceFile::getRunId, runId)
                .eq(EvidenceFile::getExtractStatus, "ok");
        if (type != null && !type.isEmpty()) {
            wrapper.eq(EvidenceFile::getFileType, type);
        }
        if (ext != null && !ext.isEmpty()) {
            wrapper.eq(EvidenceFile::getFileExtension, ext);
        }
        return fileMapper.selectList(wrapper.orderByAsc(EvidenceFile::getSeq));
    }

    /**
     * 第二阶段：解压所有 archive 类型文件，提取其中的图片和 Excel
     *
     * @return 新增的有效文件数
     */
    private int extractArchives(Long runId, Path extractedDir) {
        // 查询所有 archive 类型文件
        List<EvidenceFile> archives = fileMapper.selectList(
                new LambdaQueryWrapper<EvidenceFile>()
                        .eq(EvidenceFile::getRunId, runId)
                        .eq(EvidenceFile::getFileType, "archive")
                        .eq(EvidenceFile::getExtractStatus, "ok")
        );

        if (archives.isEmpty()) {
            logService.info(runId, "extract", "无压缩包文件需要解压");
            return 0;
        }

        logService.info(runId, "extract",
                String.format("开始解压 %d 个压缩包...", archives.size()));

        // 获取当前最大 seq 值
        int seq = getCurrentMaxSeq(runId);
        int newFileCount = 0;

        for (EvidenceFile archive : archives) {
            try {
                File archiveFile = new File(archive.getStoredPath());
                if (!archiveFile.exists()) {
                    logService.warn(runId, "extract",
                            "压缩包文件不存在: " + archive.getFileName());
                    continue;
                }

                // 解压输出目录: extracted/archive_contents/{archiveFileName}/
                String archiveName = archive.getFileName();
                int dotIdx = archiveName.lastIndexOf('.');
                String dirName = dotIdx > 0 ? archiveName.substring(0, dotIdx) : archiveName;
                File outputDir = extractedDir.resolve("archive_contents")
                        .resolve(dirName).toFile();

                List<ArchiveExtractor.ExtractedFile> extracted =
                        ArchiveExtractor.extractArchive(archiveFile, outputDir);

                logService.info(runId, "extract",
                        String.format("压缩包 [%s] 解压出 %d 个文件",
                                archive.getFileName(), extracted.size()));

                for (ArchiveExtractor.ExtractedFile ef : extracted) {
                    String ext = ef.getFileExtension().toLowerCase();

                    if (IMAGE_EXTENSIONS.contains(ext)) {
                        // 图片文件 → 新建 EvidenceFile(fileType=image)，后续 OCR 自动处理
                        EvidenceFile imageFile = new EvidenceFile();
                        imageFile.setRunId(runId);
                        imageFile.setSectionId(archive.getSectionId());
                        imageFile.setSeq(++seq);
                        imageFile.setFileType("image");
                        imageFile.setSourceMethod("archive_extract");
                        imageFile.setStoredPath(ef.getStoredPath());
                        imageFile.setFileName(ef.getFileName());
                        imageFile.setFileExtension(ext);
                        imageFile.setFileSize(ef.getFileSize());
                        imageFile.setContainsRar(false);
                        imageFile.setParentFileId(archive.getId());
                        imageFile.setExtractStatus("ok");
                        imageFile.setExtractNote("从压缩包 " + archive.getFileName() + " 解压");
                        fileMapper.insert(imageFile);
                        newFileCount++;

                    } else if (EXCEL_EXTENSIONS.contains(ext)) {
                        // Excel 文件 → 分析内容 → 创建 EvidenceFile + OcrResult
                        String summary;
                        try {
                            summary = ExcelAnalyzer.analyzeExcel(new File(ef.getStoredPath()));
                        } catch (Exception e) {
                            log.warn("Excel 分析失败: {}", ef.getFileName(), e);
                            summary = "【Excel文件】" + ef.getFileName() + "（分析失败: " + e.getMessage() + "）";
                        }

                        EvidenceFile tableFile = new EvidenceFile();
                        tableFile.setRunId(runId);
                        tableFile.setSectionId(archive.getSectionId());
                        tableFile.setSeq(++seq);
                        tableFile.setFileType("table");
                        tableFile.setSourceMethod("archive_extract");
                        tableFile.setStoredPath(ef.getStoredPath());
                        tableFile.setFileName(ef.getFileName());
                        tableFile.setFileExtension(ext);
                        tableFile.setFileSize(ef.getFileSize());
                        tableFile.setContainsRar(false);
                        tableFile.setParentFileId(archive.getId());
                        tableFile.setExtractStatus("ok");
                        tableFile.setExtractNote("从压缩包 " + archive.getFileName() + " 解压并分析");
                        fileMapper.insert(tableFile);

                        // 直接创建 OcrResult，复用现有聚合流程
                        OcrResult ocrResult = new OcrResult();
                        ocrResult.setEvidenceFileId(tableFile.getId());
                        ocrResult.setRunId(runId);
                        ocrResult.setOcrText(summary);
                        ocrResult.setConfidence(BigDecimal.valueOf(1.0));
                        ocrResult.setOcrEngine("excel-analyzer");
                        ocrResult.setProcessingTimeMs(0L);
                        ocrResult.setStatus("done");
                        ocrMapper.insert(ocrResult);

                        newFileCount++;

                        logService.info(runId, "extract",
                                String.format("Excel分析完成: %s (来自 %s)",
                                        ef.getFileName(), archive.getFileName()));

                    } else if (".csv".equals(ext)) {
                        // CSV 文件 → 作为 table 类型保存（读取前几行作为摘要）
                        String summary = analyzeCsv(new File(ef.getStoredPath()));

                        EvidenceFile tableFile = new EvidenceFile();
                        tableFile.setRunId(runId);
                        tableFile.setSectionId(archive.getSectionId());
                        tableFile.setSeq(++seq);
                        tableFile.setFileType("table");
                        tableFile.setSourceMethod("archive_extract");
                        tableFile.setStoredPath(ef.getStoredPath());
                        tableFile.setFileName(ef.getFileName());
                        tableFile.setFileExtension(ext);
                        tableFile.setFileSize(ef.getFileSize());
                        tableFile.setContainsRar(false);
                        tableFile.setParentFileId(archive.getId());
                        tableFile.setExtractStatus("ok");
                        tableFile.setExtractNote("从压缩包 " + archive.getFileName() + " 解压");
                        fileMapper.insert(tableFile);

                        OcrResult ocrResult = new OcrResult();
                        ocrResult.setEvidenceFileId(tableFile.getId());
                        ocrResult.setRunId(runId);
                        ocrResult.setOcrText(summary);
                        ocrResult.setConfidence(BigDecimal.valueOf(1.0));
                        ocrResult.setOcrEngine("csv-analyzer");
                        ocrResult.setProcessingTimeMs(0L);
                        ocrResult.setStatus("done");
                        ocrMapper.insert(ocrResult);

                        newFileCount++;
                    } else {
                        log.debug("跳过不支持的文件类型: {} ({})", ef.getFileName(), ext);
                    }
                }

                // 更新原始 archive 的状态
                archive.setExtractStatus("extracted");
                archive.setExtractNote("已解压，提取 " + extracted.size() + " 个文件");
                fileMapper.updateById(archive);

            } catch (Exception e) {
                log.error("压缩包解压失败: {}", archive.getFileName(), e);
                logService.warn(runId, "extract",
                        "压缩包解压失败: " + archive.getFileName() + " - " + e.getMessage());
                archive.setExtractStatus("error");
                archive.setExtractNote("解压失败: " + e.getMessage());
                fileMapper.updateById(archive);
            }
        }

        logService.info(runId, "extract",
                String.format("压缩包解压完成: 处理 %d 个压缩包，新增 %d 个文件",
                        archives.size(), newFileCount));

        // 更新每个章节的实际文件数（含压缩包解压出来的）
        updateSectionEvidenceCounts(runId);

        return newFileCount;
    }

    /**
     * 更新每个章节的 evidenceCount 为实际有效文件数（含压缩包解压的子文件）
     */
    private void updateSectionEvidenceCounts(Long runId) {
        List<ChapterSection> sections = sectionMapper.selectList(
                new LambdaQueryWrapper<ChapterSection>().eq(ChapterSection::getRunId, runId));

        for (ChapterSection section : sections) {
            long count = fileMapper.selectCount(
                    new LambdaQueryWrapper<EvidenceFile>()
                            .eq(EvidenceFile::getRunId, runId)
                            .eq(EvidenceFile::getSectionId, section.getId())
                            .eq(EvidenceFile::getExtractStatus, "ok")
            );
            section.setEvidenceCount((int) count);
            sectionMapper.updateById(section);
        }
    }

    /**
     * 获取当前 runId 下最大的 seq 值
     */
    private int getCurrentMaxSeq(Long runId) {
        List<EvidenceFile> files = fileMapper.selectList(
                new LambdaQueryWrapper<EvidenceFile>()
                        .eq(EvidenceFile::getRunId, runId)
                        .orderByDesc(EvidenceFile::getSeq)
                        .last("LIMIT 1")
        );
        return files.isEmpty() ? 0 : (files.get(0).getSeq() != null ? files.get(0).getSeq() : 0);
    }

    @Override
    @Async("taskExecutor")
    public void reExtractArchives(Long runId) {
        VerificationRun run = runMapper.selectById(runId);
        if (run == null) {
            logService.error(runId, "extract", "运行记录不存在");
            return;
        }

        logService.info(runId, "extract", "开始重新解压压缩包（清除旧数据）...");

        // 1. 删除从压缩包解压出来的子文件（parentFileId 不为空）
        List<EvidenceFile> childFiles = fileMapper.selectList(
                new LambdaQueryWrapper<EvidenceFile>()
                        .eq(EvidenceFile::getRunId, runId)
                        .isNotNull(EvidenceFile::getParentFileId)
        );
        for (EvidenceFile child : childFiles) {
            // 删除对应的 OcrResult
            ocrMapper.delete(new LambdaQueryWrapper<OcrResult>()
                    .eq(OcrResult::getEvidenceFileId, child.getId()));
            fileMapper.deleteById(child.getId());
        }
        logService.info(runId, "extract",
                String.format("已清除 %d 个旧解压文件", childFiles.size()));

        // 2. 重置所有 archive 类型文件的 extractStatus 为 "ok"
        List<EvidenceFile> archives = fileMapper.selectList(
                new LambdaQueryWrapper<EvidenceFile>()
                        .eq(EvidenceFile::getRunId, runId)
                        .eq(EvidenceFile::getFileType, "archive")
        );
        for (EvidenceFile archive : archives) {
            archive.setExtractStatus("ok");
            archive.setExtractNote(null);
            fileMapper.updateById(archive);
        }
        logService.info(runId, "extract",
                String.format("已重置 %d 个压缩包状态", archives.size()));

        // 3. 重新执行压缩包解压
        Path extractedDir = Paths.get(uploadDir, String.valueOf(runId), "extracted");
        int newFiles = extractArchives(runId, extractedDir);

        // 4. 更新统计
        long totalOk = fileMapper.selectCount(
                new LambdaQueryWrapper<EvidenceFile>()
                        .eq(EvidenceFile::getRunId, runId)
                        .eq(EvidenceFile::getExtractStatus, "ok")
        );
        run.setTotalEvidenceFiles((int) totalOk);
        run.setUpdatedAt(LocalDateTime.now());
        runMapper.updateById(run);

        logService.success(runId, "extract",
                String.format("重新解压完成: 新增 %d 个文件, 总有效文件 %d 个", newFiles, totalOk));
    }

    /**
     * 简单 CSV 文件分析：读取前若干行作为文本摘要
     */
    private String analyzeCsv(File csvFile) {
        StringBuilder sb = new StringBuilder();
        sb.append("【CSV文件分析】").append(csvFile.getName()).append("\n");

        try (java.io.BufferedReader reader = new java.io.BufferedReader(
                new java.io.InputStreamReader(new java.io.FileInputStream(csvFile), "UTF-8"))) {
            String line;
            int lineCount = 0;
            int totalLines = 0;
            int ipCount = 0;

            while ((line = reader.readLine()) != null) {
                totalLines++;
                if (lineCount < 6) {
                    if (lineCount == 0) {
                        sb.append("列名: ").append(line).append("\n");
                    } else {
                        sb.append("  第").append(lineCount + 1).append("行: ").append(line).append("\n");
                    }
                    lineCount++;
                }
                // 统计 IP
                java.util.regex.Matcher m = java.util.regex.Pattern
                        .compile("\\b\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\b")
                        .matcher(line);
                while (m.find()) ipCount++;
            }
            sb.append("总行数: ").append(totalLines).append("\n");
            if (ipCount > 0) {
                sb.append("IP地址数量: ").append(ipCount).append("\n");
            }
        } catch (Exception e) {
            sb.append("读取失败: ").append(e.getMessage()).append("\n");
        }

        return sb.toString();
    }
}
