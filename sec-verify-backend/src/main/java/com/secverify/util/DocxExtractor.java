package com.secverify.util;

import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.poifs.filesystem.DirectoryEntry;
import org.apache.poi.poifs.filesystem.DocumentInputStream;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.BiConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

/**
 * DOCX 第8章证据文件提取器
 * 移植自 extract_chapter8_assets.py
 */
@Slf4j
public class DocxExtractor {

    // XML 命名空间
    private static final String NS_W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    private static final String NS_R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String NS_A = "http://schemas.openxmlformats.org/drawingml/2006/main";
    private static final String NS_V = "urn:schemas-microsoft-com:vml";
    private static final String NS_O = "urn:schemas-microsoft-com:office:office";

    // 第8章标题匹配
    private static final Pattern SECTION_PATTERN = Pattern.compile("^(8\\.\\d+(?:\\.\\d+)*)\\s*(.+)$");
    private static final Pattern CH9_PATTERN = Pattern.compile("^(第\\s*9\\s*章|9(?:\\.|、|\\s).*)");
    private static final Pattern TOC_PATTERN = Pattern.compile("\\.{3,}\\d+$");

    /** 提取结果 */
    @Data
    public static class ExtractResult {
        private int imageCount;
        private int tableCount;
        private int archiveCount;
        private int embeddedTotal;
        private List<SectionInfo> sections = new ArrayList<>();
        private List<FileInfo> files = new ArrayList<>();
    }

    @Data
    public static class SectionInfo {
        private String sectionNumber;
        private String sectionTitle;
        private int sortOrder;
        private int evidenceCount;
    }

    @Data
    public static class FileInfo {
        private String fileType;   // image/table/archive/embedded
        private String sourceMethod;
        private String originalRid;
        private String originalTarget;
        private String storedPath;
        private String fileName;
        private String fileExtension;
        private long fileSize;
        private boolean containsRar;
        private String extractStatus; // ok/missing/error/skip
        private String extractNote;
        private String sectionNumber; // 属于哪个章节
    }

