package com.ruoyi.knows.utils;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * L1 零库单测：ResumeReportParser（综合评分、技能标签归一化、元信息剥离与段落抽取）
 */
class ResumeReportParserTest {

    @Test
    void parseScoreValidatesRangeAndRoundsHalfUp() {
        assertThat(ResumeReportParser.parseScore("报告内容\n评分：7.55/10"))
                .isEqualByComparingTo(new BigDecimal("7.6"));
        assertThat(ResumeReportParser.parseScore("评分: 1/10"))
                .isEqualByComparingTo(new BigDecimal("1.0"));
        assertThat(ResumeReportParser.parseScore("评分：10/10"))
                .isEqualByComparingTo(new BigDecimal("10.0"));

        // 反例：越界或缺失应返回 null，不抛异常
        assertThat(ResumeReportParser.parseScore("评分：0.5/10")).isNull();
        assertThat(ResumeReportParser.parseScore("评分：10.5/10")).isNull();
        assertThat(ResumeReportParser.parseScore("无评分行")).isNull();
        assertThat(ResumeReportParser.parseScore(null)).isNull();
    }

    @Test
    void parseSkillTagsNormalizesSeparatorsDeduplicatesAndFiltersOversizedItems() {
        String report = """
                ## 综合评价
                项目结构清晰。
                ## 技能标签
                - **Java**，Spring Boot；MySQL、Redis | Java
                1. RocketMQ, 这是一个超过三十个字符会被当作误抓正文而直接丢弃的超长句子描述内容
                评分：8.0/10
                """;

        assertThat(ResumeReportParser.parseSkillTags(report))
                .isEqualTo("Java,Spring Boot,MySQL,Redis,RocketMQ");
    }

    @Test
    void parseSkillTagsTruncatesTotalLengthAt500AndHandlesMissingSection() {
        StringBuilder sb = new StringBuilder("## 技能标签\n");
        for (int i = 1; i <= 80; i++) {
            sb.append("SkillTag").append(i).append(",");
        }
        String tags = ResumeReportParser.parseSkillTags(sb.toString());
        assertThat(tags).isNotNull().hasSize(500);

        assertThat(ResumeReportParser.parseSkillTags("## 综合评价\n只有评价")).isNull();
        assertThat(ResumeReportParser.parseSkillTags(null)).isNull();
    }

    @Test
    void stripMetaBlockRemovesSkillTagSectionAndScoreLineWhileKeepingBody() {
        String report = """
                ## 综合评价
                具备扎实的 Java 后端基础。



                ## 技能标签
                Java, Spring Boot, MySQL
                ## 优化建议
                量化高并发压测指标。
                评分：8.2/10
                """;

        String stripped = ResumeReportParser.stripMetaBlock(report);
        assertThat(stripped)
                .contains("## 综合评价")
                .contains("具备扎实的 Java 后端基础。")
                .contains("## 优化建议")
                .contains("量化高并发压测指标。")
                .doesNotContain("技能标签")
                .doesNotContain("评分：8.2/10")
                .doesNotContain("\n\n\n");
    }

    @Test
    void extractSectionFindsTargetHeadingAndStopsAtNextHeadingOrScore() {
        String report = """
                ## 综合评价
                整体匹配度较高。
                架构思路清晰。
                ## 风险短板
                缺少分布式事务落地案例。
                评分：7.8/10
                """;

        assertThat(ResumeReportParser.extractSection(report, "综合评价"))
                .isEqualTo("整体匹配度较高。\n架构思路清晰。");
        assertThat(ResumeReportParser.extractSection(report, "风险短板"))
                .isEqualTo("缺少分布式事务落地案例。");
        assertThat(ResumeReportParser.extractSection(report, "不存在的标题")).isNull();
        assertThat(ResumeReportParser.extractSection(null, "综合评价")).isNull();
    }
}
