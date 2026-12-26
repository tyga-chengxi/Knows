package com.ruoyi.knows.service.impl;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.StringUtils;
import com.ruoyi.knows.common.OwnerAccess;
import com.ruoyi.knows.domain.KnowsChatRecord;
import com.ruoyi.knows.domain.vo.KnowsReviewVo;
import com.ruoyi.knows.service.IKnowsSessionService;
import com.ruoyi.knows.service.IKnowsWordExportService;
import com.ruoyi.knows.storage.ExportObjectArchiver;
import org.apache.poi.xwpf.usermodel.ParagraphAlignment;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;

/**
 * Word 全量导出实现：固定文档结构 ——
 * ① 标题与副标题；② 会话基础信息表；③ 综合评价与薄弱知识点；④ 全量问答记录（按轮序）。
 * 不区分语音/文字来源（定稿四.2），不带知识库附件与热词。
 *
 * @author ruoyi
 */
@Service
public class KnowsWordExportServiceImpl implements IKnowsWordExportService {

    private final IKnowsSessionService sessionService;
    private final ExportObjectArchiver exportObjectArchiver;

    public KnowsWordExportServiceImpl(IKnowsSessionService sessionService,
                                      ExportObjectArchiver exportObjectArchiver) {
        this.sessionService = sessionService;
        this.exportObjectArchiver = exportObjectArchiver;
    }

    @Override
    public byte[] exportWord(String sessionId) {
        // 复用复盘详情：行级过滤 + 归属校验已内置；进行中/已结束/已归档均可导出（历史完整留存）
        KnowsReviewVo vo = sessionService.getReviewDetail(sessionId);
        try (XWPFDocument doc = new XWPFDocument();
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            writeTitle(doc, vo);
            writeSessionInfo(doc, vo);
            writeEvaluation(doc, vo);
            writeDialogue(doc, vo);
            doc.write(bos);
            byte[] bytes = bos.toByteArray();
            exportObjectArchiver.archiveIfEnabled(currentUserIdQuietly(), sessionId, bytes);
            return bytes;
        } catch (IOException e) {
            throw new ServiceException("Word 导出失败：" + e.getMessage());
        }
    }

