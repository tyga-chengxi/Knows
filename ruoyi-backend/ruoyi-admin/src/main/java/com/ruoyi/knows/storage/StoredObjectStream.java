package com.ruoyi.knows.storage;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;

/**
 * 对象读取流（InputStream + 元数据），调用方用 try-with-resources 负责关闭。
 */
public record StoredObjectStream(
        InputStream stream,
        long size,
        String contentType,
        String etag
) implements Closeable {

    @Override
    public void close() throws IOException {
        if (stream != null) {
            stream.close();
        }
    }
}
