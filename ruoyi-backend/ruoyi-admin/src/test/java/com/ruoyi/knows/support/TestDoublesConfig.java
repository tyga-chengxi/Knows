package com.ruoyi.knows.support;

import com.ruoyi.knows.common.KnowsMailSender;
import com.ruoyi.knows.service.DashScopeAsrService;
import org.mockito.Mockito;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.mail.javamail.JavaMailSender;

/**
 * L2/L3 隔离库测试的外部依赖替身：
 * - ChatModel / EmbeddingModel：大模型与向量化不访问真实 DashScope；
 * - DashScopeAsrService：语音识别不访问真实服务；
 * - KnowsMailSender / JavaMailSender：邮件通道默认未配置，不发送真实邮件。
 */
@Configuration
public class TestDoublesConfig {

    @Bean
    @Primary
    public ChatModel testChatModel() {
        return Mockito.mock(ChatModel.class);
    }

    @Bean
    @Primary
    public EmbeddingModel testEmbeddingModel() {
        EmbeddingModel model = Mockito.mock(EmbeddingModel.class);
        Mockito.when(model.embed(Mockito.anyString()))
                .thenThrow(new IllegalStateException("embedding disabled in isolated tests"));
        return model;
    }

    @Bean
    @Primary
    public DashScopeAsrService testAsrService() {
        return Mockito.mock(DashScopeAsrService.class);
    }

    @Bean
    @Primary
    public KnowsMailSender testMailSender() {
        KnowsMailSender sender = Mockito.mock(KnowsMailSender.class);
        Mockito.when(sender.isConfigured()).thenReturn(false);
        return sender;
    }

    @Bean
    @Primary
    public JavaMailSender testJavaMailSender() {
        return Mockito.mock(JavaMailSender.class);
    }
}
