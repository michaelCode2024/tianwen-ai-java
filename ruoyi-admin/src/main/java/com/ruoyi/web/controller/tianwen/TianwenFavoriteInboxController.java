package com.ruoyi.web.controller.tianwen;

import com.ruoyi.common.annotation.Anonymous;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.tianwen.service.impl.TianwenFavoriteInboxService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

/**
 * 天问体育云端收藏同步与站内消息中心接口。
 */
@Anonymous
@RestController
@RequestMapping("/api/h5")
public class TianwenFavoriteInboxController {

    @Autowired
    private TianwenFavoriteInboxService favoriteInboxService;

    @GetMapping("/favorites")
    public Map<String, Object> listFavorites(HttpServletRequest request) {
        return favoriteInboxService.listFavorites(readToken(request));
    }

    @PostMapping("/favorites/toggle")
    public Map<String, Object> toggleFavorite(
            @RequestBody(required = false) Map<String, Object> body,
            HttpServletRequest request) {
        if (body == null) {
            throw new ServiceException("请求参数不能为空", 400);
        }
        String recId = body.get("recommendationId") == null ? "" : String.valueOf(body.get("recommendationId")).trim();
        return favoriteInboxService.toggleFavorite(readToken(request), recId);
    }

    @SuppressWarnings("unchecked")
    @PostMapping("/favorites/sync")
    public Map<String, Object> syncFavorites(
            @RequestBody(required = false) Map<String, Object> body,
            HttpServletRequest request) {
        List<String> ids = new ArrayList<>();
        if (body != null && body.get("ids") instanceof Collection<?>) {
            for (Object item : (Collection<?>) body.get("ids")) {
                if (item != null) {
                    ids.add(String.valueOf(item));
                }
            }
        }
        return favoriteInboxService.syncFavorites(readToken(request), ids);
    }

    @PostMapping("/favorites/clear")
    public Map<String, Object> clearFavorites(HttpServletRequest request) {
        return favoriteInboxService.clearFavorites(readToken(request));
    }

    @GetMapping("/messages")
    public Map<String, Object> listMessages(
            @RequestParam(value = "type", required = false, defaultValue = "all") String type,
            HttpServletRequest request) {
        return favoriteInboxService.listMessages(readToken(request), type);
    }

    @PostMapping("/messages/read")
    public Map<String, Object> markRead(
            @RequestBody(required = false) Map<String, Object> body,
            HttpServletRequest request) {
        Long messageId = null;
        if (body != null && body.get("id") != null) {
            try {
                messageId = Long.parseLong(String.valueOf(body.get("id")));
            } catch (NumberFormatException ignored) {
            }
        }
        return favoriteInboxService.markRead(readToken(request), messageId);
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
