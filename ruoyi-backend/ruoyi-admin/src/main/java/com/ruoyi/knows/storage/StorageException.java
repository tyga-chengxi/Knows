package com.ruoyi.knows.storage;

/**
 * 对象存储统一非受检异常。
 *
 * <p>对外消息只描述操作结果，不包含凭据、签名参数或内网地址；底层原因保留在 cause 仅供日志排查。</p>
 */
public class StorageException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public StorageException(String message) {
        super(message);
    }

    public StorageException(String message, Throwable cause) {
        super(message, cause);
    }
}
