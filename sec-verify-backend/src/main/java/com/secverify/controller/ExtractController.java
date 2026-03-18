package com.secverify.controller;

import com.secverify.dto.R;
import com.secverify.dto.resp.ExtractStatusResp;
import com.secverify.dto.resp.SectionDetailResp;
import com.secverify.entity.ChapterSection;
import com.secverify.entity.EvidenceFile;
import com.secverify.service.ExtractService;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

/**
 * 证据提取相关接口
 */
@RestController
@RequestMapping("/runs/{runId}")
@RequiredArgsConstructor
public class ExtractController {

    private final ExtractService extractService;

    /** 触发提取（异步） */
    @PostMapping("/extract")
    public R<Void> triggerExtract(@PathVariable Long runId) {
        extractService.triggerExtract(runId);
        return R.ok();
    }

    /** 重新解压压缩包（清除旧数据后重跑，异步） */
    @PostMapping("/re-extract-archives")
    public R<Void> reExtractArchives(@PathVariable Long runId) {
        extractService.reExtractArchives(runId);
        return R.ok();
    }

    /** 提取进度 */
    @GetMapping("/extract/status")
    public R<ExtractStatusResp> extractStatus(@PathVariable Long runId) {
        return R.ok(extractService.getStatus(runId));
    }

    /** 章节列表 */
    @GetMapping("/sections")
    public R<List<ChapterSection>> sections(@PathVariable Long runId) {
        return R.ok(extractService.listSections(runId));
    }

    /** 章节下文件（平铺列表） */
    @GetMapping("/sections/{sectionId}/files")
    public R<List<EvidenceFile>> sectionFiles(@PathVariable Long runId, @PathVariable Long sectionId) {
        return R.ok(extractService.listFilesBySection(runId, sectionId));
    }

    /** 章节详情：含文件层级结构（压缩包→子文件） */
    @GetMapping("/sections/{sectionId}/detail")
    public R<SectionDetailResp> sectionDetail(@PathVariable Long runId, @PathVariable Long sectionId) {
        return R.ok(extractService.getSectionDetail(runId, sectionId));
    }

    /** 全部章节详情（含文件层级结构） */
    @GetMapping("/sections-detail")
    public R<List<SectionDetailResp>> allSectionDetails(@PathVariable Long runId) {
        return R.ok(extractService.getAllSectionDetails(runId));
    }

    /** 全部证据文件（可按类型筛选） */
    @GetMapping("/files")
    public R<List<EvidenceFile>> files(@PathVariable Long runId,
                                       @RequestParam(required = false) String type,
                                       @RequestParam(required = false) String ext) {
        return R.ok(extractService.listFiles(runId, type, ext));
    }

    /** 文件内容流式下载（预览） */
    @GetMapping("/files/{fileId}/content")
    public ResponseEntity<Resource> fileContent(@PathVariable Long runId, @PathVariable Long fileId) {
        List<EvidenceFile> allFiles = extractService.listFiles(runId, null, null);
        EvidenceFile target = allFiles.stream()
                .filter(f -> f.getId().equals(fileId))
                .findFirst()
                .orElseThrow(() -> new RuntimeException("文件不存在: " + fileId));

        Path filePath = Paths.get(target.getStoredPath());
        Resource resource = new FileSystemResource(filePath);

        String contentType = guessContentType(target.getFileExtension());
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(contentType))
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + target.getFileName() + "\"")
                .body(resource);
    }

    private String guessContentType(String ext) {
        if (ext == null) return "application/octet-stream";
        switch (ext.toLowerCase()) {
            case ".png": return "image/png";
            case ".jpg": case ".jpeg": return "image/jpeg";
            case ".gif": return "image/gif";
            /* .emf/.wmf 不再支持展示和 OCR */
            case ".csv": return "text/csv";
            case ".pdf": return "application/pdf";
            default: return "application/octet-stream";
        }
    }
}
