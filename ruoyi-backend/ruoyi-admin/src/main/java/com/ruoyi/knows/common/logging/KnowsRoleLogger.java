package com.ruoyi.knows.common.logging;

import com.ruoyi.knows.config.KnowsRuntimeRole;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.Arrays;

/**
 * 启动时输出当前运行角色与激活 profile，便于在 Compose 双角色部署中确认
 * api 未启用队列消费与定时任务、worker 正常启用，且不打印任何密钥。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class KnowsRoleLogger implements ApplicationRunner {

    private final KnowsRuntimeRole runtimeRole;
    private final Environment environment;

    @Override
    public void run(ApplicationArguments args) {
        logRole();
    }

    public void logRole() {
        String profiles = environment.getActiveProfiles().length == 0
                ? "default"
                : String.join(",", Arrays.asList(environment.getActiveProfiles()));
        log.info("[Knows运行角色] profiles={} role={} workerEnabled={} scheduledEnabled={}",
                profiles, runtimeRole.describe(),
                runtimeRole.isWorkerEnabled(), runtimeRole.isScheduledEnabled());
        if (!runtimeRole.isWorkerEnabled() && runtimeRole.isScheduledEnabled()) {
            log.warn("[Knows运行角色] 当前未启用 worker 但启用了定时任务，请确认 KNOWS_WORKER_SCHEDULED_ENABLED 配置");
        }
    }
}
