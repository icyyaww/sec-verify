package com.secverify.controller;

import com.secverify.dto.R;
import com.secverify.entity.VerificationRun;
import com.secverify.mapper.VerificationRunMapper;
import com.secverify.service.ReportService;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.file.Path;
import java.nio.file.Paths;

@RestController
@RequestMapping("/runs/{runId}")
@RequiredArgsConstructor
public class ReportController {

    private final ReportService reportService;
    private final VerificationRunMapper runMapper;

    /** 生成报告 */
    @PostMapping("/report")
    public R<String> generate(@PathVariable Long runId) {
        String content = reportService.generate(runId);
        return R.ok(content);
    }

    /** 下载报告（DOCX 格式），文件名为「任务名_核验报告.docx」 */
    @GetMapping("/report/download")
    public ResponseEntity<Resource> download(@PathVariable Long runId) {
        String reportPath = reportService.getReportPath(runId);
        if (reportPath == null) {
            return ResponseEntity.notFound().build();
        }

        Path path = Paths.get(reportPath);
        Resource resource = new FileSystemResource(path);

        // 用任务名称作为下载文件名
        VerificationRun run = runMapper.selectById(runId);
        String taskName = (run != null && run.getName() != null) ? run.getName() : "核验报告";
        String filename = taskName + "_核验报告.docx";
        String encodedFilename;
        try {
            encodedFilename = URLEncoder.encode(filename, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException e) {
            encodedFilename = "report.docx";
        }

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename*=UTF-8''" + encodedFilename)
                .body(resource);
    }
}
