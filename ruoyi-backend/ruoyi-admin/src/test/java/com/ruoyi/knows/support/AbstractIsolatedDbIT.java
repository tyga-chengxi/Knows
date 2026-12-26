package com.ruoyi.knows.support;

import cn.hutool.cache.Cache;
import com.ruoyi.RuoYiTestApplication;
import com.ruoyi.knows.common.QuotaRateLimiter;
import com.ruoyi.knows.scope.KnowsDataScopeResolver;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.core.io.FileSystemResource;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.context.request.RequestContextHolder;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

import javax.sql.DataSource;
import java.io.File;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;

/**
 * L2/L3 隔离库测试基类：
 * - 静态启动 MySQL 8 与 Redis 7 容器，全部 IT 共享同一套容器与 Spring 上下文；
 * - 按 7 份增量 SQL 的顺序在同一 JDBC 连接上初始化 schema 与种子数据；
 * - 通过 @DynamicPropertySource 把数据源/Redis/token/AI Key 覆盖为容器安全值；
 * - 每个用例前校验连接目标并清理测试数据、Redis 与本地静态缓存。
 */
@SpringBootTest(classes = RuoYiTestApplication.class, webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@ActiveProfiles({ "druid", "dashscope", "test" })
public abstract class AbstractIsolatedDbIT {

    protected static final String REDIS_PORT = "6379";

    /** 按顺序初始化的 14 份 SQL（不含诊断脚本 knows_diagnose_20260929.sql） */
    private static final String[] SCHEMA_SQL_FILES = {
            "knows_deploy_20260825.sql",
            "knows_202609_vector.sql",
            "knows_fix_20260825_snapshot_columns.sql",
            "knows_resume_application_20260914.sql",
            "knows_agent_upgrade_20260914.sql",
            "knows_notify_20260914.sql",
            "knows_rbac_visitor_20261225.sql",
            "knows_m1_task_queue_20261226.sql",
            "knows_m1_object_storage_20261226.sql",
            "knows_m2_ai_gateway_20261226.sql",
            "knows_m2_turn_sse_20261226.sql",
            "knows_m2_rag_qdrant_20261226.sql",
            "knows_m3_auth_session_20261226.sql",
            "knows_m3_admin_menu_20261226.sql"
    };

    /** 仅清理测试业务数据的表（种子表如 knows_career/interviewer 不清理） */
    private static final String[] CLEAN_TABLES = {
            "knows_chat_record",
            "knows_knowledge_vector",
            "knows_knowledge",
            "knows_interview_session",
            "knows_resume_analysis",
            "knows_resume",
            "knows_user_memory",
            "knows_job_application_event",
            "knows_job_application",
            "knows_notify_log",
            "knows_notify_setting",
            "knows_weekly_report",
            "knows_rag_eval_report",
            "knows_rag_eval_case",
            "knows_task_attempt",
            "knows_task_outbox",
            "knows_task",
            "shedlock",
            "knows_turn_event",
            "knows_chat_turn",
            "knows_ai_usage_ledger",
            "knows_knowledge_chunk",
            "knows_knowledge_document",
            "knows_rag_collection_state",
            "knows_sms_code_log",
            "knows_auth_session",
            "knows_external_identity",
            "knows_account"
    };

    protected static final MySQLContainer<?> MYSQL = new MySQLContainer<>(DockerImageName.parse("mysql:8.0"))
            .withDatabaseName("knows_test")
            .withUsername("knows_it")
            .withPassword("knows_it_password");

    protected static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379);

    private static boolean infrastructureStarted;

    @Autowired
    protected DataSource dataSource;

    @Autowired
    protected RedisConnectionFactory redisConnectionFactory;

    @Autowired
    protected Environment environment;

    @DynamicPropertySource
    static void registerIsolatedProperties(DynamicPropertyRegistry registry) {
        startInfrastructure();
        String containerUrl = MYSQL.getJdbcUrl();
        TestDatabaseGuard.assertNotDevelopmentDatabaseUrl(containerUrl, "Testcontainers MySQL URL");
        registry.add("spring.datasource.druid.master.url", () -> containerUrl);
        registry.add("spring.datasource.druid.master.username", MYSQL::getUsername);
        registry.add("spring.datasource.druid.master.password", MYSQL::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(Integer.parseInt(REDIS_PORT)));
        registry.add("token.secret", () -> "it-test-token-secret-0123456789abcdef");
        registry.add("spring.ai.dashscope.api-key", () -> "sk-xxxxxxxx");
    }

    private static synchronized void startInfrastructure() {
        if (infrastructureStarted) {
            return;
        }
        try {
            MYSQL.start();
            REDIS.start();
            initializeSchema();
            infrastructureStarted = true;
        } catch (RuntimeException e) {
            throw new IllegalStateException("隔离库容器启动或初始化失败（请确认 Docker 已运行）: " + e.getMessage(), e);
        }
    }

    private static void initializeSchema() {
        Path sqlDir = locateSqlDirectory();
        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())) {
            for (String fileName : SCHEMA_SQL_FILES) {
                File sqlFile = sqlDir.resolve(fileName).toFile();
                if (!sqlFile.isFile()) {
                    throw new IllegalStateException("缺少初始化 SQL: " + sqlFile.getAbsolutePath());
                }
                ScriptUtils.executeSqlScript(connection,
                        new EncodedResource(new FileSystemResource(sqlFile), StandardCharsets.UTF_8));
            }
        } catch (Exception e) {
            throw new IllegalStateException("初始化隔离库 SQL 失败: " + e.getMessage(), e);
        }
    }

    private static Path locateSqlDirectory() {
        String override = System.getProperty("knows.it.sqlDir");
        if (override != null && !override.isBlank()) {
            Path p = Paths.get(override).toAbsolutePath().normalize();
            if (Files.isRegularFile(p.resolve(SCHEMA_SQL_FILES[0]))) {
                return p;
            }
            throw new IllegalStateException("knows.it.sqlDir 未找到 " + SCHEMA_SQL_FILES[0] + ": " + p);
        }
        Path current = Paths.get(System.getProperty("user.dir")).toAbsolutePath().normalize();
        for (int depth = 0; depth < 8 && current != null; depth++) {
            Path[] candidates = {
                    current.resolve("sql"),
                    current.resolve("ruoyi-backend").resolve("sql"),
                    current.resolve("ruoyi-admin").resolve("..").resolve("sql").normalize()
            };
            for (Path candidate : candidates) {
                if (Files.isRegularFile(candidate.resolve(SCHEMA_SQL_FILES[0]))) {
                    return candidate.toAbsolutePath().normalize();
                }
            }
            current = current.getParent();
        }
        throw new IllegalStateException("未找到 SQL 初始化目录（需包含 " + SCHEMA_SQL_FILES[0] + "），当前目录="
                + System.getProperty("user.dir"));
    }

    @BeforeEach
    void resetIsolatedState() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
        clearStaticCache(QuotaRateLimiter.class, "QUOTA_CACHE");
        clearStaticCache(KnowsDataScopeResolver.class, "SCOPE_CACHE");
        verifyDatabaseTarget();
        flushRedis();
        cleanDatabase();
    }

    /** 每个用例执行前确认 Spring 配置与真实连接都指向容器库，绝不允许误连开发库 */
    protected void verifyDatabaseTarget() {
        String containerUrl = MYSQL.getJdbcUrl();
        String configuredUrl = environment.getProperty("spring.datasource.druid.master.url");
        TestDatabaseGuard.assertConfiguredUrlMatchesContainer(configuredUrl, containerUrl);
        try (Connection connection = dataSource.getConnection()) {
            String metadataUrl = connection.getMetaData().getURL();
            TestDatabaseGuard.assertConnectionMatchesContainer(metadataUrl, containerUrl);
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("获取隔离库连接失败: " + e.getMessage(), e);
        }
    }

    private void flushRedis() {
        RedisConnection connection = redisConnectionFactory.getConnection();
        try {
            connection.serverCommands().flushDb();
        } finally {
            connection.close();
        }
    }

    private void cleanDatabase() {
        JdbcTemplate jdbc = jdbc();
        for (String table : CLEAN_TABLES) {
            jdbc.update("DELETE FROM " + table);
        }
        jdbc.update("DELETE FROM knows_permission_resource WHERE resource_tag LIKE 'IT%'");
        jdbc.update("DELETE FROM sys_user_role WHERE user_id >= 100");
        jdbc.update("DELETE FROM sys_user WHERE user_id >= 100");
        // 还原后台可配置项，避免用例改配置污染后续用例
        jdbc.update("DELETE FROM sys_config WHERE config_key = 'knows.context.keepRounds'");
        jdbc.update("INSERT INTO sys_config(config_name, config_key, config_value, config_type, create_by, create_time, remark) "
                + "VALUES ('上下文保留轮数', 'knows.context.keepRounds', '5', 'N', 'admin', NOW(), '隔离测试默认值')");
    }

    private static void clearStaticCache(Class<?> owner, String fieldName) {
        try {
            Field field = owner.getDeclaredField(fieldName);
            field.setAccessible(true);
            Object value = field.get(null);
            if (value instanceof Cache<?, ?> cache) {
                cache.clear();
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("清理静态缓存失败: " + owner.getSimpleName() + "." + fieldName, e);
        }
    }

    /** 供用例直查隔离库数据 */
    protected JdbcTemplate jdbc() {
        return new JdbcTemplate(dataSource);
    }
}
