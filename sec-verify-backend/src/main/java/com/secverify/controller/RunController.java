package com.secverify.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.secverify.dto.R;
import com.secverify.dto.req.CreateRunRequest;
import com.secverify.dto.resp.RunDetailResp;
import com.secverify.entity.VerificationRun;
import com.secverify.service.RunService;
import com.secverify.service.SseService;
import com.secverify.service.UploadService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import javax.validation.Valid;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 核验任务 CRUD + 文件上传 + SSE 日志
 */
@RestController
@RequestMapping("/runs")
@RequiredArgsConstructor
public class RunController {

    private final RunService runService;
    private final UploadService uploadService;
    private final SseService sseService;

    /** 创建核验任务 */
    @PostMapping
    public R<RunDetailResp> create(@RequestBody @Valid CreateRunRequest req) {
        VerificationRun run = runService.create(req.getName());
        return R.ok(RunDetailResp.from(run));
    }

    /** 历史列表（分页） */
    @GetMapping
    public R<Map<String, Object>> list(
            @RequestParam(defaultValue = "1") int pageNum,
            @RequestParam(defaultValue = "10") int pageSize) {
        IPage<VerificationRun> page = runService.page(pageNum, pageSize);
        List<RunDetailResp> records = page.getRecords().stream()
                .map(RunDetailResp::from)
                .collect(Collectors.toList());
        Map<String, Object> result = new HashMap<>();
        result.put("records", records);
        result.put("total", page.getTotal());
        result.put("pageNum", page.getCurrent());
        result.put("pageSize", page.getSize());
        return R.ok(result);
    }

    /** 任务详情 */
    @GetMapping("/{id}")
    public R<RunDetailResp> detail(@PathVariable Long id) {
        return R.ok(RunDetailResp.from(runService.getById(id)));
    }

    /** 删除任务 */
    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        runService.delete(id);
        return R.ok();
    }

    /** 上传 DOCX */
    @PostMapping("/{id}/upload/docx")
    public R<Void> uploadDocx(@PathVariable Long id, @RequestParam("file") MultipartFile file) {
        uploadService.uploadDocx(id, file);
        return R.ok();
    }

    /** 上传 XLSX */
    @PostMapping("/{id}/upload/xlsx")
    public R<Void> uploadXlsx(@PathVariable Long id, @RequestParam("file") MultipartFile file) {
        uploadService.uploadXlsx(id, file);
        return R.ok();
    }

    /** SSE 实时日志流 */
    @GetMapping("/{id}/logs")
    public SseEmitter logs(@PathVariable Long id) {
        return sseService.subscribe(id);
    }
}
