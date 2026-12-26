package com.ruoyi.knows.config;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.redisson.config.SingleServerConfig;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.data.redis.RedisProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.connection.RedisPassword;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.util.StringUtils;

import java.time.Duration;

/**
 * M1 Redis 双连接配置：
 * - cache：默认缓存/Token/验证码连接（spring.data.redis.*，作为 @Primary）；
 * - core：队列 Streams 与 Redisson 连接（knows.core.redis.*，留空回落 spring.data.redis.*）；
 * - knowsCoreStringRedisTemplate 显式绑定 core，RuoYi 既有 RedisTemplate 仍绑定 cache。
 */
@Configuration
public class KnowsCoreRedisConfig {

    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(10);

    @Bean
    @Primary
    public LettuceConnectionFactory cacheRedisConnectionFactory(RedisProperties properties) {
        RedisStandaloneConfiguration standalone = new RedisStandaloneConfiguration();
        standalone.setHostName(properties.getHost());
        standalone.setPort(properties.getPort());
        standalone.setDatabase(properties.getDatabase());
        applyCredentials(standalone, properties.getUsername(), properties.getPassword());
        return new LettuceConnectionFactory(standalone, lettuceClientConfiguration(properties));
    }

    @Bean
    public LettuceConnectionFactory coreRedisConnectionFactory(
            RedisProperties properties,
            @Value("${knows.core.redis.host:}") String coreHost,
            @Value("${knows.core.redis.port:0}") int corePort,
            @Value("${knows.core.redis.password:}") String corePassword,
            @Value("${knows.core.redis.database:0}") int coreDatabase) {
        String host = StringUtils.hasText(coreHost) ? coreHost.trim() : properties.getHost();
        int port = corePort > 0 ? corePort : properties.getPort();
        String password = StringUtils.hasText(corePassword) ? corePassword : properties.getPassword();
        String username = StringUtils.hasText(corePassword) ? null : properties.getUsername();
        RedisStandaloneConfiguration standalone = new RedisStandaloneConfiguration();
        standalone.setHostName(host);
        standalone.setPort(port);
        standalone.setDatabase(Math.max(0, coreDatabase));
        applyCredentials(standalone, username, password);
        return new LettuceConnectionFactory(standalone, lettuceClientConfiguration(properties));
    }

    @Bean
    @Primary
    public StringRedisTemplate stringRedisTemplate(
            @Qualifier("cacheRedisConnectionFactory") LettuceConnectionFactory cacheFactory) {
        return buildStringRedisTemplate(cacheFactory);
    }

    @Bean
    public StringRedisTemplate knowsCoreStringRedisTemplate(
            @Qualifier("coreRedisConnectionFactory") LettuceConnectionFactory coreFactory) {
        return buildStringRedisTemplate(coreFactory);
    }

    @Bean(destroyMethod = "shutdown")
    @Primary
    public RedissonClient redissonClient(
            RedisProperties properties,
            @Value("${knows.core.redis.host:}") String coreHost,
            @Value("${knows.core.redis.port:0}") int corePort,
            @Value("${knows.core.redis.password:}") String corePassword,
            @Value("${knows.core.redis.database:0}") int coreDatabase) {
        String host = StringUtils.hasText(coreHost) ? coreHost.trim() : properties.getHost();
        int port = corePort > 0 ? corePort : properties.getPort();
        String password = StringUtils.hasText(corePassword) ? corePassword : properties.getPassword();
        String username = StringUtils.hasText(corePassword) ? null : properties.getUsername();

        Config config = new Config();
        SingleServerConfig server = config.useSingleServer()
                .setAddress("redis://" + host + ":" + port)
                .setDatabase(Math.max(0, coreDatabase));
        if (StringUtils.hasText(password)) {
            server.setPassword(password);
        }
        if (StringUtils.hasText(username)) {
            server.setUsername(username);
        }
        return Redisson.create(config);
    }

    private static StringRedisTemplate buildStringRedisTemplate(LettuceConnectionFactory factory) {
        StringRedisTemplate template = new StringRedisTemplate(factory);
        template.afterPropertiesSet();
        return template;
    }

    private static LettuceClientConfiguration lettuceClientConfiguration(RedisProperties properties) {
        Duration timeout = properties.getTimeout() == null ? DEFAULT_TIMEOUT : properties.getTimeout();
        LettuceClientConfiguration.LettuceClientConfigurationBuilder builder =
                LettuceClientConfiguration.builder().commandTimeout(timeout);
        if (properties.getLettuce() != null && properties.getLettuce().getShutdownTimeout() != null) {
            builder.shutdownTimeout(properties.getLettuce().getShutdownTimeout());
        }
        return builder.build();
    }

    private static void applyCredentials(RedisStandaloneConfiguration standalone, String username, String password) {
        if (StringUtils.hasText(username)) {
            standalone.setUsername(username);
        }
        if (StringUtils.hasText(password)) {
            standalone.setPassword(RedisPassword.of(password));
        }
    }
}
