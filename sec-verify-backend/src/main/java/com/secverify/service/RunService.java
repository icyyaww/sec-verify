package com.secverify.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.secverify.entity.VerificationRun;

/**
 * 核验任务服务接口
 */
public interface RunService {

    VerificationRun create(String name);

    VerificationRun getById(Long id);

    IPage<VerificationRun> page(int pageNum, int pageSize);

    void delete(Long id);

    void updateStatus(Long id, String status);

    VerificationRun updateRun(VerificationRun run);
}
