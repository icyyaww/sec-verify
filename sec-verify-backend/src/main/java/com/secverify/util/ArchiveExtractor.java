package com.secverify.util;

import com.github.junrar.Archive;
import com.github.junrar.rarfile.FileHeader;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;

import java.io.*;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 压缩包解压工具类，支持 ZIP 和 RAR 格式
 * - 自动探测格式（先 ZIP 后 RAR）
 * - ZIP: 使用 ZipFile + GBK 编码解决中文文件名乱码
 * - RAR: 先尝试 junrar（v4），失败后用 unrar 命令行（v5）
 * - 路径穿越防护
 * - 返回解压出的文件列表
 */
@Slf4j
public class ArchiveExtractor {

    /** unrar 命令路径，优先查找用户目录下编译的版本 */
    private static final String[] UNRAR_PATHS = {
            System.getProperty("user.home") + "/.local/bin/unrar",
            "/usr/local/bin/unrar",
            "/usr/bin/unrar",
            "unrar"
    };

    /** GBK 编码，用于解码中文 ZIP 条目名 */
    private static final Charset GBK = Charset.forName("GBK");

    @Data
    public static class ExtractedFile {
        /** 解压后存储的绝对路径 */
        private String storedPath;
        /** 原始文件名（不含路径） */
        private String fileName;
        /** 文件扩展名（含点，如 .png） */
        private String fileExtension;
        /** 文件大小 */
        private long fileSize;
    }

    /**
     * 解压压缩包到指定目录
     *
     * @param archiveFile 压缩包文件
     * @param outputDir   输出目录
     * @return 解压出的文件列表（不含目录）
     */
    public static List<ExtractedFile> extractArchive(File archiveFile, File outputDir) throws IOException {
        if (!outputDir.exists()) {
            outputDir.mkdirs();
        }

        // 先尝试 ZIP（使用 GBK 编码处理中文文件名），失败再尝试 RAR
        try {
            List<ExtractedFile> result = extractZip(archiveFile, outputDir);
            if (!result.isEmpty()) {
                log.info("ZIP 解压成功: {} -> {} 个文件", archiveFile.getName(), result.size());
                return result;
            }
        } catch (Exception e) {
            log.debug("非 ZIP 格式或 ZIP 解压失败: {}, 尝试 RAR", archiveFile.getName());
        }

        // RAR: 先尝试 junrar（支持 v4），失败后用 unrar 命令行（支持 v5）
        try {
            List<ExtractedFile> result = extractRar(archiveFile, outputDir);
            log.info("RAR 解压成功(junrar): {} -> {} 个文件", archiveFile.getName(), result.size());
            return result;
        } catch (Exception e) {
            log.debug("junrar 解压失败（可能是 RAR v5）: {}, 尝试 unrar 命令行", archiveFile.getName());
        }

        // RAR v5 回退：使用 unrar 命令行
        try {
            List<ExtractedFile> result = extractRarByCommand(archiveFile, outputDir);
            log.info("RAR 解压成功(unrar命令): {} -> {} 个文件", archiveFile.getName(), result.size());
            return result;
        } catch (Exception e) {
            throw new IOException("无法解压文件（非 ZIP/RAR 或文件损坏）: " + archiveFile.getName(), e);
        }
    }

    /**
     * ZIP 解压 — 使用 ZipFile + GBK 编码处理中文文件名
     * ZipFile 比 ZipInputStream 更可靠：基于中央目录解析，支持指定编码
     */
    private static List<ExtractedFile> extractZip(File zipFile, File outputDir) throws IOException {
        List<ExtractedFile> files = new ArrayList<>();
        String canonicalOutputPath = outputDir.getCanonicalPath();

        // 使用 GBK 编码打开 ZIP，处理非 UTF-8 的中文文件名
        try (ZipFile zf = new ZipFile(zipFile, GBK)) {
            java.util.Enumeration<? extends ZipEntry> entries = zf.entries();
            boolean hasEntry = false;

            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                hasEntry = true;

                if (entry.isDirectory()) {
                    continue;
                }

                String entryName = sanitizePath(entry.getName());
                if (entryName == null) {
                    log.warn("跳过危险路径: {}", entry.getName());
                    continue;
                }

                File outFile = new File(outputDir, entryName);

                // 路径穿越防护：确保解压目标在 outputDir 内
                if (!outFile.getCanonicalPath().startsWith(canonicalOutputPath)) {
                    log.warn("路径穿越攻击拦截: {}", entry.getName());
                    continue;
                }

                // 创建父目录
                outFile.getParentFile().mkdirs();

                // 写入文件
                try (InputStream is = zf.getInputStream(entry);
                     OutputStream os = new BufferedOutputStream(new FileOutputStream(outFile))) {
                    byte[] buffer = new byte[8192];
                    int len;
                    while ((len = is.read(buffer)) > 0) {
                        os.write(buffer, 0, len);
                    }
                }

                ExtractedFile ef = buildExtractedFile(outFile);
                files.add(ef);
            }

            if (!hasEntry) {
                throw new IOException("ZIP 文件为空或格式无效");
            }
        }

