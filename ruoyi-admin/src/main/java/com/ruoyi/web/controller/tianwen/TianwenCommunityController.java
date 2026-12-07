package com.ruoyi.web.controller.tianwen;

import com.ruoyi.common.annotation.Anonymous;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.tianwen.domain.TianwenH5User;
import com.ruoyi.tianwen.service.ITianwenUserService;
import com.ruoyi.tianwen.service.impl.TianwenAdminSessionHelper;
import com.ruoyi.tianwen.service.impl.TianwenAdminSessionHelper.AdminSession;
import com.ruoyi.tianwen.service.impl.TianwenAuditLogService;
import com.ruoyi.tianwen.service.impl.TianwenCommunityService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 天问体育观赛圈动态、赛事阵营投票、讨论区及分析后台审核接口控制器。
 */
@Anonymous
@RestController
@RequestMapping("/api/h5")
public class TianwenCommunityController {

    private final ITianwenUserService userService;
    private final TianwenCommunityService communityService;
    private final TianwenAdminSessionHelper adminSessionHelper;
    @Autowired(required = false)
    private TianwenAuditLogService auditLogService;

    /**
     * 构造观赛圈控制器。
     *
     * @param userService H5 用户认证服务
     * @param communityService 观赛圈核心业务服务
     * @param adminSessionHelper 分析后台管理员会话校验助手
     */
    public TianwenCommunityController(
            ITianwenUserService userService,
            TianwenCommunityService communityService,
            TianwenAdminSessionHelper adminSessionHelper) {
        this.userService = userService;
        this.communityService = communityService;
        this.adminSessionHelper = adminSessionHelper;
    }

