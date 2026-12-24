package com.ruoyi.knows.domain.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * 投递日志统计看板 VO
 * 只返回字典键值，标签文案由前端 useDict 映射（避免后端重复维护字典文案）
 *
 * @author ruoyi
 */
@Data
public class KnowsApplicationStatsVo {

    /** 投递总数 */
    private int total;

    /** 进行中（笔试及以后、未终结：1~5） */
    private int interviewing;

    /** Offer 数（状态6） */
    private int offerCount;

    /** 已挂 + 已放弃（状态7/8） */
    private int closedCount;

    /** 笔试及以后的比例（含 Offer，0~100，用于看板展示转化） */
    private int progressRate;

    /** 各状态计数（按状态值升序，即漏斗顺序） */
    private List<CountItem> byStatus = new ArrayList<>();

    /** 各渠道计数（按数量降序） */
    private List<CountItem> byChannel = new ArrayList<>();

    /** 近6个月投递量（按月升序） */
    private List<MonthItem> monthly = new ArrayList<>();

    /** 待跟进（nextDate 非空且状态未终结，按日期升序，最多10条） */
    private List<UpcomingItem> upcoming = new ArrayList<>();

    /** 状态/渠道计数项 */
    @Data
    public static class CountItem {
        /** 字典键值 */
        private String key;
        private int count;

        public CountItem() {
        }

        public CountItem(String key, int count) {
            this.key = key;
            this.count = count;
        }
    }

    /** 月度计数项 */
    @Data
    public static class MonthItem {
        /** yyyy-MM */
        private String month;
        private int count;

        public MonthItem() {
        }

        public MonthItem(String month, int count) {
            this.month = month;
            this.count = count;
        }
    }

    /** 待跟进项 */
    @Data
    public static class UpcomingItem {
        private Long applicationId;
        private String companyName;
        private String positionName;
        private String status;
        private String nextAction;

        @JsonFormat(pattern = "yyyy-MM-dd")
        private Date nextDate;
    }
}
