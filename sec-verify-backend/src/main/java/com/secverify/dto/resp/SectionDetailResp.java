package com.secverify.dto.resp;

import com.secverify.entity.ChapterSection;
import com.secverify.entity.EvidenceFile;
import lombok.Data;

import java.util.List;

/**
 * 章节详情响应，包含文件层级结构
 * 压缩包文件下挂解压出来的子文件
 */
@Data
public class SectionDetailResp {

    /** 章节信息 */
    private ChapterSection section;

    /** 直接文件列表（非压缩包解压的） */
    private List<EvidenceFile> directFiles;

    /** 压缩包及其子文件 */
    private List<ArchiveGroup> archiveGroups;

    /** 章节下总文件数（含解压文件） */
    private int totalFileCount;

    /**
     * 压缩包分组：一个压缩包 + 其解压出来的所有子文件
     */
    @Data
    public static class ArchiveGroup {
        /** 压缩包本身 */
        private EvidenceFile archive;
        /** 从该压缩包解压出来的子文件 */
        private List<EvidenceFile> children;
    }
}
