package com.ruoyi.knows.support;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 防误连守卫纯逻辑验证：不启动 Spring、不依赖 Docker。
 */
class TestDatabaseGuardIT {

    private static final String CONTAINER_URL =
            "jdbc:mysql://localhost:49153/knows_test?useSSL=false&allowPublicKeyRetrieval=true";
    private static final String DEV_URL =
            "jdbc:mysql://127.0.0.1:3306/knows?useUnicode=true&characterEncoding=utf8";

    @Test
    void shouldRejectDevelopmentDatabaseUrls() {
        assertThat(TestDatabaseGuard.isDevelopmentDatabaseUrl(DEV_URL)).isTrue();
        assertThat(TestDatabaseGuard.isDevelopmentDatabaseUrl(
                "jdbc:mysql://localhost:3306/knows?useSSL=false")).isTrue();
        assertThat(TestDatabaseGuard.isDevelopmentDatabaseUrl("jdbc:mysql://localhost:3306/knows")).isTrue();
        assertThat(TestDatabaseGuard.isDevelopmentDatabaseUrl(CONTAINER_URL)).isFalse();
    }

    @Test
    void shouldAcceptContainerUrlMatchingConfiguration() {
        assertThatCode(() -> TestDatabaseGuard.assertConfiguredUrlMatchesContainer(CONTAINER_URL, CONTAINER_URL))
                .doesNotThrowAnyException();
    }

    @Test
    void shouldRejectDevelopmentUrlEvenIfConfiguredMatches() {
        assertThatThrownBy(() -> TestDatabaseGuard.assertConfiguredUrlMatchesContainer(DEV_URL, DEV_URL))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("禁止连接开发库");
    }

    @Test
    void shouldRejectUrlMismatch() {
        String otherContainer = "jdbc:mysql://localhost:49154/knows_test?useSSL=false";
        assertThatThrownBy(() -> TestDatabaseGuard.assertConfiguredUrlMatchesContainer(CONTAINER_URL, otherContainer))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("不一致");
    }

    @Test
    void shouldRejectBlankUrl() {
        assertThatThrownBy(() -> TestDatabaseGuard.assertNotDevelopmentDatabaseUrl(null, "测试"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> TestDatabaseGuard.assertNotDevelopmentDatabaseUrl("  ", "测试"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldMatchConnectionMetadataIgnoringQueryParameters() {
        String metadataWithoutQuery = "jdbc:mysql://localhost:49153/knows_test";
        assertThatCode(() -> TestDatabaseGuard.assertConnectionMatchesContainer(metadataWithoutQuery, CONTAINER_URL))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> TestDatabaseGuard.assertConnectionMatchesContainer(DEV_URL, CONTAINER_URL))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("禁止连接开发库");
        assertThatThrownBy(() -> TestDatabaseGuard.assertConnectionMatchesContainer(
                "jdbc:mysql://localhost:49154/knows_test", CONTAINER_URL))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("未指向隔离容器库");
    }
}
