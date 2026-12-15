package com.ruoyi.web.controller.system;

import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import com.ruoyi.common.constant.Constants;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.core.domain.entity.SysMenu;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.core.domain.model.LoginBody;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.common.core.text.Convert;
import com.ruoyi.common.enums.UserStatus;
import com.ruoyi.common.utils.DateUtils;
import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.common.utils.StringUtils;
import com.ruoyi.common.utils.ip.IpUtils;
import com.ruoyi.framework.web.service.SysLoginService;
import com.ruoyi.framework.web.service.SysPermissionService;
import com.ruoyi.framework.web.service.TokenService;
import com.ruoyi.system.service.ISysConfigService;
import com.ruoyi.system.service.ISysMenuService;
import com.ruoyi.system.service.ISysUserService;
import com.ruoyi.tianwen.config.TianwenAiProperties;
import com.ruoyi.web.controller.tianwen.TianwenH5Controller;

/**
 * 若依管理后台登录验证控制器（已收口为 Google SSO 白名单登录）。
 * 
 * @author ruoyi
 */
@RestController
public class SysLoginController
{
    private static final String FORBIDDEN_MSG = "当前账号暂无访问权限";

    @Autowired
    private SysLoginService loginService;

    @Autowired
    private ISysMenuService menuService;

    @Autowired
    private SysPermissionService permissionService;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private ISysConfigService configService;

    @Autowired
    private ISysUserService userService;

    @Autowired
    private TianwenAiProperties tianwenAiProperties;

    /**
     * 停用传统账号密码登录接口，统一引导至 Google SSO 白名单登录。
     *
     * @param loginBody 登录请求体
     * @return 410 Gone 提示响应
     */
    @PostMapping("/login")
    public ResponseEntity<AjaxResult> login(@RequestBody(required = false) LoginBody loginBody)
    {
        return ResponseEntity.status(HttpStatus.GONE)
                .body(AjaxResult.error(HttpStatus.GONE.value(), "已停用账号密码登录，请使用 Google 账号登录"));
    }

    /**
     * 校验 {@code auth.kitspry.com} 下发的短期 {@code sso_token} 及管理员邮箱白名单，签发若依后台 JWT。
     *
     * @param body 包含 {@code ssoToken}（或 {@code sso_token}）的请求体
     * @param request HTTP 请求对象
     * @return 校验通过返回 200 及 JWT，断言无效返回 401，非白名单账号返回 403
     */
    @PostMapping("/auth/sso-login")
    public ResponseEntity<AjaxResult> ssoLogin(
            @RequestBody(required = false) Map<String, Object> body, HttpServletRequest request)
    {
        String ssoToken = "";
        if (body != null)
        {
            Object raw = body.get("ssoToken");
            if (raw == null)
            {
                raw = body.get("sso_token");
            }
            ssoToken = raw == null ? "" : String.valueOf(raw).trim();
        }
        String expectedOrigin = resolveExpectedOrigin(request);
        TianwenH5Controller.SsoClaims claims = TianwenH5Controller.verifyKitsprySsoToken(
                ssoToken,
                tianwenAiProperties == null ? "" : tianwenAiProperties.resolvedSsoSharedSecret(),
                expectedOrigin);
        if (claims == null)
        {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(AjaxResult.error(HttpStatus.UNAUTHORIZED.value(), "Google 登录凭证无效或已过期"));
        }
        if (tianwenAiProperties == null || !tianwenAiProperties.isAdminEmailAllowed(claims.email))
        {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(AjaxResult.error(HttpStatus.FORBIDDEN.value(), FORBIDDEN_MSG));
        }
        SysUser user = userService.selectUserByUserName(claims.email);
        if (user == null)
        {
            user = userService.selectUserByUserName("admin");
        }
        if (user == null
                || UserStatus.DELETED.getCode().equals(user.getDelFlag())
                || UserStatus.DISABLE.getCode().equals(user.getStatus()))
        {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(AjaxResult.error(HttpStatus.FORBIDDEN.value(), FORBIDDEN_MSG));
        }
        LoginUser loginUser = new LoginUser(
                user.getUserId(), user.getDeptId(), user, permissionService.getMenuPermission(user));
        try
        {
            userService.updateLoginInfo(user.getUserId(), IpUtils.getIpAddr(), DateUtils.getNowDate());
        }
        catch (Exception ignored)
        {
            // 测试或无请求上下文环境下忽略登录审计写入
        }
        String token = tokenService.createToken(loginUser);
        AjaxResult ajax = AjaxResult.success();
        ajax.put(Constants.TOKEN, token);
        ajax.put("email", claims.email);
        return ResponseEntity.ok(ajax);
    }

