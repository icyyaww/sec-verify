package com.secverify.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.secverify.dto.resp.OcrStatusResp;
import com.secverify.entity.EvidenceFile;
import com.secverify.entity.OcrResult;
import com.secverify.entity.VerificationRun;
import com.secverify.mapper.EvidenceFileMapper;
import com.secverify.mapper.OcrResultMapper;
import com.secverify.mapper.VerificationRunMapper;
import com.secverify.service.LogService;
import com.secverify.service.OcrService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.*;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.*;

@Slf4j
@Service
@RequiredArgsConstructor
public class OcrServiceImpl implements OcrService {

    @Value("${app.ocr-service-url:http://localhost:8100}")
    private String ocrServiceUrl;

    private final OcrResultMapper ocrMapper;
    private final EvidenceFileMapper fileMapper;
    private final VerificationRunMapper runMapper;
    private final LogService logService;
    private final ObjectMapper objectMapper;

    // 支持 OCR 的图片扩展名
    private static final Set<String> OCR_EXTENSIONS = new HashSet<>(Arrays.asList(
            ".png", ".jpg", ".jpeg", ".bmp", ".tiff", ".tif"
    ));

    @Override
    @Async("taskExecutor")
    public void triggerOcr(Long runId) {
        VerificationRun run = runMapper.selectById(runId);
        if (run == null) return;

        run.setStatus("ocr_running");
        run.setUpdatedAt(LocalDateTime.now());
        runMapper.updateById(run);
        logService.info(runId, "ocr", "开始 OCR 识别...");

        // 获取所有图片类型文件
        List<EvidenceFile> imageFiles = fileMapper.selectList(
                new LambdaQueryWrapper<EvidenceFile>()
                        .eq(EvidenceFile::getRunId, runId)
                        .eq(EvidenceFile::getFileType, "image")
                        .eq(EvidenceFile::getExtractStatus, "ok")
        );

        logService.info(runId, "ocr", "共 " + imageFiles.size() + " 个图片文件待识别");
        int completed = 0;
        int failed = 0;
        int skipped = 0;

        RestTemplate restTemplate = new RestTemplate();

        for (EvidenceFile file : imageFiles) {
            String ext = file.getFileExtension();
            if (ext == null || !OCR_EXTENSIONS.contains(ext.toLowerCase())) {
                // 不支持的格式，跳过
                OcrResult ocr = new OcrResult();
                ocr.setEvidenceFileId(file.getId());
                ocr.setRunId(runId);
                ocr.setStatus("skipped");
                ocr.setSkipReason("不支持的格式: " + ext);
                ocrMapper.insert(ocr);
                skipped++;
                continue;
            }

            try {
                Path filePath = Paths.get(file.getStoredPath());
                if (!filePath.toFile().exists()) {
                    OcrResult ocr = new OcrResult();
                    ocr.setEvidenceFileId(file.getId());
                    ocr.setRunId(runId);
                    ocr.setStatus("failed");
                    ocr.setSkipReason("文件不存在");
                    ocrMapper.insert(ocr);
                    failed++;
                    continue;
                }

                // 调用 OCR 服务
                MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
                body.add("file", new FileSystemResource(filePath.toFile()));

                HttpHeaders headers = new HttpHeaders();
                headers.setContentType(MediaType.MULTIPART_FORM_DATA);
                HttpEntity<MultiValueMap<String, Object>> request = new HttpEntity<>(body, headers);

                ResponseEntity<Map> response = restTemplate.exchange(
                        ocrServiceUrl + "/ocr/image",
                        HttpMethod.POST, request, Map.class);

                Map<String, Object> result = response.getBody();
                if (result == null) throw new RuntimeException("OCR 服务返回空");

                OcrResult ocr = new OcrResult();
                ocr.setEvidenceFileId(file.getId());
                ocr.setRunId(runId);
                ocr.setOcrText((String) result.get("text"));

                Object confObj = result.get("confidence");
                if (confObj instanceof Number) {
                    ocr.setConfidence(BigDecimal.valueOf(((Number) confObj).doubleValue()));
                }

                Object timeObj = result.get("processing_time_ms");
                if (timeObj instanceof Number) {
                    ocr.setProcessingTimeMs(((Number) timeObj).longValue());
                }

                String status = (String) result.get("status");
                ocr.setStatus(status != null ? status : "done");
                ocr.setOcrEngine("paddleocr");

                if (result.get("skip_reason") != null) {
                    ocr.setSkipReason((String) result.get("skip_reason"));
                }

                ocrMapper.insert(ocr);
                completed++;

                if (completed % 10 == 0) {
                    logService.info(runId, "ocr", String.format(
                            "OCR 进度: %d/%d 完成, %d 失败, %d 跳过",
                            completed, imageFiles.size(), failed, skipped));
                }

            } catch (Exception e) {
                log.warn("OCR 识别失败: fileId={}, error={}", file.getId(), e.getMessage());
                OcrResult ocr = new OcrResult();
                ocr.setEvidenceFileId(file.getId());
                ocr.setRunId(runId);
                ocr.setStatus("failed");
                ocr.setSkipReason(e.getMessage());
                ocrMapper.insert(ocr);
                failed++;
            }
        }

        run.setStatus("ocr_done");
        run.setUpdatedAt(LocalDateTime.now());
        runMapper.updateById(run);

        logService.success(runId, "ocr", String.format(
                "OCR 识别完成: %d 成功, %d 失败, %d 跳过",
                completed, failed, skipped));
    }

    @Override
    public OcrStatusResp getStatus(Long runId) {
        OcrStatusResp resp = new OcrStatusResp();

        long total = fileMapper.selectCount(
                new LambdaQueryWrapper<EvidenceFile>()
                        .eq(EvidenceFile::getRunId, runId)
                        .eq(EvidenceFile::getFileType, "image")
                        .eq(EvidenceFile::getExtractStatus, "ok"));
        resp.setTotal((int) total);

        long completed = ocrMapper.selectCount(
                new LambdaQueryWrapper<OcrResult>()
                        .eq(OcrResult::getRunId, runId)
                        .eq(OcrResult::getStatus, "done"));
        resp.setCompleted((int) completed);

        long failed = ocrMapper.selectCount(
                new LambdaQueryWrapper<OcrResult>()
                        .eq(OcrResult::getRunId, runId)
                        .eq(OcrResult::getStatus, "failed"));
        resp.setFailed((int) failed);

        long skipped = ocrMapper.selectCount(
                new LambdaQueryWrapper<OcrResult>()
                        .eq(OcrResult::getRunId, runId)
                        .eq(OcrResult::getStatus, "skipped"));
        resp.setSkipped((int) skipped);

        VerificationRun run = runMapper.selectById(runId);
        resp.setStatus(run != null ? run.getStatus() : "unknown");

        return resp;
    }

    @Override
    public OcrResult getByFileId(Long fileId) {
        return ocrMapper.selectOne(
                new LambdaQueryWrapper<OcrResult>()
                        .eq(OcrResult::getEvidenceFileId, fileId)
                        .orderByDesc(OcrResult::getId)
                        .last("LIMIT 1")
        );
    }
}
