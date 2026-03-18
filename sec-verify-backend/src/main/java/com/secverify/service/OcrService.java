package com.secverify.service;

import com.secverify.dto.resp.OcrStatusResp;
import com.secverify.entity.OcrResult;

/**
 * OCR 识别服务
 */
public interface OcrService {

    /** 异步触发 OCR */
    void triggerOcr(Long runId);

    /** OCR 进度 */
    OcrStatusResp getStatus(Long runId);

    /** 单文件 OCR 结果 */
    OcrResult getByFileId(Long fileId);
}
