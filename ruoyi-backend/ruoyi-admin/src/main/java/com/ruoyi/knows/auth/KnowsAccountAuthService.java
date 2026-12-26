package com.ruoyi.knows.auth;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.ruoyi.common.core.domain.entity.SysRole;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.knows.contract.KnowsBizException;
import com.ruoyi.knows.contract.KnowsErrorCode;
import com.ruoyi.knows.domain.KnowsAccount;
import com.ruoyi.knows.domain.KnowsAuthSession;
import com.ruoyi.knows.domain.KnowsExternalIdentity;
import com.ruoyi.knows.mapper.KnowsAccountMapper;
import com.ruoyi.knows.mapper.KnowsExternalIdentityMapper;
import com.ruoyi.system.domain.SysUserRole;
import com.ruoyi.system.mapper.SysUserMapper;
import com.ruoyi.system.mapper.SysUserRoleMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.UUID;

/**
 * M3 多端统一账号认证服务：手机号验证码登录/注册、密码登录、微信外部身份绑定与换绑。
 *
 * <p>默认新注册 C 端用户授予 role 5（普通求职用户，受既定配额管控）；
 * 请求 {@code client_type=admin} 仅允许 role 1 / role 3 签发，防止 C 端用户越权获取管理端受众。</p>
 */
@Service
public class KnowsAccountAuthService {

    private static final long DEFAULT_C_ROLE_ID = 5L;

    private final KnowsAccountMapper accountMapper;
    private final KnowsExternalIdentityMapper externalMapper;
    private final SysUserMapper userMapper;
    private final SysUserRoleMapper userRoleMapper;
    private final SmsCodeService smsCodeService;
    private final WeChatAuthPort weChatAuthPort;
    private final KnowsAuthSessionService sessionService;
    private final BCryptPasswordEncoder passwordEncoder;

    public KnowsAccountAuthService(KnowsAccountMapper accountMapper,
                                   KnowsExternalIdentityMapper externalMapper,
                                   SysUserMapper userMapper,
                                   SysUserRoleMapper userRoleMapper,
                                   SmsCodeService smsCodeService,
                                   WeChatAuthPort weChatAuthPort,
                                   KnowsAuthSessionService sessionService,
                                   BCryptPasswordEncoder passwordEncoder) {
        this.accountMapper = accountMapper;
        this.externalMapper = externalMapper;
        this.userMapper = userMapper;
        this.userRoleMapper = userRoleMapper;
        this.smsCodeService = smsCodeService;
        this.weChatAuthPort = weChatAuthPort;
        this.sessionService = sessionService;
        this.passwordEncoder = passwordEncoder;
    }

    /** 手机号 + 短信验证码登录（首次自动建号并分配 role 5） */
    @Transactional(rollbackFor = Exception.class)
    public KnowsAuthSessionService.IssuedSession loginByPhoneCode(
            String rawPhone, String code, String clientType, String deviceId, String ip, String ua) {
        String phone = KnowsJwtService.normalizeAndValidatePhone(rawPhone);
        smsCodeService.verifyAndConsume(phone, "login", code);

        KnowsAccount account = findOrCreateByPhone(phone);
        SysUser user = requireActiveUser(account.getUserId());
        String normalizedClient = KnowsJwtService.normalizeClientType(clientType);
        enforceAdminClientPolicy(user, normalizedClient);
        return sessionService.issueSession(user.getUserId(), normalizedClient, deviceId, ip, ua);
    }

    /** 手机号或用户名 + 密码登录 */
    public KnowsAuthSessionService.IssuedSession loginByPassword(
            String identifier, String rawPassword, String clientType, String deviceId, String ip, String ua) {
        if (identifier == null || identifier.isBlank() || rawPassword == null || rawPassword.isBlank()) {
            throw new KnowsBizException(KnowsErrorCode.VALIDATION_FAILED, "账号和密码不能为空");
        }
        String trimmed = identifier.trim();
        SysUser user = null;
        KnowsAccount account = accountMapper.selectOne(new LambdaQueryWrapper<KnowsAccount>()
                .eq(KnowsAccount::getPhone, trimmed)
                .last("LIMIT 1"));
        if (account != null) {
            user = userMapper.selectUserById(account.getUserId());
        }
        if (user == null) {
            user = userMapper.selectUserByUserName(trimmed);
        }
        if (user == null || !"0".equals(user.getStatus()) || "2".equals(user.getDelFlag())) {
            throw new KnowsBizException(KnowsErrorCode.AUTH_REQUIRED, "账号不存在或已停用");
        }
        if (user.getPassword() == null || !passwordEncoder.matches(rawPassword, user.getPassword())) {
            throw new KnowsBizException(KnowsErrorCode.AUTH_REQUIRED, "账号或密码错误");
        }
        String normalizedClient = KnowsJwtService.normalizeClientType(clientType);
        enforceAdminClientPolicy(user, normalizedClient);
        return sessionService.issueSession(user.getUserId(), normalizedClient, deviceId, ip, ua);
    }

