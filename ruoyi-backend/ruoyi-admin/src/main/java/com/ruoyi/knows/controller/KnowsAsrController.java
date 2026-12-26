package com.ruoyi.knows.controller;

import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.knows.common.OwnerAccess;
import com.ruoyi.knows.common.QuotaRateLimiter;
import com.ruoyi.knows.common.QuotaReservation;
import com.ruoyi.knows.ratelimit.KnowsRateLimit;
import com.ruoyi.knows.ratelimit.RateLimitDimension;
import com.ruoyi.knows.service.DashScopeAsrService;
import com.ruoyi.knows.storage.AsrTempObjectService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.HashMap;
import java.util.Map;

/**
 * 一句话语音识别 Controller（dashscope-sdk-java 文件级直调）
 *
 * 链路：判空 → 配额预占 → AsrTempObjectService（WAV头校验 + 落 knows-asr-temp + 准备本地 File）→
 * Recognition.call(File) → finally 强制双清理（对象 + 本地临时文件）→ 返回 { text, sessionId }
 *
 * 错误码：400 格式不符/超5MB/超60s；403 配额超限；500 ASR失败（前端降级文字）
 *
 * @author ruoyi
 */
@RestController
@RequestMapping("/knows/asr")
public class KnowsAsrController extends BaseController {

    private static final Logger log = LoggerFactory.getLogger(KnowsAsrController.class);

    private final DashScopeAsrService asrService;
    private final QuotaRateLimiter quotaRateLimiter;
    private final AsrTempObjectService asrTempObjectService;

    public KnowsAsrController(DashScopeAsrService asrService,
                              QuotaRateLimiter quotaRateLimiter,
                              AsrTempObjectService asrTempObjectService) {
        this.asrService = asrService;
        this.quotaRateLimiter = quotaRateLimiter;
        this.asrTempObjectService = asrTempObjectService;
    }

    /**
     * 语音识别：multipart 上传 WAV，识别后回填前端输入框。
     * 成功：{ code:200, text:"识别文本", sessionId:"..." }
     */
    @KnowsRateLimit(rule = "upload", dimension = RateLimitDimension.IP_AND_USER, windowSeconds = 60, maxRequests = 15)
    @PreAuthorize("@ss.hasPermi('knows:asr:recognize')")
    @PostMapping("/recognize")
    public AjaxResult recognize(@RequestParam("file") MultipartFile file,
                                @RequestParam(value = "sessionId", required = false) String sessionId) {
        // ① 判空
        if (file == null || file.isEmpty()) {
            return AjaxResult.error(400, "音频文件为空，请重新录音");
        }

        // ② 配额预占（ASR apiType=0；已发起外部识别保留计数，仅本地失败/未发起外部调用时归还）
        QuotaReservation reservation = quotaRateLimiter.reserve(
                OwnerAccess.currentRoleId(), SecurityUtils.getUserId(), QuotaRateLimiter.API_TYPE_ASR);
        boolean externalCalled = false;

        // ③ WAV 校验 + 写入 knows-asr-temp + 准备本地 File；finally 强制双清理
        AsrTempObjectService.PreparedAsrTemp handle = null;
        try {
            handle = asrTempObjectService.prepare(file);

            // ④ 识别
            externalCalled = true;
            String text = asrService.recognize(handle.localFile(), sessionId);

            Map<String, Object> data = new HashMap<>();
            data.put("text", text);
            data.put("sessionId", sessionId);
            return success(data);
        } catch (IllegalArgumentException e) {
            return AjaxResult.error(400, e.getMessage());
        } catch (ServiceException e) {
            throw e; // 403/500 走全局处理器原样回传
        } catch (Exception e) {
            log.error("ASR recognize error", e);
            return AjaxResult.error(500, "语音识别失败，请重试或改用文字");
        } finally {
            if (!externalCalled) {
                reservation.release();
            }
            // ⑤ 无论成败，强制双清理临时对象与本地临时文件
            asrTempObjectService.cleanup(handle);
        }
    }
}
