package com.secverify.service.impl;

import com.secverify.entity.VerificationRun;
import com.secverify.mapper.VerificationRunMapper;
import com.secverify.service.UploadService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;

@Slf4j
@Service
@RequiredArgsConstructor
public class UploadServiceImpl implements UploadService {

    @Value("${app.upload-dir:./uploads}")
    private String uploadDir;

    private final VerificationRunMapper runMapper;

    @Override
    public void uploadDocx(Long runId, MultipartFile file) {
        VerificationRun run = runMapper.selectById(runId);
        if (run == null) {
            throw new RuntimeException("核验任务不存在: " + runId);
        }

        String originalName = file.getOriginalFilename();
        Path dir = Paths.get(uploadDir, String.valueOf(runId)).toAbsolutePath().normalize();
        try {
            Files.createDirectories(dir);
            Path target = dir.resolve("source.docx");
            // 使用绝对路径写入，避免 Tomcat 临时目录问题
            Files.copy(file.getInputStream(), target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);

            run.setDocxOriginalName(originalName);
            run.setDocxStoredPath(target.toString());
            run.setDocxFileSize(file.getSize());
            run.setUpdatedAt(LocalDateTime.now());
            runMapper.updateById(run);
            log.info("DOCX 上传成功: {} -> {}", originalName, target);
        } catch (IOException e) {
            throw new RuntimeException("DOCX 上传失败: " + e.getMessage(), e);
        }
    }

    @Override
    public void uploadXlsx(Long runId, MultipartFile file) {
        VerificationRun run = runMapper.selectById(runId);
        if (run == null) {
            throw new RuntimeException("核验任务不存在: " + runId);
        }

        String originalName = file.getOriginalFilename();
        Path dir = Paths.get(uploadDir, String.valueOf(runId)).toAbsolutePath().normalize();
        try {
            Files.createDirectories(dir);
            Path target = dir.resolve("requirements.xlsx");
            // 使用绝对路径写入，避免 Tomcat 临时目录问题
            Files.copy(file.getInputStream(), target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);

            run.setXlsxOriginalName(originalName);
            run.setXlsxStoredPath(target.toString());
            run.setXlsxFileSize(file.getSize());
            run.setUpdatedAt(LocalDateTime.now());
            runMapper.updateById(run);
            log.info("XLSX 上传成功: {} -> {}", originalName, target);
        } catch (IOException e) {
            throw new RuntimeException("XLSX 上传失败: " + e.getMessage(), e);
        }
    }
}