    /** 微信小程序登录：服务端 code 换取 openid/unionid；未绑定时须经服务端 phoneCode 换取手机号绑定 */
    @Transactional(rollbackFor = Exception.class)
    public WeChatLoginResult loginByWeChatCode(
            String code, String phoneCode, String deviceId, String ip, String ua) {
        WeChatAuthPort.WeChatSession wx = weChatAuthPort.code2Session(code);
        KnowsExternalIdentity existing = externalMapper.selectOne(new LambdaQueryWrapper<KnowsExternalIdentity>()
                .eq(KnowsExternalIdentity::getProvider, KnowsExternalIdentity.PROVIDER_WECHAT_MP)
                .eq(KnowsExternalIdentity::getAppId, wx.appId())
                .eq(KnowsExternalIdentity::getSubject, wx.openid())
                .eq(KnowsExternalIdentity::getStatus, "0")
                .last("LIMIT 1"));

        if (existing != null) {
            SysUser user = requireActiveUser(existing.getUserId());
            KnowsAuthSessionService.IssuedSession session = sessionService.issueSession(
                    user.getUserId(), KnowsAuthSession.CLIENT_MINI_PROGRAM, deviceId, ip, ua);
            return WeChatLoginResult.authenticated(session);
        }

        if (phoneCode == null || phoneCode.isBlank()) {
            return WeChatLoginResult.bindRequired(wx.openid());
        }
        String verifiedPhone = KnowsJwtService.normalizeAndValidatePhone(weChatAuthPort.exchangePhoneNumber(phoneCode));
        KnowsAccount account = findOrCreateByPhone(verifiedPhone);
        bindExternalIdentity(account.getUserId(), wx);
        KnowsAuthSessionService.IssuedSession session = sessionService.issueSession(
                account.getUserId(), KnowsAuthSession.CLIENT_MINI_PROGRAM, deviceId, ip, ua);
        return WeChatLoginResult.authenticated(session);
    }

    /** 绑定或换绑手机号（须先通过短信验证码核验） */
    @Transactional(rollbackFor = Exception.class)
    public String bindPhone(Long userId, String rawPhone, String smsCode, String scene) {
        if (userId == null || userId <= 0) {
            throw new KnowsBizException(KnowsErrorCode.AUTH_REQUIRED);
        }
        String phone = KnowsJwtService.normalizeAndValidatePhone(rawPhone);
        String effectiveScene = "rebind".equalsIgnoreCase(scene) ? "rebind" : "bind";
        smsCodeService.verifyAndConsume(phone, effectiveScene, smsCode);

        KnowsAccount occupied = accountMapper.selectOne(new LambdaQueryWrapper<KnowsAccount>()
                .eq(KnowsAccount::getPhone, phone)
                .last("LIMIT 1"));
        if (occupied != null && !userId.equals(occupied.getUserId())) {
            throw new KnowsBizException(KnowsErrorCode.AUTH_PHONE_CONFLICT);
        }

        KnowsAccount own = accountMapper.selectOne(new LambdaQueryWrapper<KnowsAccount>()
                .eq(KnowsAccount::getUserId, userId)
                .last("LIMIT 1"));
        Date now = new Date();
        if (own == null) {
            KnowsAccount acc = new KnowsAccount();
            acc.setUserId(userId);
            acc.setPhone(phone);
            acc.setPhoneVerifiedAt(now);
            acc.setTokenVersion(1);
            acc.setStatus("0");
            accountMapper.insert(acc);
        } else {
            own.setPhone(phone);
            own.setPhoneVerifiedAt(now);
            accountMapper.updateById(own);
        }
        SysUser userUpdate = new SysUser();
        userUpdate.setUserId(userId);
        userUpdate.setPhonenumber(phone);
        userMapper.updateUser(userUpdate);
        return KnowsJwtService.maskPhone(phone);
    }

