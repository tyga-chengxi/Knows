package com.ruoyi.knows.common.logging;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * L1 零库单测：真实 logback-spring.xml 配置约束
 * - 日志 pattern 同时包含 %maskedMsg 与 %ex，禁止裸 %msg；
 * - sys-user / knows-ai 独立 logger 不向上传播；
 * - 仅保留唯一 root。
 */
class LogbackConfigTest {

    @Test
    void logbackConfigSatisfiesMaskingExceptionAndLoggerIsolation() throws Exception {
        Path config = locateLogbackConfig();
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(false);
        Document doc = factory.newDocumentBuilder().parse(config.toFile());

        String pattern = null;
        NodeList properties = doc.getElementsByTagName("property");
        for (int i = 0; i < properties.getLength(); i++) {
            Element el = (Element) properties.item(i);
            if ("log.pattern".equals(el.getAttribute("name"))) {
                pattern = el.getAttribute("value");
            }
        }
        assertThat(pattern).isNotNull();
        assertThat(pattern).contains("%maskedMsg");
        assertThat(pattern).contains("%ex");
        assertThat(pattern).doesNotContain("%msg");

        boolean maskedConverter = false;
        NodeList conversions = doc.getElementsByTagName("conversionRule");
        for (int i = 0; i < conversions.getLength(); i++) {
            Element el = (Element) conversions.item(i);
            if ("maskedMsg".equals(el.getAttribute("conversionWord"))) {
                maskedConverter = true;
            }
        }
        assertThat(maskedConverter).isTrue();

        assertLoggerAdditivity(doc, "sys-user");
        assertLoggerAdditivity(doc, "knows-ai");

        assertThat(doc.getElementsByTagName("root").getLength()).isEqualTo(1);
    }

    private void assertLoggerAdditivity(Document doc, String loggerName) {
        NodeList loggers = doc.getElementsByTagName("logger");
        Element matched = null;
        for (int i = 0; i < loggers.getLength(); i++) {
            Element el = (Element) loggers.item(i);
            if (loggerName.equals(el.getAttribute("name"))) {
                matched = el;
            }
        }
        assertThat(matched).as("logger %s 应存在", loggerName).isNotNull();
        assertThat(matched.getAttribute("additivity")).isEqualTo("false");
        NodeList children = matched.getChildNodes();
        boolean hasAppenderRef = false;
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child instanceof Element el && "appender-ref".equals(el.getTagName())) {
                hasAppenderRef = true;
            }
        }
        assertThat(hasAppenderRef).as("logger %s 应独立绑定 appender-ref", loggerName).isTrue();
    }

    private Path locateLogbackConfig() {
        Path current = Paths.get(System.getProperty("user.dir")).toAbsolutePath().normalize();
        for (int depth = 0; depth < 8 && current != null; depth++) {
            Path[] candidates = {
                    current.resolve("ruoyi-backend/ruoyi-admin/src/main/resources/logback-spring.xml"),
                    current.resolve("ruoyi-admin/src/main/resources/logback-spring.xml"),
                    current.resolve("src/main/resources/logback-spring.xml")
            };
            for (Path candidate : candidates) {
                if (Files.isRegularFile(candidate)) {
                    return candidate;
                }
            }
            current = current.getParent();
        }
        throw new IllegalStateException("未找到 logback-spring.xml，当前目录=" + System.getProperty("user.dir"));
    }
}
