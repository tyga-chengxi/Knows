package com.ruoyi.knows.config;

import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * M1 ShedLock JDBC 配置：与数据库时间对齐，锁表固定 shedlock；
 * worker 调度关闭（api 角色 / 测试）时不启用调度锁切面。
 */
@Configuration
@EnableSchedulerLock(defaultLockAtMostFor = "PT10M",
        interceptMode = EnableSchedulerLock.InterceptMode.PROXY_METHOD)
@ConditionalOnProperty(prefix = "knows.worker", name = "scheduled-enabled",
        havingValue = "true", matchIfMissing = true)
public class KnowsSchedulerLockConfig {

    @Bean
    public LockProvider lockProvider(JdbcTemplate jdbcTemplate) {
        JdbcTemplateLockProvider.Configuration configuration = JdbcTemplateLockProvider.Configuration.builder()
                .withJdbcTemplate(jdbcTemplate)
                .withTableName("shedlock")
                .usingDbTime()
                .build();
        return new JdbcTemplateLockProvider(configuration);
    }
}
