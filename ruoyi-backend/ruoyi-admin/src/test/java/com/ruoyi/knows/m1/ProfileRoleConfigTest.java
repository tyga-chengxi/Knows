package com.ruoyi.knows.m1;

import com.ruoyi.knows.config.KnowsRuntimeRole;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;

import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * L1 零库单测：双运行角色配置（application.yml / application-api.yml / application-worker.yml）
 * 与 KnowsRuntimeRole 语义解析。
 */
class ProfileRoleConfigTest {

    @Test
    void apiProfileDisablesWorkerAndScheduledTasks() {
        Properties api = loadYaml("application-api.yml");
        boolean workerEnabled = Boolean.parseBoolean(api.getProperty("knows.worker.enabled"));
        boolean scheduledEnabled = Boolean.parseBoolean(api.getProperty("knows.worker.scheduled-enabled"));

        assertThat(workerEnabled).isFalse();
        assertThat(scheduledEnabled).isFalse();

        KnowsRuntimeRole role = new KnowsRuntimeRole(workerEnabled, scheduledEnabled);
        assertThat(role.isApiOnly()).isTrue();
        assertThat(role.isWorkerEnabled()).isFalse();
        assertThat(role.isScheduledEnabled()).isFalse();
        assertThat(role.describe()).isEqualTo("api");
    }

    @Test
    void workerProfileEnablesWorkerAndScheduledTasks() {
        Properties worker = loadYaml("application-worker.yml");
        boolean workerEnabled = Boolean.parseBoolean(worker.getProperty("knows.worker.enabled"));
        boolean scheduledEnabled = Boolean.parseBoolean(worker.getProperty("knows.worker.scheduled-enabled"));

        assertThat(workerEnabled).isTrue();
        assertThat(scheduledEnabled).isTrue();
        assertThat(worker.getProperty("server.port")).isNotBlank();

        KnowsRuntimeRole role = new KnowsRuntimeRole(workerEnabled, scheduledEnabled);
        assertThat(role.isApiOnly()).isFalse();
        assertThat(role.isWorkerEnabled()).isTrue();
        assertThat(role.isScheduledEnabled()).isTrue();
        assertThat(role.describe()).isEqualTo("all-or-worker");
    }

    @Test
    void defaultConfigKeepsLocalModeAndAllRoleDefaults() {
        Properties base = loadYaml("application.yml");
        assertThat(base.getProperty("knows.worker.enabled")).contains(":true");
        assertThat(base.getProperty("knows.worker.scheduled-enabled")).contains(":true");
        assertThat(base.getProperty("knows.storage.type")).contains(":local");
        assertThat(base.getProperty("knows.export.store-object")).contains(":false");
        assertThat(base.getProperty("knows.queue.streams.resume.key")).isEqualTo("stream:task:resume");
        assertThat(base.getProperty("knows.queue.streams.weekly.key")).isEqualTo("stream:task:weekly");

        KnowsRuntimeRole mixed = new KnowsRuntimeRole(true, false);
        assertThat(mixed.isApiOnly()).isFalse();
        assertThat(mixed.describe()).isEqualTo("worker=true,scheduled=false");
    }

    private static Properties loadYaml(String classpathLocation) {
        YamlPropertiesFactoryBean factory = new YamlPropertiesFactoryBean();
        factory.setResources(new ClassPathResource(classpathLocation));
        Properties props = factory.getObject();
        assertThat(props).as("YAML resource %s", classpathLocation).isNotNull();
        return props;
    }
}