    /**
     * 提取第8章所有证据文件
     *
     * @param docxPath DOCX 文件路径
     * @param outputDir 输出目录
     * @param logger 日志回调 (level, message)
     * @return 提取结果
     */
    public static ExtractResult extract(Path docxPath, Path outputDir,
                                         BiConsumer<String, String> logger) throws Exception {
        if (logger == null) {
            logger = (level, msg) -> log.info("[{}] {}", level, msg);
        }

        Files.createDirectories(outputDir);
        Path imagesDir = outputDir.resolve("images");
        Path tablesDir = outputDir.resolve("tables");
        Files.createDirectories(imagesDir);
        Files.createDirectories(tablesDir);

        ExtractResult result = new ExtractResult();

        try (ZipFile zip = new ZipFile(docxPath.toFile())) {
            logger.accept("INFO", "打开 DOCX 文件: " + docxPath.getFileName());

            // 解析 document.xml
            Document docXml = parseXml(zip, "word/document.xml");
            if (docXml == null) {
                throw new RuntimeException("无法解析 word/document.xml");
            }

            // 解析关系文件
            Document relXml = parseXml(zip, "word/_rels/document.xml.rels");
            Map<String, String[]> relationships = parseRelationships(relXml);
            Set<String> allNames = new HashSet<>();
            zip.stream().forEach(e -> allNames.add(e.getName()));

            // 获取 body 子元素
            NodeList bodyList = docXml.getElementsByTagNameNS(NS_W, "body");
            if (bodyList.getLength() == 0) {
                throw new RuntimeException("Word 文档缺少 body 结构");
            }
            Element body = (Element) bodyList.item(0);
            List<Element> bodyElements = getChildElements(body);

            logger.accept("INFO", "文档共 " + bodyElements.size() + " 个 body 元素");

            // 定位第8章
            int startIdx = detectChapter8Start(bodyElements);
            int endIdx = detectChapter8End(bodyElements, startIdx);
            logger.accept("SUCCESS", "第8章范围: 元素 " + startIdx + " ~ " + endIdx +
                    " (共 " + (endIdx - startIdx) + " 个元素)");

            // 跟踪当前章节
            String currentSection = "";
            Map<String, SectionInfo> sectionMap = new LinkedHashMap<>();
            Map<String, Integer> sectionFileCounts = new HashMap<>();
            int sortOrder = 0;

            int imageCount = 0;
            int tableCount = 0;

            for (int idx = startIdx; idx < endIdx; idx++) {
                Element element = bodyElements.get(idx);
                String tagLocal = element.getLocalName();

                // 检查段落是否为章节标题
                if ("p".equals(tagLocal)) {
                    String text = getParagraphText(element);
                    if (!text.isEmpty()) {
                        Matcher m = SECTION_PATTERN.matcher(text);
                        if (m.matches()) {
                            currentSection = m.group(1);
                            String title = m.group(2).trim();
                            if (!sectionMap.containsKey(currentSection)) {
                                SectionInfo si = new SectionInfo();
                                si.setSectionNumber(currentSection);
                                si.setSectionTitle(title);
                                si.setSortOrder(sortOrder++);
                                sectionMap.put(currentSection, si);
                                logger.accept("INFO", "发现章节: " + currentSection + " " + title);
                            }
                        }
                    }
                }

                // 提取表格
                if ("tbl".equals(tagLocal)) {
                    tableCount++;
                    String csvName = String.format("table_%04d.csv", tableCount);
                    Path csvPath = tablesDir.resolve(csvName);
                    extractTable(element, csvPath);

                    FileInfo fi = new FileInfo();
                    fi.setFileType("table");
                    fi.setSourceMethod("w:tbl");
                    fi.setStoredPath(csvPath.toString());
                    fi.setFileName(csvName);
                    fi.setFileExtension(".csv");
                    fi.setFileSize(Files.size(csvPath));
                    fi.setExtractStatus("ok");
                    fi.setSectionNumber(currentSection);
                    result.getFiles().add(fi);
                    incCount(sectionFileCounts, currentSection);
                }

                // 提取图片 (drawing > blip)
                List<Element> blips = findElementsNS(element, NS_A, "blip");
                for (Element blip : blips) {
                    String rid = blip.getAttributeNS(NS_R, "embed");
                    if (rid.isEmpty()) {
                        rid = blip.getAttributeNS(NS_R, "link");
                    }
                    if (rid.isEmpty()) continue;

                    String[] rel = relationships.get(rid);
                    if (rel == null || !rel[0].endsWith("/image")) continue;

                    imageCount++;
                    String target = rel[1];

                    if (!allNames.contains(target)) {
                        FileInfo fi = new FileInfo();
                        fi.setFileType("image");
                        fi.setSourceMethod("a:blip");
                        fi.setOriginalRid(rid);
                        fi.setOriginalTarget(target);
                        fi.setExtractStatus("missing");
                        fi.setExtractNote("target_not_found");
                        fi.setSectionNumber(currentSection);
                        result.getFiles().add(fi);
                        continue;
                    }

                    byte[] payload = readZipEntry(zip, target);
                    String ext = getExtension(target);
                    String outName = String.format("image_%04d_%s", imageCount, getFileName(target));
                    Path outPath = writeUnique(imagesDir.resolve(outName), payload);

                    FileInfo fi = new FileInfo();
                    fi.setFileType("image");
                    fi.setSourceMethod("a:blip");
                    fi.setOriginalRid(rid);
                    fi.setOriginalTarget(target);
                    fi.setStoredPath(outPath.toString());
                    fi.setFileName(outPath.getFileName().toString());
                    fi.setFileExtension(ext);
                    fi.setFileSize(payload.length);
                    fi.setExtractStatus("ok");
                    fi.setSectionNumber(currentSection);
                    result.getFiles().add(fi);
                    incCount(sectionFileCounts, currentSection);
                }

                // 提取图片 (VML imagedata)
                List<Element> vmlImages = findElementsNS(element, NS_V, "imagedata");
                for (Element imgData : vmlImages) {
                    String rid = imgData.getAttributeNS(NS_R, "id");
                    if (rid.isEmpty()) continue;

                    String[] rel = relationships.get(rid);
                    if (rel == null || !rel[0].endsWith("/image")) continue;

                    imageCount++;
                    String target = rel[1];

                    if (!allNames.contains(target)) {
                        FileInfo fi = new FileInfo();
                        fi.setFileType("image");
                        fi.setSourceMethod("v:imagedata");
                        fi.setOriginalRid(rid);
                        fi.setOriginalTarget(target);
                        fi.setExtractStatus("missing");
                        fi.setExtractNote("target_not_found");
                        fi.setSectionNumber(currentSection);
                        result.getFiles().add(fi);
                        continue;
                    }

                    byte[] payload = readZipEntry(zip, target);
                    String ext = getExtension(target);
                    String outName = String.format("image_%04d_%s", imageCount, getFileName(target));
                    Path outPath = writeUnique(imagesDir.resolve(outName), payload);

                    FileInfo fi = new FileInfo();
                    fi.setFileType("image");
                    fi.setSourceMethod("v:imagedata");
                    fi.setOriginalRid(rid);
                    fi.setOriginalTarget(target);
                    fi.setStoredPath(outPath.toString());
                    fi.setFileName(outPath.getFileName().toString());
                    fi.setFileExtension(ext);
                    fi.setFileSize(payload.length);
                    fi.setExtractStatus("ok");
                    fi.setSectionNumber(currentSection);
                    result.getFiles().add(fi);
                    incCount(sectionFileCounts, currentSection);
                }

                // OLE 嵌入对象
                List<Element> oleObjects = findElementsNS(element, NS_O, "OLEObject");
                for (Element ole : oleObjects) {
                    result.setEmbeddedTotal(result.getEmbeddedTotal() + 1);
                    String rid = ole.getAttributeNS(NS_R, "id");
                    String[] rel = relationships.get(rid);
                    if (rel == null || !allNames.contains(rel[1])) {
                        // rid 或 target 缺失，跳过（不加入文件列表）
                        continue;
                    }

                    String target = rel[1];
                    byte[] rawBin = readZipEntry(zip, target);

                    FileInfo fi = new FileInfo();
                    fi.setFileType("embedded");
                    fi.setSourceMethod("o:OLEObject");
                    fi.setOriginalRid(rid);
                    fi.setOriginalTarget(target);
                    fi.setSectionNumber(currentSection);

                    // 使用 OLE 解析提取真正的 payload
                    EmbeddedPayload extracted = extractEmbeddedPayload(rawBin, getFileName(target));
                    if (extracted != null && extracted.payload != null && extracted.payload.length > 0) {
                        String ext = getExtension(extracted.filename);
                        // 判断是否是真正的压缩包（排除 docx/xlsx/pptx 等 Office 文件）
                        boolean isArchive = isRealArchive(extracted.filename, extracted.payload);
                        fi.setContainsRar(ext.equals(".rar"));

                        if (isArchive) {
                            fi.setFileType("archive");
                            result.setArchiveCount(result.getArchiveCount() + 1);
                            fi.setFileName(extracted.filename);
                            fi.setFileExtension(ext);
                            fi.setExtractStatus("ok");
                            fi.setExtractNote(extracted.note);

                            Path archivesDir = outputDir.resolve("archives");
                            Files.createDirectories(archivesDir);
                            Path outPath = writeUnique(archivesDir.resolve(extracted.filename), extracted.payload);
                            fi.setStoredPath(outPath.toString());
                            fi.setFileSize(extracted.payload.length);
                            incCount(sectionFileCounts, currentSection);
                        } else {
                            // 非压缩包的嵌入对象（docx/xlsx/pdf 等），跳过不加入文件列表
                            continue;
                        }
                    } else {
                        // OLE 解析失败，跳过不加入文件列表
                        continue;
                    }
                    result.getFiles().add(fi);
                }

                // 每处理 100 个元素报告进度
                if ((idx - startIdx) % 100 == 0 && idx > startIdx) {
                    logger.accept("INFO", String.format("处理进度: %d/%d 元素, 已提取 %d 图片, %d 表格",
                            idx - startIdx, endIdx - startIdx, imageCount, tableCount));
                }
            }

            // 更新章节的证据文件数
            for (Map.Entry<String, SectionInfo> entry : sectionMap.entrySet()) {
                Integer count = sectionFileCounts.getOrDefault(entry.getKey(), 0);
                entry.getValue().setEvidenceCount(count);
            }

            result.setSections(new ArrayList<>(sectionMap.values()));
            result.setImageCount(imageCount);
            result.setTableCount(tableCount);

            int totalFiles = (int) result.getFiles().stream()
                    .filter(f -> "ok".equals(f.getExtractStatus()))
                    .count();

            logger.accept("SUCCESS", String.format(
                    "提取完成: %d 个章节, %d 张图片, %d 个表格, %d 个嵌入对象, 共 %d 个有效文件",
                    sectionMap.size(), imageCount, tableCount, result.getEmbeddedTotal(), totalFiles));
        }

        return result;
    }

