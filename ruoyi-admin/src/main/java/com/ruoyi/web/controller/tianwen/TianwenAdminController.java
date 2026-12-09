package com.ruoyi.web.controller.tianwen;

import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.tianwen.dto.AdminAdjustUserRequest;
import com.ruoyi.tianwen.dto.AdminRecommendUpdateRequest;
import com.ruoyi.tianwen.service.ITianwenRecommendationService;
import com.ruoyi.tianwen.service.ITianwenUserService;
import com.ruoyi.tianwen.service.impl.TianwenCommunityService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/tianwen")
public class TianwenAdminController {
    private final ITianwenUserService userService;
    private final ITianwenRecommendationService recommendationService;
    private final TianwenCommunityService communityService;

    /**
     * 兼容双参数构造器（单元测试或旧调用方使用）。
     *
     * @param userService H5 用户管理服务
     * @param recommendationService AI 推荐管理服务
     */
    public TianwenAdminController(ITianwenUserService userService, ITianwenRecommendationService recommendationService) {
        this(userService, recommendationService, null);
    }

    /**
     * Spring 注入构造器，接入观赛圈后台管理服务。
     *
     * @param userService H5 用户管理服务
     * @param recommendationService AI 推荐管理服务
     * @param communityService 观赛圈核心业务服务
     */
    @Autowired
    public TianwenAdminController(
            ITianwenUserService userService,
            ITianwenRecommendationService recommendationService,
            TianwenCommunityService communityService) {
        this.userService = userService;
        this.recommendationService = recommendationService;
        this.communityService = communityService;
    }

    @PreAuthorize("@ss.hasPermi('tianwen:user:list')")
    @GetMapping("/users")
    public Map<String,Object> users(@RequestParam(required=false) String q,
                                    @RequestParam(defaultValue="1") int page,
                                    @RequestParam(name="page_size", defaultValue="20") int pageSize) {
        return userService.adminUsers(q, page, pageSize);
    }

    @PreAuthorize("@ss.hasPermi('tianwen:user:adjust')")
    @PostMapping("/users/adjust")
    public Map<String,Object> adjust(@RequestBody(required = false) AdminAdjustUserRequest body) {
        if (body == null) throw new com.ruoyi.common.exception.ServiceException("请求参数不能为空", 400);
        return userService.adminAdjust(body.getUserId(), body.getBalanceDelta(), body.getFreeViewsDelta(), body.getRemark(), SecurityUtils.getUsername());
    }

    @PreAuthorize("@ss.hasPermi('tianwen:recommend:list')")
    @GetMapping("/recommendations")
    public Map<String,Object> recommendations(@RequestParam Map<String,String> query) {
        return recommendationService.adminList(query);
    }

    @PreAuthorize("@ss.hasPermi('tianwen:recommend:edit')")
    @PostMapping("/recommendations/update")
    public Map<String,Object> update(@RequestBody(required = false) AdminRecommendUpdateRequest body) {
        if (body == null) throw new com.ruoyi.common.exception.ServiceException("请求参数不能为空", 400);
        return recommendationService.updateOverride(body.getRecommendationId(), body.getFields(), SecurityUtils.getUsername());
    }

    @PreAuthorize("@ss.hasPermi('tianwen:recommend:reset')")
    @PostMapping("/recommendations/reset")
    public Map<String,Object> reset(@RequestBody(required = false) Map<String,Object> body) {
        if (body == null) throw new com.ruoyi.common.exception.ServiceException("请求参数不能为空", 400);
        return recommendationService.resetOverride(String.valueOf(body.getOrDefault("recommendationId", "")));
    }

    @PreAuthorize("@ss.hasPermi('tianwen:recommend:edit')")
    @PostMapping("/recommendations/ai-analysis")
    public Map<String, Object> saveAiAnalysis(@RequestBody(required = false) AdminRecommendUpdateRequest body) {
        if (body == null) throw new com.ruoyi.common.exception.ServiceException("请求参数不能为空", 400);
        return recommendationService.saveAdminAiAnalysis(
                body.getRecommendationId(), body.getFields(), SecurityUtils.getUsername());
    }

    @PreAuthorize("@ss.hasPermi('tianwen:recommend:list')")
    @GetMapping("/predictions")
    public Map<String, Object> predictions(
            @RequestParam(required = false) String date,
            @RequestParam(defaultValue = "jiebao") String model) {
        return recommendationService.adminPredictions(date, model);
    }

    @PreAuthorize("@ss.hasPermi('tianwen:recommend:list')")
    @GetMapping("/predictions/{model}/{matchId}")
    public Map<String, Object> predictionDetail(
            @PathVariable String model, @PathVariable String matchId) {
        return recommendationService.adminPredictionDetail(model, matchId);
    }

