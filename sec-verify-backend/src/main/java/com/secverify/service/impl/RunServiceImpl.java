package com.secverify.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.secverify.entity.VerificationRun;
import com.secverify.mapper.*;
import com.secverify.service.RunService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class RunServiceImpl implements RunService {

    private final VerificationRunMapper runMapper;
    private final ChapterSectionMapper sectionMapper;
    private final EvidenceFileMapper fileMapper;
    private final OcrResultMapper ocrMapper;
    private final RequirementItemMapper reqMapper;
    private final MatchResultMapper matchMapper;
    private final EvidenceChainMapper chainMapper;
    private final ExtractionLogMapper logMapper;

    @Override
    public VerificationRun create(String name) {
        VerificationRun run = new VerificationRun();
        run.setName(name);
        run.setStatus("uploading");
        run.setCreatedAt(LocalDateTime.now());
        run.setUpdatedAt(LocalDateTime.now());
        runMapper.insert(run);
        return run;
    }

    @Override
    public VerificationRun getById(Long id) {
        VerificationRun run = runMapper.selectById(id);
        if (run == null) {
            throw new RuntimeException("核验任务不存在: " + id);
        }
        return run;
    }

    @Override
    public IPage<VerificationRun> page(int pageNum, int pageSize) {
        return runMapper.selectPage(
                new Page<>(pageNum, pageSize),
                new LambdaQueryWrapper<VerificationRun>().orderByDesc(VerificationRun::getCreatedAt)
        );
    }

    @Override
    @Transactional
    public void delete(Long id) {
        // 级联删除由数据库外键 ON DELETE CASCADE 处理
        runMapper.deleteById(id);
    }

    @Override
    public void updateStatus(Long id, String status) {
        VerificationRun run = new VerificationRun();
        run.setId(id);
        run.setStatus(status);
        run.setUpdatedAt(LocalDateTime.now());
        runMapper.updateById(run);
    }

    @Override
    public VerificationRun updateRun(VerificationRun run) {
        run.setUpdatedAt(LocalDateTime.now());
        runMapper.updateById(run);
        return runMapper.selectById(run.getId());
    }
}
