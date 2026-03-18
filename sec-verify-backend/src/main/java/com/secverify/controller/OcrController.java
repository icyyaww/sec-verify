package com.secverify.controller;

import com.secverify.dto.R;
import com.secverify.dto.resp.OcrStatusResp;
import com.secverify.entity.OcrResult;
import com.secverify.service.OcrService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/runs/{runId}")
@RequiredArgsConstructor
public class OcrController {

    private final OcrService ocrService;

    /** 触发 OCR（异步） */
    @PostMapping("/ocr")
    public R<Void> triggerOcr(@PathVariable Long runId) {
        ocrService.triggerOcr(runId);
        return R.ok();
    }

    /** OCR 进度 */
    @GetMapping("/ocr/status")
    public R<OcrStatusResp> ocrStatus(@PathVariable Long runId) {
        return R.ok(ocrService.getStatus(runId));
    }

    /** 单文件 OCR 结果 */
    @GetMapping("/files/{fileId}/ocr")
    public R<OcrResult> fileOcr(@PathVariable Long runId, @PathVariable Long fileId) {
        return R.ok(ocrService.getByFileId(fileId));
    }
}