    /**
     * 获取若依管理端观赛圈统计概览与运行开关配置。
     *
     * @return 统计数据与开关配置
     */
    @PreAuthorize("@ss.hasPermi('tianwen:community:list')")
    @GetMapping("/community/overview")
    public Map<String, Object> communityOverview() {
        return communityService.getAdminOverview();
    }

    /**
     * 分页查询若依管理端观赛圈动态列表。
     *
     * @param status 状态筛选
     * @param authorType 作者类型（all / real / official）
     * @param q 搜索关键词
     * @param page 页码
     * @param pageSize 每页条数
     * @return 动态分页响应
     */
    @PreAuthorize("@ss.hasPermi('tianwen:community:list')")
    @GetMapping("/community/posts")
    public Map<String, Object> communityPosts(
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "all") String authorType,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return communityService.getAdminPosts(status, authorType, q, page, pageSize);
    }

    /**
     * 审核、隐藏、删除或置顶观赛圈动态。
     *
     * @param id 动态主键 ID
     * @param body 请求体（action: APPROVE / HIDE / DELETE / PIN / UNPIN）
     * @return 更新后的动态详情
     */
    @PreAuthorize("@ss.hasPermi('tianwen:community:edit')")
    @PostMapping("/community/posts/{id}/moderate")
    public Map<String, Object> moderateCommunityPost(
            @PathVariable Long id, @RequestBody(required = false) Map<String, Object> body) {
        String action = body == null || body.get("action") == null ? "" : String.valueOf(body.get("action"));
        return communityService.moderatePost(id, action);
    }

    /**
     * 更新动态真实用户标记与作者徽章类型。
     *
     * @param id 动态主键 ID
     * @param body 请求体（可选 isRealUser、authorBadge）
     * @return 更新后的动态详情
     */
    @PreAuthorize("@ss.hasPermi('tianwen:community:edit')")
    @PostMapping("/community/posts/{id}/badge")
    public Map<String, Object> updateCommunityPostBadge(
            @PathVariable Long id, @RequestBody(required = false) Map<String, Object> body) {
        Boolean isRealUser = body != null && body.get("isRealUser") instanceof Boolean b ? b : null;
        String authorBadge = body == null || body.get("authorBadge") == null
                ? ""
                : String.valueOf(body.get("authorBadge"));
        return communityService.updatePostBadge(id, isRealUser, authorBadge);
    }

    /**
     * 分页查询若依管理端观赛圈评论列表。
     *
     * @param status 状态筛选
     * @param q 搜索关键词
     * @param page 页码
     * @param pageSize 每页条数
     * @return 评论分页响应
     */
    @PreAuthorize("@ss.hasPermi('tianwen:community:list')")
    @GetMapping("/community/comments")
    public Map<String, Object> communityComments(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return communityService.getAdminComments(status, q, page, pageSize);
    }

    /**
     * 审核、隐藏或删除评论，并重算所属动态的评论总数。
     *
     * @param id 评论主键 ID
     * @param body 请求体（action: APPROVE / HIDE / DELETE）
     * @return 更新后的评论详情
     */
    @PreAuthorize("@ss.hasPermi('tianwen:community:edit')")
    @PostMapping("/community/comments/{id}/moderate")
    public Map<String, Object> moderateCommunityComment(
            @PathVariable Long id, @RequestBody(required = false) Map<String, Object> body) {
        String action = body == null || body.get("action") == null ? "" : String.valueOf(body.get("action"));
        return communityService.moderateComment(id, action);
    }

    /**
     * 读取观赛圈运行开关配置。
     *
     * @return 7 项开关布尔配置
     */
    @PreAuthorize("@ss.hasPermi('tianwen:community:list')")
    @GetMapping("/community/config")
    public Map<String, Object> communityConfig() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("config", communityService.getConfigMap());
        return out;
    }

    /**
     * 保存观赛圈运行开关配置。
     *
     * @param body 开关键值对请求体
     * @return 更新后的配置结果
     */
    @PreAuthorize("@ss.hasPermi('tianwen:community:edit')")
    @PostMapping("/community/config")
    public Map<String, Object> saveCommunityConfig(
            @RequestBody(required = false) Map<String, Object> body) {
        return communityService.saveConfig(body);
    }

    /**
     * 手动触发今日官方战报生成。
     *
     * @param body 请求体（type: preview / recap / both）
     * @return 新增与跳过计数
     */
    @PreAuthorize("@ss.hasPermi('tianwen:community:edit')")
    @PostMapping("/community/generate-official")
    public Map<String, Object> generateOfficialReports(
            @RequestBody(required = false) Map<String, Object> body) {
        String type = body == null || body.get("type") == null ? "both" : String.valueOf(body.get("type"));
        return communityService.generateOfficialReports(type);
    }
}
