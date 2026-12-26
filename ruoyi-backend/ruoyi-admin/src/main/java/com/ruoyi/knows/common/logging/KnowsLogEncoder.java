package com.ruoyi.knows.common.logging;

import ch.qos.logback.classic.encoder.PatternLayoutEncoder;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.encoder.EncoderBase;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;

/**
 * M5 零依赖可切换日志编码器（LOG_FORMAT=text|json）：
 * - 默认 {@code text}：委派标准 {@link PatternLayoutEncoder}（沿用 {@code log.pattern}，输出与既有完全一致）；
 * - 设为 {@code json}：通过 {@link KnowsJsonLogFormatter} 输出脱敏单行 JSON，保持 {@code logback-spring.xml} 单 root。
 */
public class KnowsLogEncoder extends EncoderBase<ILoggingEvent> {

    private static final byte[] EMPTY = new byte[0];

    private String format = "text";
    private String textPattern = "%d{yyyy-MM-dd HH:mm:ss.SSS} [%thread] %-5level %logger{36} traceId=%X{traceId:-} - %maskedMsg%n%ex";
    private String serviceName = "knows-app";
    private String instanceName;
    private PatternLayoutEncoder textDelegate;

    public void setFormat(String format) {
        this.format = format;
    }

    public String getFormat() {
        return format;
    }

    public void setTextPattern(String textPattern) {
        this.textPattern = textPattern;
    }

    public void setServiceName(String serviceName) {
        this.serviceName = serviceName;
    }

    public void setInstanceName(String instanceName) {
        this.instanceName = instanceName;
    }

    public boolean isJsonMode() {
        return "json".equalsIgnoreCase(format == null ? "" : format.trim());
    }

    @Override
    public void start() {
        if (instanceName == null || instanceName.isBlank()) {
            instanceName = resolveHostName();
        }
        if (!isJsonMode()) {
            PatternLayoutEncoder delegate = new PatternLayoutEncoder();
            delegate.setContext(getContext());
            delegate.setCharset(StandardCharsets.UTF_8);
            delegate.setPattern(textPattern);
            delegate.start();
            this.textDelegate = delegate;
        }
        super.start();
    }

    @Override
    public void stop() {
        if (textDelegate != null) {
            textDelegate.stop();
        }
        super.stop();
    }

    @Override
    public byte[] headerBytes() {
        return !isJsonMode() && textDelegate != null ? textDelegate.headerBytes() : EMPTY;
    }

    @Override
    public byte[] encode(ILoggingEvent event) {
        if (isJsonMode()) {
            return KnowsJsonLogFormatter.format(event, serviceName, instanceName).getBytes(StandardCharsets.UTF_8);
        }
        if (textDelegate != null) {
            return textDelegate.encode(event);
        }
        return (LogMasker.mask(event.getFormattedMessage()) + "\n").getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public byte[] footerBytes() {
        return !isJsonMode() && textDelegate != null ? textDelegate.footerBytes() : EMPTY;
    }

    private static String resolveHostName() {
        String envHost = System.getenv("HOSTNAME");
        if (envHost != null && !envHost.isBlank()) {
            return envHost.trim();
        }
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            return "local";
        }
    }
}
