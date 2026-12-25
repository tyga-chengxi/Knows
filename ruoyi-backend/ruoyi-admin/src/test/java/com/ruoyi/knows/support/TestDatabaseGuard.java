package com.ruoyi.knows.support;

import java.util.regex.Pattern;

/**
 * 隔离库防误连守卫：测试只允许连接 Testcontainers 容器库，
 * 绝对禁止连接本机开发库 jdbc:mysql://127.0.0.1:3306/knows（含 localhost 写法）。
 */
public final class TestDatabaseGuard {

    /** 本机开发库 knows（任何查询参数形式均拒绝） */
    private static final Pattern DEVELOPMENT_DB_URL = Pattern.compile(
            "jdbc:mysql://(127\\.0\\.0\\.1|localhost):3306/knows(?:[?;]|$)",
            Pattern.CASE_INSENSITIVE);

    private TestDatabaseGuard() {
    }

    public static boolean isDevelopmentDatabaseUrl(String url) {
        return url != null && DEVELOPMENT_DB_URL.matcher(url.trim()).find();
    }

    public static void assertNotDevelopmentDatabaseUrl(String url, String scene) {
        if (url == null || url.isBlank()) {
            throw new IllegalStateException(scene + ": JDBC URL 不能为空");
        }
        if (isDevelopmentDatabaseUrl(url)) {
            throw new IllegalStateException(scene + " 禁止连接开发库: " + url);
        }
    }

    /**
     * 校验 Spring 配置的 JDBC URL 与容器 URL 完全一致，且二者都不是开发库。
     */
    public static void assertConfiguredUrlMatchesContainer(String configuredUrl, String containerUrl) {
        assertNotDevelopmentDatabaseUrl(containerUrl, "容器 JDBC URL");
        assertNotDevelopmentDatabaseUrl(configuredUrl, "配置 JDBC URL");
        if (!containerUrl.equals(configuredUrl)) {
            throw new IllegalStateException("隔离库配置 URL 与容器 URL 不一致，configured="
                    + configuredUrl + ", container=" + containerUrl);
        }
    }

    /**
     * 校验真实数据库连接元数据指向容器库：禁止开发库，且库名/端口/主机与容器一致
     * （驱动可能在元数据 URL 中省略查询参数，故按 ? 之前的基础地址比对）。
     */
    public static void assertConnectionMatchesContainer(String metadataUrl, String containerUrl) {
        assertNotDevelopmentDatabaseUrl(metadataUrl, "连接元数据 JDBC URL");
        assertNotDevelopmentDatabaseUrl(containerUrl, "容器 JDBC URL");
        String actualBase = stripQuery(metadataUrl);
        String expectedBase = stripQuery(containerUrl);
        if (!actualBase.equalsIgnoreCase(expectedBase)) {
            throw new IllegalStateException("当前连接未指向隔离容器库，actual="
                    + metadataUrl + ", expected=" + containerUrl);
        }
    }

    private static String stripQuery(String url) {
        String trimmed = url.trim();
        int q = trimmed.indexOf('?');
        return q >= 0 ? trimmed.substring(0, q) : trimmed;
    }
}
