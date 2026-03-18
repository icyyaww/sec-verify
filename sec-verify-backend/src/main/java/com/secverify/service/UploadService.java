package com.secverify.service;

import org.springframework.web.multipart.MultipartFile;

/**
 * 文件上传服务
 */
public interface UploadService {

    /** 上传 DOCX 文件 */
    void uploadDocx(Long runId, MultipartFile file);

    /** 上传 XLSX 文件 */
    void uploadXlsx(Long runId, MultipartFile file);
}
