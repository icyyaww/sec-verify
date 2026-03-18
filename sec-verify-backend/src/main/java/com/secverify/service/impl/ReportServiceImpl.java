package com.secverify.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.secverify.entity.*;
import com.secverify.mapper.*;
import com.secverify.service.LogService;
import com.secverify.service.ReportService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.xwpf.usermodel.*;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.FileOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

@Slf4j
@Service
@RequiredArgsConstructor
public class ReportServiceImpl implements ReportService {

    @Value("${app.upload-dir:./uploads}")
    private String uploadDir;

    private final VerificationRunMapper runMapper;
    private final RequirementItemMapper reqMapper;
    private final MatchResultMapper matchMapper;
    private final ChapterSectionMapper sectionMapper;
    private final LogService logService;

    @Override
    public String generate(Long runId) {
        VerificationRun run = runMapper.selectById(runId);
        if (run == null) throw new RuntimeException("任务不存在");

        logService.info(runId, "report", "开始生成核验报告(DOCX)...");

        List<RequirementItem> requirements = reqMapper.selectList(
                new LambdaQueryWrapper<RequirementItem>()
                        .eq(RequirementItem::getRunId, runId)
                        .orderByAsc(RequirementItem::getSortOrder));

        List<MatchResult> matchResults = matchMapper.selectList(
                new LambdaQueryWrapper<MatchResult>()
                        .eq(MatchResult::getRunId, runId));

        List<ChapterSection> sections = sectionMapper.selectList(
                new LambdaQueryWrapper<ChapterSection>()
                        .eq(ChapterSection::getRunId, runId)
                        .orderByAsc(ChapterSection::getSortOrder));

        String now = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));

        try (XWPFDocument doc = new XWPFDocument()) {

            // ===== 1. 大标题 =====
            XWPFParagraph titlePara = doc.createParagraph();
            titlePara.setAlignment(ParagraphAlignment.CENTER);
            titlePara.setSpacingAfter(200);
            XWPFRun titleRun = titlePara.createRun();
            titleRun.setText("安全验收核验报告");
            titleRun.setBold(true);
            titleRun.setFontSize(22);
            titleRun.setFontFamily("微软雅黑");

            // ===== 2. 任务信息表 =====
            addHeading(doc, "任务信息");
            XWPFTable infoTable = doc.createTable(6, 4);
            setTableWidth(infoTable, 9000);
            // 2列×3行布局
            String[][] infoData = {
                    {"任务名称", run.getName(), "生成时间", now},
                    {"DOCX 文件", str(run.getDocxOriginalName()), "XLSX 文件", str(run.getXlsxOriginalName())},
                    {"证据文件数", str(run.getTotalEvidenceFiles()), "章节数", String.valueOf(sections.size())},
                    {"需求总数", String.valueOf(requirements.size()), "通过数", str(run.getPassCount())},
                    {"未通过数", str(run.getFailCount()), "通过率", run.getPassRate() != null ? run.getPassRate() + "%" : "-"},
                    {"报告生成方式", "AI自动核验", "", ""},
            };
            for (int r = 0; r < infoData.length; r++) {
                for (int c = 0; c < 4; c++) {
                    XWPFTableCell cell = infoTable.getRow(r).getCell(c);
                    setCellText(cell, infoData[r][c], c % 2 == 0); // 偶数列加粗（标签列）
                    if (c % 2 == 0) {
                        setCellShading(cell, "D9E2F3"); // 浅蓝背景
                    }
                }
            }

            addBlankPara(doc);

            // ===== 3. 核验结果统计 =====
            addHeading(doc, "核验结果统计");
            XWPFTable statTable = doc.createTable(2, 4);
            setTableWidth(statTable, 9000);
            // 表头
            String[] statHeaders = {"需求总数", "通过", "未通过", "通过率"};
            String[] statValues = {
                    String.valueOf(requirements.size()),
                    str(run.getPassCount()),
                    str(run.getFailCount()),
                    run.getPassRate() != null ? run.getPassRate() + "%" : "-"
            };
            for (int c = 0; c < 4; c++) {
                XWPFTableCell hc = statTable.getRow(0).getCell(c);
                setCellText(hc, statHeaders[c], true);
                setCellShading(hc, "2F5496"); // 深蓝背景
                setFontColor(hc, "FFFFFF"); // 白色文字
                XWPFTableCell vc = statTable.getRow(1).getCell(c);
                setCellText(vc, statValues[c], true);
                setCellAlignment(vc, ParagraphAlignment.CENTER);
            }

            addBlankPara(doc);

            // ===== 4. 核验明细 =====
            addHeading(doc, "核验明细");
            // 列: 序号、验收项、判定结果、证据数、判定原因、人工修改、人工原因
            int detailCols = 7;
            XWPFTable detailTable = doc.createTable(requirements.size() + 1, detailCols);
            setTableWidth(detailTable, 9000);

            // 表头
            String[] detailHeaders = {"序号", "验收项", "判定结果", "证据数", "判定原因", "人工修改", "人工原因"};
            int[] colWidths = {600, 1800, 800, 600, 3000, 800, 1400};
            for (int c = 0; c < detailCols; c++) {
                XWPFTableCell hc = detailTable.getRow(0).getCell(c);
                setCellText(hc, detailHeaders[c], true);
                setCellShading(hc, "2F5496");
                setFontColor(hc, "FFFFFF");
                setCellAlignment(hc, ParagraphAlignment.CENTER);
                setCellWidth(hc, colWidths[c]);
            }

            // 数据行
            for (int i = 0; i < requirements.size(); i++) {
                RequirementItem req = requirements.get(i);
                MatchResult mr = matchResults.stream()
                        .filter(m -> m.getRequirementId().equals(req.getId()))
                        .findFirst().orElse(null);

                String finalVerdict = "-";
                if (mr != null) {
                    finalVerdict = mr.getManualVerdict() != null ? mr.getManualVerdict() : mr.getVerdict();
                }

                String itemName = req.getCategory() != null && !req.getCategory().isEmpty()
                        ? req.getCategory()
                        : (req.getReqName() != null && !req.getReqName().isEmpty() ? req.getReqName() : req.getReqCode());

                String reason = mr != null && mr.getMissReason() != null ? mr.getMissReason() : "-";
                int evidenceCount = mr != null && mr.getMatchedEvidenceCount() != null ? mr.getMatchedEvidenceCount() : 0;
                boolean hasManual = mr != null && mr.getManualVerdict() != null;
                String manualLabel = hasManual ? (mr.getManualVerdict().equals("PASS") ? "人工通过" : "人工未通过") : "-";
                String manualReason = hasManual && mr.getManualReason() != null ? mr.getManualReason() : "-";

                XWPFTableRow row = detailTable.getRow(i + 1);

                // 序号
                setCellText(row.getCell(0), String.valueOf(i + 1), false);
                setCellAlignment(row.getCell(0), ParagraphAlignment.CENTER);

                // 验收项
                setCellText(row.getCell(1), itemName, false);

                // 判定结果（带颜色）
                XWPFTableCell verdictCell = row.getCell(2);
                boolean isPass = "PASS".equals(finalVerdict);
                setCellText(verdictCell, isPass ? "通过" : "未通过", true);
                setCellShading(verdictCell, isPass ? "E2EFDA" : "FCE4EC"); // 绿底/红底
                setFontColor(verdictCell, isPass ? "375623" : "C62828");
                setCellAlignment(verdictCell, ParagraphAlignment.CENTER);

                // 证据数
                setCellText(row.getCell(3), String.valueOf(evidenceCount), false);
                setCellAlignment(row.getCell(3), ParagraphAlignment.CENTER);

                // 判定原因
                setCellText(row.getCell(4), reason, false);
                setCellFontSize(row.getCell(4), 9);

                // 人工修改
                XWPFTableCell manualCell = row.getCell(5);
                setCellText(manualCell, manualLabel, false);
                setCellAlignment(manualCell, ParagraphAlignment.CENTER);
                if (hasManual) {
                    setCellShading(manualCell, "FFF3E0");
                    setFontColor(manualCell, "E65100");
                }

                // 人工原因
                setCellText(row.getCell(6), manualReason, false);
                setCellFontSize(row.getCell(6), 9);

                // 奇偶行交替背景
                if (i % 2 == 1) {
                    for (int c = 0; c < detailCols; c++) {
                        XWPFTableCell cell = row.getCell(c);
                        // 仅对没有特殊背景的单元格设置
                        if (c != 2 && !(c == 5 && hasManual)) {
                            setCellShading(cell, "F5F5F5");
                        }
                    }
                }
            }

            addBlankPara(doc);

            // ===== 5. 页脚 =====
            XWPFParagraph footerPara = doc.createParagraph();
            footerPara.setAlignment(ParagraphAlignment.CENTER);
            footerPara.setSpacingBefore(400);
            XWPFRun footerRun = footerPara.createRun();
            footerRun.setText("本报告由 sec-verify 系统自动生成 · " + now);
            footerRun.setFontSize(9);
            footerRun.setColor("999999");
            footerRun.setFontFamily("微软雅黑");

            // ---- 保存文件 ----
            Path reportDir = Paths.get(uploadDir, String.valueOf(runId));
            Files.createDirectories(reportDir);
            Path reportPath = reportDir.resolve("report.docx");

            try (FileOutputStream fos = new FileOutputStream(reportPath.toFile())) {
                doc.write(fos);
            }

            run.setReportPath(reportPath.toString());
            run.setUpdatedAt(LocalDateTime.now());
            runMapper.updateById(run);

            logService.success(runId, "report", "报告生成完成: " + reportPath.getFileName());

            // 返回 JSON 摘要给前端页面预览
            return buildSummaryJson(run, now, requirements, matchResults, sections);

        } catch (IOException e) {
            logService.error(runId, "report", "报告生成失败: " + e.getMessage());
            throw new RuntimeException("报告生成失败", e);
        }
    }

    // ============ Word 工具方法 ============

    /** 添加二级标题 */
    private void addHeading(XWPFDocument doc, String text) {
        XWPFParagraph p = doc.createParagraph();
        p.setSpacingBefore(200);
        p.setSpacingAfter(100);
        XWPFRun r = p.createRun();
        r.setText(text);
        r.setBold(true);
        r.setFontSize(14);
        r.setFontFamily("微软雅黑");
        r.setColor("2F5496");
    }

    /** 添加空段落 */
    private void addBlankPara(XWPFDocument doc) {
        XWPFParagraph p = doc.createParagraph();
        p.setSpacingAfter(0);
        p.setSpacingBefore(0);
    }

    /** 设置表格总宽度 */
    private void setTableWidth(XWPFTable table, int widthTwips) {
        CTTblPr tblPr = table.getCTTbl().getTblPr();
        if (tblPr == null) tblPr = table.getCTTbl().addNewTblPr();
        CTTblWidth tw = tblPr.isSetTblW() ? tblPr.getTblW() : tblPr.addNewTblW();
        tw.setW(BigInteger.valueOf(widthTwips));
        tw.setType(STTblWidth.DXA);
    }

    /** 设置单元格宽度 */
    private void setCellWidth(XWPFTableCell cell, int widthTwips) {
        CTTcPr tcPr = cell.getCTTc().isSetTcPr() ? cell.getCTTc().getTcPr() : cell.getCTTc().addNewTcPr();
        CTTblWidth tw = tcPr.isSetTcW() ? tcPr.getTcW() : tcPr.addNewTcW();
        tw.setW(BigInteger.valueOf(widthTwips));
        tw.setType(STTblWidth.DXA);
    }

    /** 设置单元格文本 */
    private void setCellText(XWPFTableCell cell, String text, boolean bold) {
        // 清除默认段落
        cell.removeParagraph(0);
        XWPFParagraph p = cell.addParagraph();
        p.setSpacingAfter(0);
        p.setSpacingBefore(0);
        XWPFRun r = p.createRun();
        r.setText(text != null ? text : "-");
        r.setFontSize(10);
        r.setFontFamily("微软雅黑");
        if (bold) r.setBold(true);
        // 垂直居中
        CTTcPr tcPr = cell.getCTTc().isSetTcPr() ? cell.getCTTc().getTcPr() : cell.getCTTc().addNewTcPr();
        tcPr.addNewVAlign().setVal(STVerticalJc.CENTER);
    }

    /** 设置单元格背景色 */
    private void setCellShading(XWPFTableCell cell, String hexColor) {
        CTTcPr tcPr = cell.getCTTc().isSetTcPr() ? cell.getCTTc().getTcPr() : cell.getCTTc().addNewTcPr();
        CTShd shd = tcPr.isSetShd() ? tcPr.getShd() : tcPr.addNewShd();
        shd.setFill(hexColor);
        shd.setVal(STShd.CLEAR);
    }

    /** 设置单元格文字颜色 */
    private void setFontColor(XWPFTableCell cell, String hexColor) {
        for (XWPFParagraph p : cell.getParagraphs()) {
            for (XWPFRun r : p.getRuns()) {
                r.setColor(hexColor);
            }
        }
    }

    /** 设置单元格文字大小 */
    private void setCellFontSize(XWPFTableCell cell, int size) {
        for (XWPFParagraph p : cell.getParagraphs()) {
            for (XWPFRun r : p.getRuns()) {
                r.setFontSize(size);
            }
        }
    }

    /** 设置单元格水平对齐 */
    private void setCellAlignment(XWPFTableCell cell, ParagraphAlignment alignment) {
        for (XWPFParagraph p : cell.getParagraphs()) {
            p.setAlignment(alignment);
        }
    }

    /** null 安全转字符串 */
    private String str(Object val) {
        return val != null ? String.valueOf(val) : "-";
    }

    // ============ JSON 摘要 ============

    /** 构建 JSON 摘要字符串（供前端预览） */
    private String buildSummaryJson(VerificationRun run, String generatedAt,
                                    List<RequirementItem> requirements,
                                    List<MatchResult> matchResults,
                                    List<ChapterSection> sections) {
        try {
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("taskName", run.getName());
            summary.put("generatedAt", generatedAt);
            summary.put("docxFileName", run.getDocxOriginalName());
            summary.put("xlsxFileName", run.getXlsxOriginalName());
            summary.put("totalEvidenceFiles", run.getTotalEvidenceFiles());
            summary.put("totalRequirements", requirements.size());
            summary.put("totalSections", sections.size());
            summary.put("passCount", run.getPassCount());
            summary.put("failCount", run.getFailCount());
            summary.put("passRate", run.getPassRate());

            List<Map<String, Object>> details = new ArrayList<>();
            for (RequirementItem req : requirements) {
                MatchResult mr = matchResults.stream()
                        .filter(m -> m.getRequirementId().equals(req.getId()))
                        .findFirst().orElse(null);

                Map<String, Object> item = new LinkedHashMap<>();
                String itemName = req.getCategory() != null && !req.getCategory().isEmpty()
                        ? req.getCategory()
                        : (req.getReqName() != null && !req.getReqName().isEmpty() ? req.getReqName() : req.getReqCode());
                item.put("name", itemName);

                String finalVerdict = "-";
                if (mr != null) {
                    finalVerdict = mr.getManualVerdict() != null ? mr.getManualVerdict() : mr.getVerdict();
                }
                item.put("verdict", finalVerdict);
                item.put("evidenceCount", mr != null && mr.getMatchedEvidenceCount() != null ? mr.getMatchedEvidenceCount() : 0);
                item.put("reason", mr != null && mr.getMissReason() != null ? mr.getMissReason() : "");
                item.put("manualVerdict", mr != null ? mr.getManualVerdict() : null);
                item.put("manualReason", mr != null && mr.getManualReason() != null ? mr.getManualReason() : "");
                details.add(item);
            }
            summary.put("details", details);

            return new ObjectMapper().writeValueAsString(summary);
        } catch (Exception e) {
            return "{}";
        }
    }

    @Override
    public String getReportPath(Long runId) {
        VerificationRun run = runMapper.selectById(runId);
        return run != null ? run.getReportPath() : null;
    }
}