    private Long currentUserIdQuietly() {
        try {
            return OwnerAccess.currentUserId();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** ① 标题 + 副标题 */
    private void writeTitle(XWPFDocument doc, KnowsReviewVo vo) {
        XWPFParagraph title = doc.createParagraph();
        title.setAlignment(ParagraphAlignment.CENTER);
        title.setSpacingAfter(120);
        XWPFRun tRun = title.createRun();
        tRun.setText("面试复盘报告");
        tRun.setBold(true);
        tRun.setFontSize(18);
        tRun.setFontFamily("微软雅黑");

        XWPFParagraph sub = doc.createParagraph();
        sub.setAlignment(ParagraphAlignment.CENTER);
        sub.setSpacingAfter(360);
        XWPFRun sRun = sub.createRun();
        sRun.setText("Knows 秋招AI面试助手 · 会话全量记录");
        sRun.setFontSize(10);
        sRun.setColor("808080");
    }

    /** ② 会话基础信息表（职业/难度/面试官/类型/状态/时间/轮数/总分） */
    private void writeSessionInfo(XWPFDocument doc, KnowsReviewVo vo) {
        heading(doc, "一、会话信息");
        String[][] rows = new String[][]{
                {"面试职业", nvl(vo.getCareerName())},
                {"面试难度", vo.getDifficultyLevel() == null ? "-" : "Lv." + vo.getDifficultyLevel()},
                {"面试官", nvl(vo.getRoleName())},
                {"面试类型", typeText(vo.getInterviewType())},
                {"会话状态", statusText(vo.getStatus())},
                {"开始时间", fmt(vo.getStartedAt())},
                {"结束时间", fmt(vo.getEndedAt())},
                {"总对话轮数", nvl(vo.getTotalRounds())},
                {"面试总分", vo.getScoreTotal() == null ? "-" : vo.getScoreTotal().toPlainString()}
        };
        XWPFTable table = doc.createTable(rows.length, 2);
        for (int i = 0; i < rows.length; i++) {
            setCellText(table.getRow(i).getCell(0), rows[i][0], true);
            setCellText(table.getRow(i).getCell(1), rows[i][1], false);
        }
        // 表后空一行
        doc.createParagraph().setSpacingAfter(120);
    }

    /** ③ 综合评价（薄弱知识点已并入 evaluation，定稿拍板①） */
    private void writeEvaluation(XWPFDocument doc, KnowsReviewVo vo) {
        heading(doc, "二、综合评价与薄弱知识点");
        if (StringUtils.isBlank(vo.getEvaluation())) {
            body(doc, "（暂无综合评价）");
        } else {
            body(doc, vo.getEvaluation());
        }
    }

    /** ④ 全量问答记录（按轮序：用户回答 / AI提问+评分+建议） */
    private void writeDialogue(XWPFDocument doc, KnowsReviewVo vo) {
        heading(doc, "三、全量问答记录");
        List<KnowsChatRecord> messages = vo.getMessages();
        if (messages == null || messages.isEmpty()) {
            body(doc, "（暂无对话记录）");
            return;
        }
        for (KnowsChatRecord msg : messages) {
            boolean user = "u".equals(msg.getSender());
            // 说话人 + 轮次
            XWPFParagraph head = doc.createParagraph();
            head.setSpacingBefore(120);
            XWPFRun nameRun = head.createRun();
            nameRun.setText((user ? "我" : (StringUtils.isNotBlank(vo.getRoleName()) ? vo.getRoleName() : "AI面试官"))
                    + "（第" + nvl(msg.getRoundNum()) + "轮）");
            nameRun.setBold(true);
            nameRun.setFontSize(11);
            nameRun.setColor(user ? "409EFF" : "67C23A");
            // 内容
            XWPFParagraph content = doc.createParagraph();
            content.setSpacingAfter(60);
            XWPFRun cRun = content.createRun();
            cRun.setText(msg.getContent() == null ? "" : msg.getContent());
            cRun.setFontSize(11);
            cRun.setFontFamily("微软雅黑");
            // AI侧评分 + 优化建议
            if (!user && (msg.getQuestionScore() != null || StringUtils.isNotBlank(msg.getSuggestion()))) {
                StringBuilder sb = new StringBuilder();
                if (msg.getQuestionScore() != null) {
                    sb.append("本题评分：").append(msg.getQuestionScore().toPlainString());
                }
                if (StringUtils.isNotBlank(msg.getSuggestion())) {
                    if (sb.length() > 0) {
                        sb.append("　");
                    }
                    sb.append("优化建议：").append(msg.getSuggestion());
                }
                XWPFParagraph score = doc.createParagraph();
                score.setSpacingAfter(120);
                XWPFRun sRun = score.createRun();
                sRun.setText(sb.toString());
                sRun.setFontSize(10);
                sRun.setColor("909399");
            }
        }
    }

    /** 章节标题 */
    private void heading(XWPFDocument doc, String text) {
        XWPFParagraph p = doc.createParagraph();
        p.setSpacingBefore(200);
        p.setSpacingAfter(120);
        XWPFRun run = p.createRun();
        run.setText(text);
        run.setBold(true);
        run.setFontSize(14);
        run.setFontFamily("微软雅黑");
    }

    /** 正文段落 */
    private void body(XWPFDocument doc, String text) {
        XWPFParagraph p = doc.createParagraph();
        p.setSpacingAfter(120);
        XWPFRun run = p.createRun();
        run.setText(text);
        run.setFontSize(11);
        run.setFontFamily("微软雅黑");
    }

    /** 表格单元格文本（复用首个段落，清空默认空 run 后写入） */
    private void setCellText(XWPFTableCell cell, String text, boolean bold) {
        XWPFParagraph p = cell.getParagraphs().isEmpty() ? cell.addParagraph() : cell.getParagraphs().get(0);
        for (int i = p.getRuns().size() - 1; i >= 0; i--) {
            p.removeRun(i);
        }
        XWPFRun run = p.createRun();
        run.setText(text);
        run.setBold(bold);
    }

    private String typeText(String t) {
        return switch (t) {
            case "0" -> "标准面试";
            case "1" -> "专项刷题";
            case "2" -> "自由对话";
            default -> "-";
        };
    }

    private String statusText(String s) {
        return switch (s) {
            case "0" -> "进行中";
            case "1" -> "已结束";
            case "2" -> "已归档";
            default -> "-";
        };
    }

    private String nvl(Object o) {
        return o == null ? "-" : String.valueOf(o);
    }

    private String fmt(Date date) {
        if (date == null) {
            return "-";
        }
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(date);
    }
}
