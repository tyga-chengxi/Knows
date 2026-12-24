package com.ruoyi.knows.controller;

import com.ruoyi.common.annotation.Log;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.enums.BusinessType;
import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.knows.common.KnowsMailSender;
import com.ruoyi.knows.domain.KnowsNotifySetting;
import com.ruoyi.knows.service.IKnowsNotifyService;
import com.ruoyi.knows.service.IKnowsUserMemoryService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

/**
 * 消息通知 Controller（用户自助开关 + 发信记录 + 长期记忆查看）
 *
 * 权限点挂在「投递日志」菜单下，入口在「个人中心 → 消息通知」。
 * 归属：全部按当前登录用户读写，不接受 userId 入参（防越权改他人通知设置）。
 *
 * @author ruoyi
 */
@RestController
@RequestMapping("/knows/notify")
public class KnowsNotifyController extends BaseController {

    private final IKnowsNotifyService notifyService;
    private final IKnowsUserMemoryService memoryService;
    private final KnowsMailSender mailSender;

    public KnowsNotifyController(IKnowsNotifyService notifyService,
                                 IKnowsUserMemoryService memoryService,
                                 KnowsMailSender mailSender) {
        this.notifyService = notifyService;
        this.memoryService = memoryService;
        this.mailSender = mailSender;
    }

    /** 我的通知设置（未设置过时返回默认值：全部关闭） */
    @PreAuthorize("@ss.hasPermi('knows:notify:query')")
    @GetMapping("/setting")
    public AjaxResult getSetting() {
        Long userId = SecurityUtils.getUserId();
        KnowsNotifySetting setting = notifyService.getSetting(userId);
        Map<String, Object> data = new HashMap<>();
        data.put("setting", setting);
        // 一并返回实际收件邮箱与通道状态，前端可直接提示"未填邮箱/通道未配置"
        data.put("resolvedEmail", notifyService.resolveEmail(setting));
        data.put("mailConfigured", mailSender.isConfigured());
        return success(data);
    }

    /** 保存通知设置（开启时后端会校验收件邮箱是否可用） */
    @Log(title = "消息通知", businessType = BusinessType.UPDATE)
    @PreAuthorize("@ss.hasPermi('knows:notify:edit')")
    @PutMapping("/setting")
    public AjaxResult saveSetting(@RequestBody KnowsNotifySetting setting) {
        notifyService.saveSetting(setting);
        return success();
    }

    /** 立即试发一封测试邮件（验证 SMTP 通道是否通） */
    @Log(title = "消息通知", businessType = BusinessType.OTHER)
    @PreAuthorize("@ss.hasPermi('knows:notify:edit')")
    @PostMapping("/test")
    public AjaxResult sendTest() {
        notifyService.sendTestMail(SecurityUtils.getUserId());
        return success("测试邮件已发送，请查收（含垃圾箱）");
    }

    /** 我的发送记录（提醒 + 周报） */
    @PreAuthorize("@ss.hasPermi('knows:notify:query')")
    @GetMapping("/logs")
    public AjaxResult logs(@RequestParam(defaultValue = "20") Integer limit) {
        return success(notifyService.recentLogs(SecurityUtils.getUserId(), limit));
    }

    /** 我的长期记忆（薄弱点/技能画像）——用于展示"系统记住了什么" */
    @PreAuthorize("@ss.hasPermi('knows:notify:query')")
    @GetMapping("/memories")
    public AjaxResult memories(@RequestParam(defaultValue = "50") Integer limit) {
        return success(memoryService.listMine(SecurityUtils.getUserId(), limit));
    }
}