    // --- 辅助方法 ---

    private static Document parseXml(ZipFile zip, String entryName) throws Exception {
        ZipEntry entry = zip.getEntry(entryName);
        if (entry == null) return null;
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        DocumentBuilder builder = factory.newDocumentBuilder();
        try (InputStream is = zip.getInputStream(entry)) {
            return builder.parse(is);
        }
    }

    private static Map<String, String[]> parseRelationships(Document relXml) {
        Map<String, String[]> map = new HashMap<>();
        if (relXml == null) return map;
        NodeList nodes = relXml.getDocumentElement().getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++) {
            Node node = nodes.item(i);
            if (node instanceof Element) {
                Element el = (Element) node;
                String id = el.getAttribute("Id");
                String type = el.getAttribute("Type");
                String target = el.getAttribute("Target");
                // 标准化 target 路径
                if (target.startsWith("/")) {
                    target = target.substring(1);
                } else if (!target.startsWith("word/") && !target.startsWith("http")) {
                    target = "word/" + target;
                }
                map.put(id, new String[]{type, target});
            }
        }
        return map;
    }

    private static List<Element> getChildElements(Element parent) {
        List<Element> list = new ArrayList<>();
        NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            if (children.item(i) instanceof Element) {
                list.add((Element) children.item(i));
            }
        }
        return list;
    }

    private static String getParagraphText(Element paragraph) {
        StringBuilder sb = new StringBuilder();
        NodeList tNodes = paragraph.getElementsByTagNameNS(NS_W, "t");
        for (int i = 0; i < tNodes.getLength(); i++) {
            String text = tNodes.item(i).getTextContent();
            if (text != null) sb.append(text);
        }
        return sb.toString().trim();
    }

    private static int detectChapter8Start(List<Element> bodyElements) {
        // 精确匹配 "8.1系统资产验收" 或类似的第8章开始标题
        Pattern precise = Pattern.compile("^8\\.1\\s*[^0-9\\s].*$");
        for (int i = 0; i < bodyElements.size(); i++) {
            Element el = bodyElements.get(i);
            if (!"p".equals(el.getLocalName())) continue;
            String text = getParagraphText(el);
            if (text.isEmpty()) continue;
            if (precise.matcher(text).matches() && !TOC_PATTERN.matcher(text).find()) {
                return i;
            }
        }
        // fallback: 匹配 "第8章" 或 "8." 开头
        Pattern generic = Pattern.compile("^(第\\s*8\\s*章|8(?:\\.|、|\\s).*)");
        for (int i = 0; i < bodyElements.size(); i++) {
            Element el = bodyElements.get(i);
            if (!"p".equals(el.getLocalName())) continue;
            String text = getParagraphText(el);
            if (text.isEmpty()) continue;
            if (generic.matcher(text).matches() && !TOC_PATTERN.matcher(text).find()) {
                return i;
            }
        }
        throw new RuntimeException("未定位到第8章起始位置");
    }

    private static int detectChapter8End(List<Element> bodyElements, int startIdx) {
        for (int i = startIdx + 1; i < bodyElements.size(); i++) {
            Element el = bodyElements.get(i);
            if (!"p".equals(el.getLocalName())) continue;
            String text = getParagraphText(el);
            if (text.isEmpty()) continue;
            if (CH9_PATTERN.matcher(text).matches()) {
                return i;
            }
        }
        return bodyElements.size();
    }

    private static List<Element> findElementsNS(Element root, String nsUri, String localName) {
        List<Element> result = new ArrayList<>();
        NodeList nodes = root.getElementsByTagNameNS(nsUri, localName);
        for (int i = 0; i < nodes.getLength(); i++) {
            result.add((Element) nodes.item(i));
        }
        return result;
    }

    private static void extractTable(Element tableElement, Path csvPath) throws IOException {
        Files.createDirectories(csvPath.getParent());
        List<List<String>> rows = new ArrayList<>();
        NodeList trList = tableElement.getElementsByTagNameNS(NS_W, "tr");
        for (int i = 0; i < trList.getLength(); i++) {
            Element tr = (Element) trList.item(i);
            List<String> cells = new ArrayList<>();
            NodeList tcList = tr.getElementsByTagNameNS(NS_W, "tc");
            for (int j = 0; j < tcList.getLength(); j++) {
                Element tc = (Element) tcList.item(j);
                StringBuilder sb = new StringBuilder();
                NodeList tNodes = tc.getElementsByTagNameNS(NS_W, "t");
                for (int k = 0; k < tNodes.getLength(); k++) {
                    sb.append(tNodes.item(k).getTextContent());
                }
                cells.add(sb.toString().trim());
            }
            rows.add(cells);
        }

        try (PrintWriter pw = new PrintWriter(new OutputStreamWriter(
                new FileOutputStream(csvPath.toFile()), StandardCharsets.UTF_8))) {
            // 写 BOM
            pw.write('\ufeff');
            for (List<String> row : rows) {
                StringBuilder line = new StringBuilder();
                for (int i = 0; i < row.size(); i++) {
                    if (i > 0) line.append(",");
                    String cell = row.get(i).replace("\"", "\"\"");
                    line.append("\"").append(cell).append("\"");
                }
                pw.println(line);
            }
        }
    }

    private static byte[] readZipEntry(ZipFile zip, String entryName) throws IOException {
        ZipEntry entry = zip.getEntry(entryName);
        if (entry == null) return new byte[0];
        try (InputStream is = zip.getInputStream(entry)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) != -1) {
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        }
    }

    private static Path writeUnique(Path path, byte[] payload) throws IOException {
        Files.createDirectories(path.getParent());
        if (!Files.exists(path)) {
            Files.write(path, payload);
            return path;
        }
        String stem = getBaseName(path.getFileName().toString());
        String suffix = getExtension(path.getFileName().toString());
        for (int i = 2; i < 10000; i++) {
            Path candidate = path.getParent().resolve(stem + "_" + i + suffix);
            if (!Files.exists(candidate)) {
                Files.write(candidate, payload);
                return candidate;
            }
        }
        throw new RuntimeException("文件名冲突过多: " + path);
    }

    /** OLE 嵌入文件提取结果 */
    private static class EmbeddedPayload {
        String filename;
        byte[] payload;
        String note;
        EmbeddedPayload(String filename, byte[] payload, String note) {
            this.filename = filename;
            this.payload = payload;
            this.note = note;
        }
    }

    /**
     * 从 OLE 容器中提取真正的 payload 和原始文件名
     * 对应 Python 的 extract_embedded_file() + extract_from_ole10native()
     */
    private static EmbeddedPayload extractEmbeddedPayload(byte[] data, String fallbackName) {
        if (data.length < 8) return null;

        // 检查是否是 OLE 文件（D0CF11E0A1B11AE1 签名）
        boolean isOle = data.length >= 8
                && data[0] == (byte) 0xD0 && data[1] == (byte) 0xCF
                && data[2] == (byte) 0x11 && data[3] == (byte) 0xE0;

        if (!isOle) {
            // 非 OLE 文件，直接做签名检测
            return detectBySignature(data, fallbackName);
        }

        try (POIFSFileSystem poifs = new POIFSFileSystem(new ByteArrayInputStream(data))) {
            DirectoryEntry root = poifs.getRoot();

            // 优先尝试 \x01Ole10Native stream（包含原始文件名和 payload）
            if (root.hasEntry("\u0001Ole10Native")) {
                DocumentInputStream dis = poifs.createDocumentInputStream("\u0001Ole10Native");
                byte[] streamData = readAll(dis);
                return parseOle10Native(streamData, fallbackName);
            }

            // 尝试 Package stream（直接包含文件内容）
            if (root.hasEntry("Package")) {
                DocumentInputStream dis = poifs.createDocumentInputStream("Package");
                byte[] payload = readAll(dis);
                String ext = inferZipOfficeExt(payload);
                String filename = fallbackName + "_package" + ext;
                return new EmbeddedPayload(filename, payload, "package_stream");
            }

        } catch (Exception e) {
            log.debug("OLE 解析失败: {}, error: {}", fallbackName, e.getMessage());
        }

        return null;
    }

    /**
     * 解析 Ole10Native stream，提取原始文件名和 payload
     * 对应 Python 的 extract_from_ole10native()
     */
    private static EmbeddedPayload parseOle10Native(byte[] streamData, String fallbackName) {
        byte[] payload = null;
        String filename = "";
        String note = "";

        try {
            int pos = 4; // 跳过 total size
            if (streamData.length < 6) throw new IllegalArgumentException("stream too small");
            pos += 2; // 跳过 flags

            // 读取原始文件名（C-string, 以 \0 结尾）
            int nameEnd = indexOf(streamData, new byte[]{0x00}, pos);
            if (nameEnd > pos) {
                filename = decodeBest(streamData, pos, nameEnd - pos);
                pos = nameEnd + 1;
            }

            // 读取源路径（C-string, 跳过）
            int srcEnd = indexOf(streamData, new byte[]{0x00}, pos);
            if (srcEnd > pos) {
                pos = srcEnd + 1;
            }

            // 跳过 8 字节（type + reserved）
            if (pos + 8 <= streamData.length) {
                pos += 8;
            }

            // 读取临时路径（C-string, 跳过）
            int tmpEnd = indexOf(streamData, new byte[]{0x00}, pos);
            if (tmpEnd > pos) {
                pos = tmpEnd + 1;
            }

            // 读取数据大小和 payload
            if (pos + 4 <= streamData.length) {
                int dataSize = ByteBuffer.wrap(streamData, pos, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
                pos += 4;
                if (dataSize > 0 && dataSize <= streamData.length - pos) {
                    payload = Arrays.copyOfRange(streamData, pos, pos + dataSize);
                    note = "structured_size=" + dataSize;
                }
            }
        } catch (Exception e) {
            payload = null;
        }

        // 结构化解析失败时，做签名扫描兜底
        if (payload == null) {
            int[][] signatures = {
                    {0x50, 0x4B, 0x03, 0x04}, // ZIP
                    {0x52, 0x61, 0x72, 0x21, 0x1A, 0x07}, // RAR
                    {0x25, 0x50, 0x44, 0x46}, // PDF
            };
            String[] labels = {"zip", "rar", "pdf"};
            int bestPos = streamData.length;
            String bestLabel = null;
            for (int i = 0; i < signatures.length; i++) {
                int found = indexOf(streamData, toBytes(signatures[i]));
                if (found >= 0 && found < bestPos) {
                    bestPos = found;
                    bestLabel = labels[i];
                }
            }
            if (bestLabel != null) {
                payload = Arrays.copyOfRange(streamData, bestPos, streamData.length);
                note = "signature_carve=" + bestLabel + ";offset=" + bestPos;
            }
        }

        if (payload == null || payload.length == 0) return null;

        // 清理文件名
        filename = safeName(filename, fallbackName);
        String suffix = getExtension(filename);
        if (suffix.isEmpty()) {
            if (startsWith(payload, new byte[]{0x50, 0x4B, 0x03, 0x04})) filename += ".zip";
            else if (startsWith(payload, new byte[]{0x52, 0x61, 0x72, 0x21})) filename += ".rar";
            else if (startsWith(payload, new byte[]{0x25, 0x50, 0x44, 0x46})) filename += ".pdf";
            else filename += ".bin";
        }

        return new EmbeddedPayload(filename, payload, note);
    }

    /**
     * 判断提取出的文件是否是真正的压缩包（排除 docx/xlsx/pptx 等 Office ZIP）
     * 对应 Python 的 is_archive_filename()
     */
    private static boolean isRealArchive(String filename, byte[] payload) {
        String ext = getExtension(filename).toLowerCase();
        if (!isArchiveExt(ext)) return false;
        // ZIP 需要进一步判断是否是 Office 文件
        if (".zip".equals(ext)) {
            String inferred = inferZipOfficeExt(payload);
            return ".zip".equals(inferred); // 非 Office ZIP 才是真正的压缩包
        }
        return true;
    }

    /**
     * 检测 ZIP 文件内是否是 Office 格式（docx/xlsx/pptx）
     * 对应 Python 的 infer_zip_office_ext()
     */
    private static String inferZipOfficeExt(byte[] data) {
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(data))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName();
                if (name.startsWith("word/")) return ".docx";
                if (name.startsWith("xl/")) return ".xlsx";
                if (name.startsWith("ppt/")) return ".pptx";
            }
        } catch (Exception ignored) {
        }
        return ".zip";
    }

    /** 非 OLE 文件的签名探测 */
    private static EmbeddedPayload detectBySignature(byte[] data, String fallbackName) {
        if (startsWith(data, new byte[]{0x50, 0x4B, 0x03, 0x04})) {
            String ext = inferZipOfficeExt(data);
            String name = ext.equals(".zip") ? fallbackName + ".zip" : fallbackName + ext;
            return new EmbeddedPayload(name, data, "direct_signature");
        }
        if (startsWith(data, new byte[]{0x52, 0x61, 0x72, 0x21})) {
            return new EmbeddedPayload(fallbackName + ".rar", data, "direct_signature");
        }
        if (startsWith(data, new byte[]{0x25, 0x50, 0x44, 0x46})) {
            return new EmbeddedPayload(fallbackName + ".pdf", data, "direct_signature");
        }
        return null;
    }

    /** 清理文件名中的特殊字符 */
    private static String safeName(String name, String fallback) {
        if (name == null || name.trim().isEmpty()) return fallback;
        String cleaned = name.replaceAll("[\\\\/:*?\"<>|\\r\\n]+", "_").trim();
        cleaned = cleaned.replaceAll("\\s+", " ");
        if (cleaned.isEmpty()) return fallback;
        return cleaned.length() > 180 ? cleaned.substring(0, 180) : cleaned;
    }

    /** 多编码尝试解码，优先 GBK（OLE10Native 中文文件名通常是 GBK 编码）*/
    private static String decodeBest(byte[] data, int offset, int length) {
        byte[] sub = Arrays.copyOfRange(data, offset, offset + length);
        // OLE10Native 中的中文文件名通常是 GBK/GB2312 编码
        // 先检测是否为有效 UTF-8，否则优先 GBK
        try {
            String utf8 = new String(sub, StandardCharsets.UTF_8);
            // 简单验证：如果 UTF-8 解码后没有替换字符且不含乱码特征，则采用
            if (!utf8.contains("\ufffd") && isValidUtf8(sub)) {
                return utf8;
            }
        } catch (Exception ignored) {
        }
        try {
            return new String(sub, "GBK");
        } catch (Exception ignored) {
        }
        return new String(sub, StandardCharsets.ISO_8859_1);
    }

    /** 简单检测 byte 数组是否为有效 UTF-8 */
    private static boolean isValidUtf8(byte[] data) {
        int i = 0;
        while (i < data.length) {
            int b = data[i] & 0xFF;
            if (b <= 0x7F) { i++; continue; }
            int len;
            if ((b & 0xE0) == 0xC0) len = 2;
            else if ((b & 0xF0) == 0xE0) len = 3;
            else if ((b & 0xF8) == 0xF0) len = 4;
            else return false;
            if (i + len > data.length) return false;
            for (int j = 1; j < len; j++) {
                if ((data[i + j] & 0xC0) != 0x80) return false;
            }
            i += len;
        }
        return true;
    }

    /** int 数组转 byte 数组 */
    private static byte[] toBytes(int[] ints) {
        byte[] bytes = new byte[ints.length];
        for (int i = 0; i < ints.length; i++) bytes[i] = (byte) ints[i];
        return bytes;
    }

    /** 读取流全部内容 */
    private static byte[] readAll(InputStream is) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
        return bos.toByteArray();
    }

    private static boolean startsWith(byte[] data, byte[] prefix) {
        if (data.length < prefix.length) return false;
        for (int i = 0; i < prefix.length; i++) {
            if (data[i] != prefix[i]) return false;
        }
        return true;
    }

    private static int indexOf(byte[] data, byte[] pattern) {
        return indexOf(data, pattern, 0);
    }

    private static int indexOf(byte[] data, byte[] pattern, int fromIndex) {
        for (int i = fromIndex; i <= data.length - pattern.length; i++) {
            boolean match = true;
            for (int j = 0; j < pattern.length; j++) {
                if (data[i + j] != pattern[j]) { match = false; break; }
            }
            if (match) return i;
        }
        return -1;
    }

    private static boolean isArchiveExt(String ext) {
        Set<String> archiveExts = new HashSet<>(Arrays.asList(
                ".zip", ".rar", ".7z", ".tar", ".gz", ".tgz", ".bz2", ".xz"));
        return archiveExts.contains(ext.toLowerCase());
    }

    private static String getExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot >= 0 ? name.substring(dot).toLowerCase() : "";
    }

    private static String getBaseName(String name) {
        int dot = name.lastIndexOf('.');
        return dot >= 0 ? name.substring(0, dot) : name;
    }

    private static String getFileName(String path) {
        int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        return slash >= 0 ? path.substring(slash + 1) : path;
    }

    private static void incCount(Map<String, Integer> map, String key) {
        map.merge(key, 1, Integer::sum);
    }
}
