package com.ruoyi;

import com.ruoyi.knows.support.TestDoublesConfig;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;

/**
 * 集成测试专用启动类：排除 RuoYiApplication 以屏蔽 @EnableScheduling，
 * 避免定时任务在隔离库测试期间触发；其余业务组件与配置类按生产一致加载。
 */
@SpringBootConfiguration
@EnableAutoConfiguration(exclude = { DataSourceAutoConfiguration.class })
@ComponentScan(
        basePackages = "com.ruoyi",
        excludeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = RuoYiApplication.class))
@Import(TestDoublesConfig.class)
public class RuoYiTestApplication {
}
