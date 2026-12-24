package com.ruoyi.knows.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.IService;
import com.ruoyi.knows.domain.KnowsResume;
import com.ruoyi.knows.domain.KnowsResumeAnalysis;
import com.ruoyi.knows.domain.vo.KnowsResumeVo;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;

/**
 * 简历智能分析服务
 *
 * 链路：上传 → 原文件落私有目录 + 解析全文入库 → 建分析任务（status=0 解析中）
 *       → 异步调 qwen-max 生成 Markdown 体检报告 → 回写 status=1/2（失败可重试）
 * 前端 2s 轮询分析状态（单次分析远超前端 10s 请求超时，故全程异步）。
 * 行级归属：全部方法按「仅本人」过滤（简历含个人信息，不开放管理员越权查看）。
 *
 * @author ruoyi
 */
public interface IKnowsResumeService extends IService<KnowsResume> {

    /** 分析状态：解析中 */
    String ST_RUNNING = "0";
    /** 分析状态：已生成 */
    String ST_DONE = "1";
    /** 分析状态：失败 */
    String ST_FAILED = "2";

    /** 简历原文件下载载体：磁盘文件 + 建议的下载文件名（含后缀） */
    record ResumeFile(File file, String downloadName) {
    }

    /** 上传结果：简历ID + 首次分析任务ID（前端据此轮询分析状态） */
    record UploadResult(Long resumeId, Long analysisId) {
    }

    /**
     * 上传简历：配额校验 → 原文件落私有目录 → 解析全文 → 落库（简历 + 首次分析任务）→ 提交异步分析
     */
    UploadResult upload(MultipartFile file, String resumeName, Long targetCareerId, String targetJd);

    /**
     * 分页查询当前用户简历（含最新分析摘要，不含报告与全文大字段）
     * @param analysisStatus 分析状态筛选（按「最新一次分析」状态精确过滤，空=全部）
     */
    IPage<KnowsResumeVo> pageResumes(int pageNum, int pageSize, String resumeName, String analysisStatus);

    /** 详情（含最新分析报告与解析全文） */
    KnowsResumeVo getResumeDetail(Long resumeId);

    /** 修改简历展示名（目标岗位方向随分析任务走，见 reanalyze） */
    int updateResume(KnowsResume resume);

    /** 删除简历：逻辑删简历 + 其全部分析，并 best-effort 物理删除原文件 */
    int deleteResumeById(Long resumeId);

    /** 查询分析结果（轮询用，含报告） */
    KnowsResumeAnalysis getAnalysis(Long analysisId);

    /**
     * 换方向/JD 重新分析：新建一条分析任务（保留历史报告），提交异步
     * @return 新分析ID
     */
    Long reanalyze(Long resumeId, Long targetCareerId, String targetJd);

    /** 重试失败的分析（仅 status=2 可重试：CAS 2→0 防并发重复提交） */
    void retryAnalysis(Long analysisId);

    /** 读取简历原文件（下载用，归属校验通过后返回文件与建议文件名） */
    ResumeFile download(Long resumeId);

    /**
     * 构造面试用简历摘要（会话创建时快照入库，供角色 Prompt 注入）
     * 归属校验（仅本人）+ 取最新「已生成」分析；简历不存在/非本人/无成功分析均抛 ServiceException。
     * @return 摘要（≤1200字）
     */
    String buildInterviewDigest(Long resumeId);
}
