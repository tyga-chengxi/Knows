package com.ruoyi.knows.storage;

import java.io.InputStream;
import java.util.Map;

/**
 * M1 对象存储端口：简历原文件、知识原文、导出归档、ASR 临时对象统一经此读写。
 *
 * <p>实现由切片 B 提供（local 本地目录兜底 / minio 私有桶）；
 * 统一抛非受检 {@link StorageException}。流由调用方负责关闭。</p>
 */
public interface ObjectStorage {

    /** 当前实现标识：local / minio */
    String provider();

    /** 写入对象；size 为字节数，metadata 可为空 */
    StoredObject put(String bucket, String key, InputStream in, long size,
                     String contentType, Map<String, String> metadata);

    /** 打开对象读取流（调用方负责关闭） */
    StoredObjectStream open(String bucket, String key);

    /** 查询对象元数据；不存在时抛 StorageException */
    ObjectStat stat(String bucket, String key);

    /** 对象是否存在 */
    boolean exists(String bucket, String key);

    /** 删除对象（不存在时幂等返回） */
    void delete(String bucket, String key);
}
