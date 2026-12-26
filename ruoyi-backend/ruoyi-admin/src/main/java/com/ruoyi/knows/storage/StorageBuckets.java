package com.ruoyi.knows.storage;

import java.util.List;

/**
 * M1 对象存储桶常量（与 Compose MinIO 桶名及本地目录名保持一致）。
 *
 * <p>四个桶均为私有桶，禁止匿名读；下载一律经带鉴权的后端接口流式转发。</p>
 */
public final class StorageBuckets {

    /** 简历原文件（私有） */
    public static final String RESUME = "knows-resume";
    /** 知识库原文（私有） */
    public static final String KNOWLEDGE_SRC = "knows-knowledge-src";
    /** 导出归档（私有，接口仍同步返回文件流） */
    public static final String EXPORT = "knows-export";
    /** ASR 临时音频（私有，1 天生命周期兜底 + 识别后无论成败立即删除） */
    public static final String ASR_TEMP = "knows-asr-temp";

    /** 全部桶名（固定顺序） */
    public static final List<String> ALL = List.of(RESUME, KNOWLEDGE_SRC, EXPORT, ASR_TEMP);

    /** ASR 临时桶生命周期兜底天数 */
    public static final int ASR_TEMP_EXPIRY_DAYS = 1;

    private StorageBuckets() {
    }

    /** 是否为已声明的四类业务桶 */
    public static boolean contains(String bucket) {
        return bucket != null && ALL.contains(bucket);
    }

    /** 校验桶名，不在白名单内直接拒绝（避免越权读写其他桶） */
    public static String requireKnown(String bucket) {
        if (!contains(bucket)) {
            throw new StorageException("未知存储桶");
        }
        return bucket;
    }
}