    /** 绑定外部身份（唯一约束防重复绑定到其他账号） */
    public void bindExternalIdentity(Long userId, WeChatAuthPort.WeChatSession wx) {
        KnowsExternalIdentity conflict = externalMapper.selectOne(new LambdaQueryWrapper<KnowsExternalIdentity>()
                .eq(KnowsExternalIdentity::getProvider, KnowsExternalIdentity.PROVIDER_WECHAT_MP)
                .eq(KnowsExternalIdentity::getAppId, wx.appId())
                .eq(KnowsExternalIdentity::getSubject, wx.openid())
                .eq(KnowsExternalIdentity::getStatus, "0")
                .last("LIMIT 1"));
        if (conflict != null) {
            if (!userId.equals(conflict.getUserId())) {
                throw new KnowsBizException(KnowsErrorCode.AUTH_EXTERNAL_BOUND);
            }
            return;
        }
        KnowsExternalIdentity identity = new KnowsExternalIdentity();
        identity.setUserId(userId);
        identity.setProvider(KnowsExternalIdentity.PROVIDER_WECHAT_MP);
        identity.setAppId(wx.appId());
        identity.setSubject(wx.openid());
        identity.setUnionid(wx.unionid());
        identity.setBoundAt(new Date());
        identity.setStatus("0");
        try {
            externalMapper.insert(identity);
        } catch (DuplicateKeyException e) {
            throw new KnowsBizException(KnowsErrorCode.AUTH_EXTERNAL_BOUND);
        }
    }

    private KnowsAccount findOrCreateByPhone(String phone) {
        KnowsAccount existing = accountMapper.selectOne(new LambdaQueryWrapper<KnowsAccount>()
                .eq(KnowsAccount::getPhone, phone)
                .last("LIMIT 1"));
        if (existing != null) {
            return existing;
        }
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 6);
        SysUser user = new SysUser();
        user.setDeptId(105L);
        user.setUserName("u_" + phone.substring(phone.length() - 4) + "_" + suffix);
        user.setNickName("用户" + phone.substring(phone.length() - 4));
        user.setPhonenumber(phone);
        user.setPassword(passwordEncoder.encode(UUID.randomUUID().toString()));
        user.setStatus("0");
        user.setSex("0");
        user.setCreateBy("m3_phone_auth");
        userMapper.insertUser(user);

        SysUserRole role = new SysUserRole();
        role.setUserId(user.getUserId());
        role.setRoleId(DEFAULT_C_ROLE_ID);
        userRoleMapper.batchUserRole(Collections.singletonList(role));

        KnowsAccount created = new KnowsAccount();
        created.setUserId(user.getUserId());
        created.setPhone(phone);
        created.setPhoneVerifiedAt(new Date());
        created.setTokenVersion(1);
        created.setStatus("0");
        accountMapper.insert(created);
        return created;
    }

    private SysUser requireActiveUser(Long userId) {
        SysUser user = userMapper.selectUserById(userId);
        if (user == null || !"0".equals(user.getStatus()) || "2".equals(user.getDelFlag())) {
            throw new KnowsBizException(KnowsErrorCode.AUTH_REQUIRED, "账号不存在或已停用");
        }
        return user;
    }

    private static void enforceAdminClientPolicy(SysUser user, String clientType) {
        if (!KnowsAuthSession.CLIENT_ADMIN.equals(clientType)) {
            return;
        }
        if (user.isAdmin()) {
            return;
        }
        List<SysRole> roles = user.getRoles();
        boolean allowed = roles != null && roles.stream()
                .anyMatch(r -> r != null && r.getRoleId() != null && (r.getRoleId() == 1L || r.getRoleId() == 3L));
        if (!allowed) {
            throw new KnowsBizException(KnowsErrorCode.AUTH_AUDIENCE_MISMATCH, "当前账号无管理端登录权限");
        }
    }

    public record WeChatLoginResult(
            boolean bindRequired,
            String pendingOpenId,
            KnowsAuthSessionService.IssuedSession session
    ) {
        public static WeChatLoginResult authenticated(KnowsAuthSessionService.IssuedSession session) {
            return new WeChatLoginResult(false, null, session);
        }

        public static WeChatLoginResult bindRequired(String openid) {
            return new WeChatLoginResult(true, openid, null);
        }
    }
}
