package com.ruoyi.knows.storage;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;

/**
 * 本地私有目录对象存储实现（默认模式，零外部依赖）。
 *
 * <p>目录布局 {@code root/<bucket>/<key>}；写入先落同目录临时文件再原子替换；
 * 桶名与对象键均做白名单与路径穿越防护，流由调用方负责关闭。</p>
 */
public class LocalObjectStorage implements ObjectStorage {

    private final Path root;

    public LocalObjectStorage(String root) {
        this(Paths.get(root == null || root.isBlank() ? "knows-storage" : root));
    }

    public LocalObjectStorage(Path root) {
        if (root == null) {
            throw new StorageException("本地存储根目录不能为空");
        }
        this.root = root.toAbsolutePath().normalize();
    }

    public Path root() {
        return root;
    }

    @Override
    public String provider() {
        return "local";
    }

    @Override
    public StoredObject put(String bucket, String key, InputStream in, long size,
                            String contentType, Map<String, String> metadata) {
        String safeBucket = StorageBuckets.requireKnown(bucket);
        String safeKey = requireSafeKey(key);
        if (in == null) {
            throw new StorageException("对象内容流不能为空");
        }
        String ct = normalizeContentType(contentType);
        Path bucketRoot = bucketRoot(safeBucket);
        Path target = resolveTarget(bucketRoot, safeKey);
        Path parent = target.getParent();
        Path temp = null;
        try {
            if (parent != null) {
                Files.createDirectories(parent);
                temp = Files.createTempFile(parent, ".tmp-", ".part");
            } else {
                temp = Files.createTempFile(bucketRoot, ".tmp-", ".part");
            }
            long written;
            try (OutputStream out = Files.newOutputStream(temp)) {
                written = copy(in, out, size);
            }
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            temp = null;
            String etag = sha256(target);
            return new StoredObject(safeBucket, safeKey, provider(), written, ct, etag, metadata);
        } catch (IOException e) {
            throw new StorageException("对象写入失败", e);
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException ignored) {
                    // 临时文件清理失败不影响主流程
                }
            }
        }
    }

    @Override
    public StoredObjectStream open(String bucket, String key) {
        String safeBucket = StorageBuckets.requireKnown(bucket);
        String safeKey = requireSafeKey(key);
        Path target = resolveTarget(bucketRoot(safeBucket), safeKey);
        if (!Files.isRegularFile(target)) {
            throw new StorageException("对象不存在");
        }
        try {
            long size = Files.size(target);
            String ct = probeContentType(target);
            String etag = sha256(target);
            return new StoredObjectStream(Files.newInputStream(target), size, ct, etag);
        } catch (IOException e) {
            throw new StorageException("对象读取失败", e);
        }
    }

    @Override
    public ObjectStat stat(String bucket, String key) {
        String safeBucket = StorageBuckets.requireKnown(bucket);
        String safeKey = requireSafeKey(key);
        Path target = resolveTarget(bucketRoot(safeBucket), safeKey);
        if (!Files.isRegularFile(target)) {
            throw new StorageException("对象不存在");
        }
        try {
            return new ObjectStat(safeBucket, safeKey, Files.size(target), probeContentType(target),
                    sha256(target), Instant.ofEpochMilli(Files.getLastModifiedTime(target).toMillis()));
        } catch (IOException e) {
            throw new StorageException("对象元数据读取失败", e);
        }
    }

    @Override
    public boolean exists(String bucket, String key) {
        String safeBucket = StorageBuckets.requireKnown(bucket);
        String safeKey = requireSafeKey(key);
        return Files.isRegularFile(resolveTarget(bucketRoot(safeBucket), safeKey));
    }

    @Override
    public void delete(String bucket, String key) {
        String safeBucket = StorageBuckets.requireKnown(bucket);
        String safeKey = requireSafeKey(key);
        Path target = resolveTarget(bucketRoot(safeBucket), safeKey);
        try {
            Files.deleteIfExists(target);
        } catch (IOException e) {
            throw new StorageException("对象删除失败", e);
        }
    }

    /** 供同包组件（如 ASR local 模式直用对象文件）获取已校验的本地目标路径 */
    Path resolveObjectPath(String bucket, String key) {
        String safeBucket = StorageBuckets.requireKnown(bucket);
        String safeKey = requireSafeKey(key);
        return resolveTarget(bucketRoot(safeBucket), safeKey);
    }

    private Path bucketRoot(String bucket) {
        Path bucketRoot = root.resolve(bucket).normalize();
        if (!bucketRoot.startsWith(root)) {
            throw new StorageException("非法存储桶");
        }
        return bucketRoot;
    }

    private Path resolveTarget(Path bucketRoot, String key) {
        Path target = bucketRoot.resolve(key).normalize();
        if (!target.startsWith(bucketRoot) || target.equals(bucketRoot)) {
            throw new StorageException("非法对象键");
        }
        return target;
    }

    /** 校验对象键：非空、非绝对路径、不含空字节与尾斜杠，禁止路径穿越 */
    public static String requireSafeKey(String key) {
        if (key == null || key.isBlank()) {
            throw new StorageException("对象键不能为空");
        }
        String normalized = key.replace('\\', '/').trim();
        if (normalized.startsWith("/") || normalized.endsWith("/")
                || normalized.indexOf('\0') >= 0 || normalized.contains(":")) {
            throw new StorageException("非法对象键");
        }
        for (String segment : normalized.split("/", -1)) {
            if ("..".equals(segment) || ".".equals(segment) || segment.isEmpty()) {
                throw new StorageException("非法对象键");
            }
        }
        return normalized;
    }

    private static long copy(InputStream in, OutputStream out, long declaredSize) throws IOException {
        byte[] buffer = new byte[8192];
        long total = 0L;
        int n;
        while ((n = in.read(buffer)) != -1) {
            if (n == 0) {
                continue;
            }
            out.write(buffer, 0, n);
            total += n;
        }
        if (declaredSize >= 0 && total != declaredSize) {
            throw new StorageException("对象大小与声明不一致");
        }
        return total;
    }

    private static String normalizeContentType(String contentType) {
        return contentType == null || contentType.isBlank() ? "application/octet-stream" : contentType;
    }

    private static String probeContentType(Path file) {
        try {
            String probed = Files.probeContentType(file);
            return probed == null || probed.isBlank() ? "application/octet-stream" : probed;
        } catch (IOException e) {
            return "application/octet-stream";
        }
    }

    private static String sha256(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                if (n > 0) {
                    digest.update(buf, 0, n);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