    /**
     * 分页获取观赛圈前台动态流。
     *
     * @param tab 页签筛选（all / official / hot）
     * @param matchId 可选赛事 ID 筛选
     * @param page 页码（从 1 开始）
     * @param pageSize 每页条数
     * @param request HTTP 请求对象
     * @return 动态列表与开关状态
     */
    @GetMapping("/community/posts")
    public Map<String, Object> posts(
            @RequestParam(defaultValue = "all") String tab,
            @RequestParam(required = false) String matchId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "15") int pageSize,
            HttpServletRequest request) {
        TianwenH5User user = resolveH5User(request);
        return communityService.getFeedPosts(tab, matchId, page, pageSize, user);
    }

    /**
     * 登录用户发布观赛圈动态。
     *
     * @param body 请求体（content、可选 matchId 与 recommendationId）
     * @param request HTTP 请求对象
     * @return 发布结果，未登录返回 HTTP 401
     */
    @PostMapping("/community/posts")
    public ResponseEntity<Map<String, Object>> createPost(
            @RequestBody(required = false) Map<String, Object> body, HttpServletRequest request) {
        TianwenH5User user = resolveH5User(request);
        if (user == null) {
            return unauthorized("请先登录后发帖");
        }
        return executeWithHttpStatus(() -> communityService.createPost(user, body));
    }

    /**
     * 切换观赛圈动态点赞状态。
     *
     * @param postId 动态主键 ID
     * @param request HTTP 请求对象
     * @return 最新点赞态与点赞数，未登录返回 HTTP 401
     */
    @PostMapping("/community/posts/{postId}/like")
    public ResponseEntity<Map<String, Object>> togglePostLike(
            @PathVariable Long postId, HttpServletRequest request) {
        TianwenH5User user = resolveH5User(request);
        if (user == null) {
            return unauthorized("请先登录后点赞");
        }
        return executeWithHttpStatus(() -> communityService.togglePostLike(user, postId));
    }

    /**
     * 分页获取动态评论列表。
     *
     * @param postId 动态主键 ID
     * @param page 页码
     * @param pageSize 每页条数
     * @param request HTTP 请求对象
     * @return 评论分页响应
     */
    @GetMapping("/community/posts/{postId}/comments")
    public ResponseEntity<Map<String, Object>> postComments(
            @PathVariable Long postId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "30") int pageSize,
            HttpServletRequest request) {
        TianwenH5User user = resolveH5User(request);
        return executeWithHttpStatus(
                () -> communityService.getPostComments(postId, page, pageSize, user));
    }

    /**
     * 登录用户对动态发表评论。
     *
     * @param postId 动态主键 ID
     * @param body 请求体（content 及可选 parentId）
     * @param request HTTP 请求对象
     * @return 新发布评论与最新评论总数，未登录返回 HTTP 401
     */
    @PostMapping("/community/posts/{postId}/comments")
    public ResponseEntity<Map<String, Object>> createPostComment(
            @PathVariable Long postId,
            @RequestBody(required = false) Map<String, Object> body,
            HttpServletRequest request) {
        TianwenH5User user = resolveH5User(request);
        if (user == null) {
            return unauthorized("请先登录后评论");
        }
        return executeWithHttpStatus(() -> communityService.createPostComment(user, postId, body));
    }

    /**
     * 切换评论点赞状态。
     *
     * @param commentId 评论主键 ID
     * @param request HTTP 请求对象
     * @return 最新点赞态与点赞数，未登录返回 HTTP 401
     */
    @PostMapping("/community/comments/{commentId}/like")
    public ResponseEntity<Map<String, Object>> toggleCommentLike(
            @PathVariable Long commentId, HttpServletRequest request) {
        TianwenH5User user = resolveH5User(request);
        if (user == null) {
            return unauthorized("请先登录后点赞");
        }
        return executeWithHttpStatus(() -> communityService.toggleCommentLike(user, commentId));
    }

    /**
     * 获取近期开赛/热门赛事选项，供发帖关联赛事卡片使用。
     *
     * @param limit 最大返回条数
     * @return 赛事简要选项列表
     */
    @GetMapping("/community/match-options")
    public Map<String, Object> matchOptions(@RequestParam(defaultValue = "20") int limit) {
        return communityService.getMatchOptions(limit);
    }

    /**
     * 获取赛事详情页阵营投票统计。
     *
     * @param matchId 赛事 ID
     * @param request HTTP 请求对象
     * @return 阵营票数、占比及当前用户投票态
     */
    @GetMapping("/matches/{matchId}/poll")
    public Map<String, Object> matchPoll(
            @PathVariable String matchId, HttpServletRequest request) {
        TianwenH5User user = resolveH5User(request);
        return communityService.getMatchPoll(matchId, user);
    }

    /**
     * 登录用户提交或变更单场赛事阵营投票。
     *
     * @param matchId 赛事 ID
     * @param body 请求体（choice: HOME / DRAW / AWAY）
     * @param request HTTP 请求对象
     * @return 最新阵营投票统计，未登录返回 HTTP 401
     */
    @PostMapping("/matches/{matchId}/poll")
    public ResponseEntity<Map<String, Object>> voteMatchPoll(
            @PathVariable String matchId,
            @RequestBody(required = false) Map<String, Object> body,
            HttpServletRequest request) {
        TianwenH5User user = resolveH5User(request);
        if (user == null) {
            return unauthorized("请先登录后参与投票");
        }
        String choice = body == null || body.get("choice") == null ? "" : String.valueOf(body.get("choice"));
        return executeWithHttpStatus(() -> communityService.voteMatchPoll(user, matchId, choice));
    }

    /**
     * 分页获取赛事详情页球友讨论区评论。
     *
     * @param matchId 赛事 ID
     * @param page 页码
     * @param pageSize 每页条数
     * @param request HTTP 请求对象
     * @return 赛事讨论分页列表
     */
    @GetMapping("/matches/{matchId}/comments")
    public Map<String, Object> matchComments(
            @PathVariable String matchId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "30") int pageSize,
            HttpServletRequest request) {
        TianwenH5User user = resolveH5User(request);
        return communityService.getMatchComments(matchId, page, pageSize, user);
    }

    /**
     * 登录用户在赛事详情讨论区发表评论。
     *
     * @param matchId 赛事 ID
     * @param body 请求体（content 及可选 parentId）
     * @param request HTTP 请求对象
     * @return 新发表评论与总讨论数，未登录返回 HTTP 401
     */
    @PostMapping("/matches/{matchId}/comments")
    public ResponseEntity<Map<String, Object>> createMatchComment(
            @PathVariable String matchId,
            @RequestBody(required = false) Map<String, Object> body,
            HttpServletRequest request) {
        TianwenH5User user = resolveH5User(request);
        if (user == null) {
            return unauthorized("请先登录后参与讨论");
        }
        return executeWithHttpStatus(() -> communityService.createMatchComment(user, matchId, body));
    }

    /**
     * 分析后台获取观赛圈统计概览（仅限白名单管理员 Google SSO 会话）。
     *
     * @param request HTTP 请求对象
     * @return 概览统计与开关配置
     */
    @GetMapping("/admin/community/overview")
    public ResponseEntity<Map<String, Object>> adminOverview(HttpServletRequest request) {
        ResponseEntity<Map<String, Object>> denied = guardAdmin(request);
        if (denied != null) {
            return denied;
        }
        return ResponseEntity.ok(communityService.getAdminOverview());
    }

    /**
     * 分析后台分页查询观赛圈动态列表（仅限白名单管理员 Google SSO 会话）。
     *
     * @param status 状态筛选
     * @param authorType 作者类型（all / real / official）
     * @param q 搜索关键词
     * @param page 页码
     * @param pageSize 每页条数
     * @param request HTTP 请求对象
     * @return 管理端动态分页列表
     */
    @GetMapping("/admin/community/posts")
    public ResponseEntity<Map<String, Object>> adminPosts(
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "all") String authorType,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize,
            HttpServletRequest request) {
        ResponseEntity<Map<String, Object>> denied = guardAdmin(request);
        if (denied != null) {
            return denied;
        }
        return ResponseEntity.ok(communityService.getAdminPosts(status, authorType, q, page, pageSize));
    }

    /**
     * 分析后台审核、隐藏、删除或置顶动态（仅限白名单管理员 Google SSO 会话）。
     *
     * @param id 动态主键 ID
     * @param body 请求体（action: APPROVE / HIDE / DELETE / PIN / UNPIN）
     * @param request HTTP 请求对象
     * @return 更新后的动态详情
     */
    @PostMapping("/admin/community/posts/{id}/moderate")
    public ResponseEntity<Map<String, Object>> adminModeratePost(
            @PathVariable Long id,
            @RequestBody(required = false) Map<String, Object> body,
            HttpServletRequest request) {
        ResponseEntity<Map<String, Object>> denied = guardAdmin(request);
        if (denied != null) {
            return denied;
        }
        String action = body == null || body.get("action") == null ? "" : String.valueOf(body.get("action"));
        ResponseEntity<Map<String, Object>> resp = executeWithHttpStatus(() -> communityService.moderatePost(id, action));
        if (resp.getStatusCode().is2xxSuccessful()) {
            recordCommunityAudit("COMMUNITY_POST_MODERATE", String.valueOf(id), request, Map.of("action", action));
        }
        return resp;
    }

    /**
     * 分析后台更新动态真实用户标记与作者徽章（仅限白名单管理员 Google SSO 会话）。
     *
     * @param id 动态主键 ID
     * @param body 请求体（可选 isRealUser、authorBadge）
     * @param request HTTP 请求对象
     * @return 更新后的动态详情
     */
    @PostMapping("/admin/community/posts/{id}/badge")
    public ResponseEntity<Map<String, Object>> adminUpdatePostBadge(
            @PathVariable Long id,
            @RequestBody(required = false) Map<String, Object> body,
            HttpServletRequest request) {
        ResponseEntity<Map<String, Object>> denied = guardAdmin(request);
        if (denied != null) {
            return denied;
        }
        Boolean isRealUser = body != null && body.get("isRealUser") instanceof Boolean b ? b : null;
        String authorBadge = body == null || body.get("authorBadge") == null
                ? ""
                : String.valueOf(body.get("authorBadge"));
        ResponseEntity<Map<String, Object>> resp = executeWithHttpStatus(() -> communityService.updatePostBadge(id, isRealUser, authorBadge));
        if (resp.getStatusCode().is2xxSuccessful()) {
            recordCommunityAudit("COMMUNITY_POST_BADGE", String.valueOf(id), request, Map.of("authorBadge", authorBadge));
        }
        return resp;
    }

    /**
     * 分析后台分页查询评论列表（仅限白名单管理员 Google SSO 会话）。
     *
     * @param status 状态筛选
     * @param q 搜索关键词
     * @param page 页码
     * @param pageSize 每页条数
     * @param request HTTP 请求对象
     * @return 管理端评论分页列表
     */
    @GetMapping("/admin/community/comments")
    public ResponseEntity<Map<String, Object>> adminComments(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize,
            HttpServletRequest request) {
        ResponseEntity<Map<String, Object>> denied = guardAdmin(request);
        if (denied != null) {
            return denied;
        }
        return ResponseEntity.ok(communityService.getAdminComments(status, q, page, pageSize));
    }

    /**
     * 分析后台审核、隐藏或删除评论（仅限白名单管理员 Google SSO 会话）。
     *
     * @param id 评论主键 ID
     * @param body 请求体（action: APPROVE / HIDE / DELETE）
     * @param request HTTP 请求对象
     * @return 更新后的评论详情
     */
    @PostMapping("/admin/community/comments/{id}/moderate")
    public ResponseEntity<Map<String, Object>> adminModerateComment(
            @PathVariable Long id,
            @RequestBody(required = false) Map<String, Object> body,
            HttpServletRequest request) {
        ResponseEntity<Map<String, Object>> denied = guardAdmin(request);
        if (denied != null) {
            return denied;
        }
        String action = body == null || body.get("action") == null ? "" : String.valueOf(body.get("action"));
        ResponseEntity<Map<String, Object>> resp = executeWithHttpStatus(() -> communityService.moderateComment(id, action));
        if (resp.getStatusCode().is2xxSuccessful()) {
            recordCommunityAudit("COMMUNITY_COMMENT_MODERATE", String.valueOf(id), request, Map.of("action", action));
        }
        return resp;
    }

    /**
     * 分析后台读取观赛圈运行开关配置（仅限白名单管理员 Google SSO 会话）。
     *
     * @param request HTTP 请求对象
     * @return 开关配置响应
     */
    @GetMapping("/admin/community/config")
    public ResponseEntity<Map<String, Object>> adminGetConfig(HttpServletRequest request) {
        ResponseEntity<Map<String, Object>> denied = guardAdmin(request);
        if (denied != null) {
            return denied;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("config", communityService.getConfigMap());
        return ResponseEntity.ok(out);
    }

    /**
     * 分析后台保存观赛圈运行开关配置（仅限白名单管理员 Google SSO 会话）。
     *
     * @param body 开关键值对请求体
     * @param request HTTP 请求对象
     * @return 更新后的开关配置
     */
    @PostMapping("/admin/community/config")
    public ResponseEntity<Map<String, Object>> adminSaveConfig(
            @RequestBody(required = false) Map<String, Object> body, HttpServletRequest request) {
        ResponseEntity<Map<String, Object>> denied = guardAdmin(request);
        if (denied != null) {
            return denied;
        }
        Map<String, Object> res = communityService.saveConfig(body);
        recordCommunityAudit("COMMUNITY_CONFIG_SAVE", "community-config", request, body);
        return ResponseEntity.ok(res);
    }

    /**
     * 分析后台手动触发今日官方战报生成（仅限白名单管理员 Google SSO 会话）。
     *
     * @param body 请求体（type: preview / recap / both）
     * @param request HTTP 请求对象
     * @return 生成统计（createdCount / skippedCount）
     */
    @PostMapping("/admin/community/generate-official")
    public ResponseEntity<Map<String, Object>> adminGenerateOfficial(
            @RequestBody(required = false) Map<String, Object> body, HttpServletRequest request) {
        ResponseEntity<Map<String, Object>> denied = guardAdmin(request);
        if (denied != null) {
            return denied;
        }
        String type = body == null || body.get("type") == null ? "both" : String.valueOf(body.get("type"));
        Map<String, Object> res = communityService.generateOfficialReports(type);
        recordCommunityAudit("COMMUNITY_OFFICIAL_GENERATE", type, request, Map.of("type", type));
        return ResponseEntity.ok(res);
    }

    /**
     * 记录观赛圈后台管理操作审计日志。
     *
     * @param action   动作编码
     * @param targetId 目标对象标识
     * @param request  HTTP 请求对象
     * @param detail   操作参数详情
     */
    private void recordCommunityAudit(String action, String targetId, HttpServletRequest request, Map<String, Object> detail) {
        if (auditLogService == null) {
            return;
        }
        AdminSession session = adminSessionHelper.resolveSession(request);
        String actor = session != null && session.isAllowed() ? session.email : "admin";
        auditLogService.recordEvent("admin", action, actor, targetId, TianwenAuditLogService.resolveClientIp(request), detail);
    }

    private ResponseEntity<Map<String, Object>> guardAdmin(HttpServletRequest request) {
        AdminSession session = adminSessionHelper.resolveSession(request);
        return adminSessionHelper.buildUnauthorizedResponse(session);
    }

    private TianwenH5User resolveH5User(HttpServletRequest request) {
        String token = readToken(request);
        if (token.isEmpty()) {
            return null;
        }
        return userService.currentUser(token);
    }

    private static ResponseEntity<Map<String, Object>> executeWithHttpStatus(
            Supplier<Map<String, Object>> action) {
        try {
            return ResponseEntity.ok(action.get());
        } catch (ServiceException e) {
            Integer code = e.getCode();
            if (code != null && code == 404) {
                return ResponseEntity.status(HttpStatus.NOT_FOUND)
                        .body(Map.of("code", 404, "msg", e.getMessage()));
            }
            if (code != null && code == 401) {
                return unauthorized(e.getMessage());
            }
            throw e;
        }
    }

    private static ResponseEntity<Map<String, Object>> unauthorized(String msg) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("code", 401, "msg", msg));
    }

    private static String readToken(HttpServletRequest request) {
        if (request == null) {
            return "";
        }
        String token = request.getHeader("X-Tianwen-Token");
        if (token != null && !token.trim().isEmpty()) {
            return token.trim();
        }
        String authorization = request.getHeader("Authorization");
        if (authorization == null || authorization.trim().isEmpty()) {
            return "";
        }
        String trimmed = authorization.trim();
        if (trimmed.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return trimmed.substring(7).trim();
        }
        return trimmed;
    }
}