    /**
     * 解析若依后台 SSO 期望源站，优先使用固定配置源站，并仅在直连对端受信任且主机命中允许白名单时采信代理头与 {@code Origin}。
     *
     * @param request HTTP 请求对象
     * @return 受信任的期望源站地址
     */
    private String resolveExpectedOrigin(HttpServletRequest request)
    {
        String configured = tianwenAiProperties == null ? "" : tianwenAiProperties.resolvedAdminPublicOrigin();
        if (!configured.isEmpty())
        {
            return configured;
        }
        if (request == null)
        {
            return "https://admin.kitspry.com";
        }
        boolean trustedProxy = IpUtils.isTrustedProxy(request.getRemoteAddr());
        if (trustedProxy)
        {
            String originHeader = request.getHeader("Origin");
            String safeOrigin = parseAllowedOrigin(originHeader);
            if (!safeOrigin.isEmpty())
            {
                return safeOrigin;
            }
        }
        String host = null;
        if (trustedProxy)
        {
            host = request.getHeader("X-Forwarded-Host");
            if (host != null && host.contains(","))
            {
                host = host.split(",")[0].trim();
            }
        }
        if (host == null || host.isBlank())
        {
            host = request.getHeader("Host");
            if (host != null && host.contains(","))
            {
                host = host.split(",")[0].trim();
            }
        }
        if (host != null && !host.isBlank())
        {
            host = host.trim();
            if (tianwenAiProperties == null || tianwenAiProperties.isAllowedHost(host))
            {
                if (host.startsWith("127.0.0.1") || host.startsWith("localhost"))
                {
                    return "http://" + host;
                }
                String proto = null;
                if (trustedProxy)
                {
                    proto = request.getHeader("X-Forwarded-Proto");
                    if (proto != null && proto.contains(","))
                    {
                        proto = proto.split(",")[0].trim();
                    }
                }
                String safeProto = "http".equalsIgnoreCase(proto) ? "http" : "https";
                return safeProto + "://" + host;
            }
        }
        return "https://admin.kitspry.com";
    }

    private String parseAllowedOrigin(String rawOrigin)
    {
        if (rawOrigin == null || rawOrigin.isBlank())
        {
            return "";
        }
        String trimmed = rawOrigin.trim().replaceAll("/+$", "");
        try
        {
            java.net.URI uri = java.net.URI.create(trimmed);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null)
            {
                return "";
            }
            if (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme))
            {
                return "";
            }
            if (uri.getRawUserInfo() != null)
            {
                return "";
            }
            int port = uri.getPort();
            String hostWithPort = port > 0 ? (host + ":" + port) : host;
            if (tianwenAiProperties != null && !tianwenAiProperties.isAllowedHost(hostWithPort))
            {
                return "";
            }
            return scheme.toLowerCase(java.util.Locale.ROOT) + "://" + hostWithPort.toLowerCase(java.util.Locale.ROOT);
        }
        catch (Exception ignored)
        {
            return "";
        }
    }

    /**
     * 获取用户信息
     * 
     * @return 用户信息
     */
    @GetMapping("getInfo")
    public AjaxResult getInfo()
    {
        LoginUser loginUser = SecurityUtils.getLoginUser();
        SysUser user = loginUser.getUser();
        // 角色集合
        Set<String> roles = permissionService.getRolePermission(user);
        // 权限集合
        Set<String> permissions = permissionService.getMenuPermission(user);
        if (!loginUser.getPermissions().equals(permissions))
        {
            loginUser.setPermissions(permissions);
            tokenService.refreshToken(loginUser);
        }
        AjaxResult ajax = AjaxResult.success();
        ajax.put("user", user);
        ajax.put("roles", roles);
        ajax.put("permissions", permissions);
        ajax.put("pwdChrtype", getSysAccountChrtype());
        ajax.put("isDefaultModifyPwd", initPasswordIsModify(user.getPwdUpdateDate()));
        ajax.put("isPasswordExpired", passwordIsExpiration(user.getPwdUpdateDate()));
        return ajax;
    }

    /**
     * 获取路由信息
     * 
     * @return 路由信息
     */
    @GetMapping("getRouters")
    public AjaxResult getRouters()
    {
        Long userId = SecurityUtils.getUserId();
        List<SysMenu> menus = menuService.selectMenuTreeByUserId(userId);
        return AjaxResult.success(menuService.buildMenus(menus));
    }

    // 获取用户密码自定义配置规则
    public String getSysAccountChrtype()
    {
        return Convert.toStr(configService.selectConfigByKey("sys.account.chrtype"), "0");
    }

    // 检查初始密码是否提醒修改
    public boolean initPasswordIsModify(Date pwdUpdateDate)
    {
        Integer initPasswordModify = Convert.toInt(configService.selectConfigByKey("sys.account.initPasswordModify"));
        return initPasswordModify != null && initPasswordModify == 1 && pwdUpdateDate == null;
    }

    // 检查密码是否过期
    public boolean passwordIsExpiration(Date pwdUpdateDate)
    {
        Integer passwordValidateDays = Convert.toInt(configService.selectConfigByKey("sys.account.passwordValidateDays"));
        if (passwordValidateDays != null && passwordValidateDays > 0)
        {
            if (StringUtils.isNull(pwdUpdateDate))
            {
                // 如果从未修改过初始密码，直接提醒过期
                return true;
            }
            Date nowDate = DateUtils.getNowDate();
            return DateUtils.differentDaysByMillisecond(nowDate, pwdUpdateDate) > passwordValidateDays;
        }
        return false;
    }
}
