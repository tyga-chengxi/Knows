package com.ruoyi.knows.storage;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;

/**
 * 简历原文件流式下载载体：输入流 + 字节数 + 内容类型 + 建议下载文件名（调用方 try-with-resources 关闭）。
 */
public record ResumeDownload(InputStream stream, long size, String contentType, String downloadName) implements Closeable {

    public static ResumeDownload of(StoredObjectStream stored, String downloadName) {
        return new ResumeDownload(stored.stream(), stored.size(), stored.contentType(), downloadName);
    }

    public InputStream inputStream() {
        return stream;
    }

    public String fileName() {
        return downloadName;
    }

    @Override
    public void close() throws IOException {
        if (stream != null) {
            stream.close();
        }
    }
}
