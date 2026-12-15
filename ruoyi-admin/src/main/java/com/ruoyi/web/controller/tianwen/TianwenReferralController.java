package com.ruoyi.web.controller.tianwen;

import com.ruoyi.common.annotation.Anonymous;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.tianwen.service.impl.TianwenReferralService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

/**
 * 天问体育 U 钱包邀请返佣裂变接口。
 */
@Anonymous
@RestController
@RequestMapping("/api/h5/referral")
public class TianwenReferralController {

    @Autowired
    private TianwenReferralService referralService;

    /**
     * 获取当前登录用户的邀请码、推广链接、返佣统计、返佣明细与受邀好友列表。
     */
    @GetMapping("/summary")
    public Map<String, Object> summary(HttpServletRequest request) {
        return referralService.getSummary(readToken(request));
    }

    /**
     * 绑定邀请码（支持登录后自动绑定 URL/Mini App 捕获的邀请码，或手动输入绑定）。
     */
    @PostMapping("/bind")
    public Map<String, Object> bind(
            @RequestBody(required = false) Map<String, Object> body,
            HttpServletRequest request) {
        if (body == null) {
            throw new ServiceException("请求参数不能为空", 400);
        }
        String inviteCode = body.get("inviteCode") == null ? "" : String.valueOf(body.get("inviteCode")).trim();
        String source = body.get("source") == null ? "h5" : String.valueOf(body.get("source")).trim();
        return referralService.bindByToken(readToken(request), inviteCode, source);
    }

    private String readToken(HttpServletRequest request) {
        String token = request.getHeader("X-Tianwen-Token");
        if (token != null && !token.trim().isEmpty()) {
            return token.trim();
        }
        String authorization = request.getHeader("Authorization");
        if (authorization == null || authorization.trim().isEmpty()) {
            return "";
        }
        authorization = authorization.trim();
        if (authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return authorization.substring(7).trim();
        }
        return authorization;
    }
}