        return files;
    }

    /**
     * RAR 解压 — 使用 junrar 库（支持 RAR v4）
     */
    private static List<ExtractedFile> extractRar(File rarFile, File outputDir) throws IOException {
        List<ExtractedFile> files = new ArrayList<>();
        String canonicalOutputPath = outputDir.getCanonicalPath();

        try (Archive archive = new Archive(rarFile)) {
            if (archive.isEncrypted()) {
                throw new IOException("RAR 文件已加密，无法解压");
            }

            FileHeader fh;
            while ((fh = archive.nextFileHeader()) != null) {
                if (fh.isDirectory()) {
                    continue;
                }

                String entryName = fh.getFileName();
                // RAR 路径可能用反斜杠
                entryName = entryName.replace('\\', '/');
                entryName = sanitizePath(entryName);

                if (entryName == null) {
                    log.warn("跳过危险路径: {}", fh.getFileName());
                    continue;
                }

                File outFile = new File(outputDir, entryName);

                if (!outFile.getCanonicalPath().startsWith(canonicalOutputPath)) {
                    log.warn("路径穿越攻击拦截: {}", fh.getFileName());
                    continue;
                }

                outFile.getParentFile().mkdirs();

                try (OutputStream os = new BufferedOutputStream(new FileOutputStream(outFile))) {
                    archive.extractFile(fh, os);
                }

                ExtractedFile ef = buildExtractedFile(outFile);
                files.add(ef);
            }
        } catch (com.github.junrar.exception.RarException e) {
            throw new IOException("RAR 解压失败: " + e.getMessage(), e);
        }

        return files;
    }

    /**
     * RAR 解压 — 使用 unrar 命令行（支持 RAR v5）
     * 先查找可用的 unrar 路径，然后执行 `unrar x -o+ archiveFile outputDir`
     */
    private static List<ExtractedFile> extractRarByCommand(File rarFile, File outputDir) throws IOException {
        String unrarPath = findUnrar();
        if (unrarPath == null) {
            throw new IOException("未找到 unrar 命令，无法解压 RAR v5 文件: " + rarFile.getName()
                    + "。请安装 unrar 或将其放置到 ~/.local/bin/unrar");
        }

        // 执行 unrar x -o+ <archive> <outputDir>/
        ProcessBuilder pb = new ProcessBuilder(
                unrarPath, "x", "-o+", rarFile.getAbsolutePath(), outputDir.getAbsolutePath() + "/"
        );
        pb.redirectErrorStream(true);

        Process process = pb.start();

        // 读取输出（防止进程阻塞）
        StringBuilder output = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                output.append(line).append("\n");
            }
        }

        boolean finished;
        try {
            finished = process.waitFor(120, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new IOException("unrar 进程被中断", e);
        }

        if (!finished) {
            process.destroyForcibly();
            throw new IOException("unrar 超时（120秒）: " + rarFile.getName());
        }

        int exitCode = process.exitValue();
        if (exitCode != 0) {
            throw new IOException("unrar 退出码 " + exitCode + ": " + rarFile.getName()
                    + "\n输出: " + output.toString().substring(0, Math.min(output.length(), 500)));
        }

        // 遍历输出目录收集解压出的文件
        List<ExtractedFile> files = new ArrayList<>();
        collectFiles(outputDir, files);

        return files;
    }

    /**
     * 查找可用的 unrar 命令路径
     */
    private static String findUnrar() {
        for (String path : UNRAR_PATHS) {
            File f = new File(path);
            if (f.isFile() && f.canExecute()) {
                return path;
            }
        }

        // 尝试 PATH 中的 unrar
        try {
            ProcessBuilder pb = new ProcessBuilder("unrar");
            pb.redirectErrorStream(true);
            Process p = pb.start();
            p.destroyForcibly();
            return "unrar";
        } catch (IOException e) {
            // unrar 不在 PATH 中
        }

        return null;
    }

    /**
     * 递归收集目录下所有文件
     */
    private static void collectFiles(File dir, List<ExtractedFile> files) {
        File[] children = dir.listFiles();
        if (children == null) return;

        for (File child : children) {
            if (child.isDirectory()) {
                collectFiles(child, files);
            } else {
                files.add(buildExtractedFile(child));
            }
        }
    }

    /**
     * 清理路径，防止路径穿越
     * 返回 null 表示路径不安全
     */
    private static String sanitizePath(String entryName) {
        if (entryName == null || entryName.isEmpty()) {
            return null;
        }

        // 规范化路径分隔符
        entryName = entryName.replace('\\', '/');

        // 拒绝绝对路径
        if (entryName.startsWith("/")) {
            entryName = entryName.substring(1);
        }

        // 拒绝包含 .. 的路径
        if (entryName.contains("../") || entryName.contains("/..") || entryName.equals("..")) {
            return null;
        }

        // 去除前导 ./
        while (entryName.startsWith("./")) {
            entryName = entryName.substring(2);
        }

        return entryName.isEmpty() ? null : entryName;
    }

    /**
     * 构建 ExtractedFile 对象
     */
    private static ExtractedFile buildExtractedFile(File file) {
        ExtractedFile ef = new ExtractedFile();
        ef.setStoredPath(file.getAbsolutePath());
        ef.setFileName(file.getName());
        ef.setFileSize(file.length());

        String name = file.getName();
        int dotIdx = name.lastIndexOf('.');
        ef.setFileExtension(dotIdx > 0 ? name.substring(dotIdx).toLowerCase() : "");

        return ef;
    }
}
