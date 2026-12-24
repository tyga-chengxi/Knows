package com.ruoyi.knows.service;

/**
 * Word 全量导出服务：固定导出整场完整对话（会话信息 + 综合评价[含薄弱知识点] + 全量打分问答），
 * 无知识库附件、无热词（定稿三.2）。数据复用复盘详情，行级数据过滤 + 归属校验已内置。
 *
 * @author ruoyi
 */
public interface IKnowsWordExportService {

    /** 生成会话复盘 Word 文档字节流（.docx） */
    byte[] exportWord(String sessionId);
}
