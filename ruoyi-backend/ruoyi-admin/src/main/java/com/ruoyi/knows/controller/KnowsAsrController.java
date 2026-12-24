package com.ruoyi.knows.controller;

import cn.hutool.core.util.IdUtil;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.knows.common.QuotaRateLimiter;
import com.ruoyi.knows.service.DashScopeAsrService;
import com.ruoyi.knows.utils.AudioValidator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 一句话语音识别 Controller（dashscope-sdk-java 文件级直调）
 *
 * 链路（架构定稿）：判空 → 配额校验 → 落临时文件 → WAV头校验 →
 * Recognition.call(File) → finally 强制删临时文件 → 返回 { text, sessionId }
 *
 * 错误码：400 格式不符/超5MB/超60s；403 配额超限；500 ASR失败（前端降级文字）
 *
 * @author ruoyi
 */
@RestController
@RequestMapping("/knows/asr")
public class KnowsAsrController extends BaseController {

    private static final Logger log = LoggerFactory.getLogger(KnowsAsrController.class);

    /** 临时音频目录名（系统临时目录下） */
    private static final String ASR_TMP_DIR = "knows-asr";

    private final DashScopeAsrService asrService;
    private final QuotaRateLimiter quotaRateLimiter;

    public KnowsAsrController(DashScopeAsrService asrService, QuotaRateLimiter quotaRateLimiter) {
        this.asrService = asrService;
        this.quotaRateLimiter = quotaRateLimiter;
    }

    /**
     * 语音识别：multipart 上传 WAV，识别后回填前端输入框。
     * 成功：{ code:200, text:"识别文本", sessionId:"..." }
     */
    @PreAuthorize("@ss.hasPermi('knows:asr:recognize')")
    @PostMapping("/recognize")
    public AjaxResult recognize(@RequestParam("file") MultipartFile file,
                                @RequestParam(value = "sessionId", required = false) String sessionId) {
        // ① 判空
        if (file == null || file.isEmpty()) {
            return AjaxResult.error(400, "音频文件为空，请重新录音");
        }

        // ② 配额校验（ASR apiType=0；roleId 定额度、userId 定计数，防同角色用户互相挤占）
        quotaRateLimiter.check(currentUserRoleId(), SecurityUtils.getUserId(), QuotaRateLimiter.API_TYPE_ASR);

        // ③ 落临时文件（UUID.wav，无连符；用完必删）
        File tmpFile = null;
        try {
            tmpFile = writeTempFile(file);
            // ④ WAV 头校验
            AudioValidator.ValidationResult vr;
            try (InputStream in = file.getInputStream()) {
                vr = AudioValidator.validate(file.getSize(), in);
            }
            if (!vr.isValid) {
                return AjaxResult.error(400, vr.errorMsg);
            }

            // ⑤ 识别
            String text = asrService.recognize(tmpFile, sessionId);

            Map<String, Object> data = new HashMap<>();
            data.put("text", text);
            data.put("sessionId", sessionId);
            return success(data);
        } catch (ServiceException e) {
            throw e; // 403/500 走全局处理器原样回传
        } catch (Exception e) {
            log.error("ASR recognize error", e);
            return AjaxResult.error(500, "语音识别失败，请重试或改用文字");
        } finally {
            // ⑥ 无论成败，强制删除临时文件（音频临时落地用完必删）
            deleteTempFile(tmpFile);
        }
    }

    /** 写临时音频文件，返回 File（UUID.wav 无连符） */
    private File writeTempFile(MultipartFile file) throws IOException {
        File dir = new File(System.getProperty("java.io.tmpdir"), ASR_TMP_DIR);
        if (!dir.exists() && !dir.mkdirs()) {
            throw new ServiceException("临时目录创建失败");
        }
        File tmp = new File(dir, IdUtil.fastSimpleUUID() + ".wav");
        try (InputStream in = file.getInputStream(); OutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
        }
        return tmp;
    }

    /** 删除临时音频文件（识别后无论成败） */
    private void deleteTempFile(File file) {
        if (file != null && file.exists()) {
            boolean deleted = file.delete();
            if (!deleted) {
                log.warn("临时音频文件删除失败，待清理任务兜底: {}", file.getAbsolutePath());
            }
        }
    }

    /** 当前登录用户主系统角色ID（配额绑定系统角色；无角色视为不受限返回null） */
    private Long currentUserRoleId() {
        List<com.ruoyi.common.core.domain.entity.SysRole> roles =
                SecurityUtils.getLoginUser().getUser().getRoles();
        if (roles == null || roles.isEmpty()) {
            return null;
        }
        return roles.get(0).getRoleId();
    }
}
