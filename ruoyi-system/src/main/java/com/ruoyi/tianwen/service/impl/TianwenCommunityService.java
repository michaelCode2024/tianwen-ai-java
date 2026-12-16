package com.ruoyi.tianwen.service.impl;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.tianwen.domain.TianwenCommunityComment;
import com.ruoyi.tianwen.domain.TianwenCommunityPost;
import com.ruoyi.tianwen.domain.TianwenH5User;
import com.ruoyi.tianwen.mapper.TianwenCommunityMapper;
import jakarta.annotation.PostConstruct;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 天问体育观赛圈、赛事阵营投票与每日官方战报核心业务服务。
 *
 * <p>负责社区表幂等自愈、动态流与评论读写、单用户单场阵营投票、管理端审核打标与开关控制，
 * 以及每日焦点赛前预告与完场命中战报的定时幂等发布。
 */
@Service
public class TianwenCommunityService {

    private static final Logger log = LoggerFactory.getLogger(TianwenCommunityService.class);
    private static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Pattern SYNTHETIC_REC_PATTERN = Pattern.compile("^pm_(jiebao|nami)_(.+)$");

    /** 观赛圈 7 项运行开关及默认值。 */
    private static final Map<String, Boolean> DEFAULT_CONFIG = new LinkedHashMap<>();

    static {
        DEFAULT_CONFIG.put("communityEnabled", Boolean.TRUE);
        DEFAULT_CONFIG.put("postingEnabled", Boolean.TRUE);
        DEFAULT_CONFIG.put("commentEnabled", Boolean.TRUE);
        DEFAULT_CONFIG.put("pollEnabled", Boolean.TRUE);
        DEFAULT_CONFIG.put("autoReportEnabled", Boolean.TRUE);
        DEFAULT_CONFIG.put("requireAudit", Boolean.FALSE);
        DEFAULT_CONFIG.put("tgNotifyEnabled", Boolean.TRUE);
    }

    private final TianwenCommunityMapper communityMapper;
    private final TianwenOpsAlertService opsAlertService;

    /**
     * 构造观赛圈业务服务。
     *
     * @param communityMapper 观赛圈持久化 Mapper
     * @param opsAlertService Telegram 运营通知服务（可为 null）
     */
    @Autowired
    public TianwenCommunityService(
            TianwenCommunityMapper communityMapper,
            @Autowired(required = false) TianwenOpsAlertService opsAlertService) {
        this.communityMapper = communityMapper;
        this.opsAlertService = opsAlertService;
    }

    /**
     * 应用启动时顺序执行 4 个单语句建表语句并初始化默认开关配置。
     */
    @PostConstruct
    public void initSchemaAndDefaults() {
        try {
            communityMapper.ensurePostTable();
            communityMapper.ensureCommentTable();
            communityMapper.ensureReactionTable();
            communityMapper.ensureConfigTable();
            for (Map.Entry<String, Boolean> entry : DEFAULT_CONFIG.entrySet()) {
                communityMapper.insertConfigIgnore(entry.getKey(), String.valueOf(entry.getValue()));
            }
        } catch (Exception e) {
            log.warn("初始化观赛圈社区表或默认开关跳过: {}", e.getMessage());
        }
    }

    private volatile Map<String, Boolean> cachedConfigMap;
    private volatile long configCacheExpiresAt = 0L;

    private static final long COMMUNITY_READ_CACHE_MS = 30_000L;
    private final Map<String, PollCountSnapshot> pollCountCache = new ConcurrentHashMap<>();
    private final Map<String, MatchCommentSnapshot> matchCommentCache = new ConcurrentHashMap<>();

    private static final class PollCountSnapshot {
        final long homeVotes;
        final long drawVotes;
        final long awayVotes;
        final long expiresAt;
        PollCountSnapshot(long h, long d, long a, long exp) {
            this.homeVotes = h;
            this.drawVotes = d;
            this.awayVotes = a;
            this.expiresAt = exp;
        }
    }

    private static final class MatchCommentSnapshot {
        final List<TianwenCommunityComment> list;
        final long total;
        final long expiresAt;
        MatchCommentSnapshot(List<TianwenCommunityComment> list, long total, long exp) {
            this.list = list;
            this.total = total;
            this.expiresAt = exp;
        }
    }

    /**
     * 读取观赛圈全部 7 项开关配置（带 60 秒内存短缓存，避免每次动态/投票请求跨网查库）。
     *
     * @return 布尔值开关映射
     */
    public Map<String, Boolean> getConfigMap() {
        long now = System.currentTimeMillis();
        Map<String, Boolean> snap = cachedConfigMap;
        if (snap != null && now < configCacheExpiresAt) {
            return new LinkedHashMap<>(snap);
        }
        Map<String, Boolean> cfg = new LinkedHashMap<>(DEFAULT_CONFIG);
        try {
            List<Map<String, Object>> rows = communityMapper.selectAllConfig();
            if (rows != null) {
                for (Map<String, Object> row : rows) {
                    String key = str(row.get("config_key"));
                    if (DEFAULT_CONFIG.containsKey(key)) {
                        cfg.put(key, parseBool(row.get("config_value"), DEFAULT_CONFIG.get(key)));
                    }
                }
            }
        } catch (Exception e) {
            log.debug("读取观赛圈开关回退默认值: {}", e.getMessage());
        }
        cachedConfigMap = cfg;
        configCacheExpiresAt = now + 60_000L;
        return new LinkedHashMap<>(cfg);
    }

    /**
     * 提取前台可见的 4 项功能开关。
     *
     * @return 前台配置映射
     */
    public Map<String, Object> getPublicConfigMap() {
        Map<String, Boolean> full = getConfigMap();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("communityEnabled", full.get("communityEnabled"));
        out.put("postingEnabled", full.get("postingEnabled"));
        out.put("commentEnabled", full.get("commentEnabled"));
        out.put("pollEnabled", full.get("pollEnabled"));
        return out;
    }

    /**
     * 分页查询观赛圈前台动态流。
     *
     * @param tab 页签（all / official / hot）
     * @param matchId 可选赛事筛选 ID
     * @param page 页码（从 1 开始）
     * @param pageSize 每页条数（1-50）
     * @param currentUser 当前登录 H5 用户（可为 null）
     * @return 包含分页列表与功能开关的响应 Map
     */
    public Map<String, Object> getFeedPosts(
            String tab, String matchId, int page, int pageSize, TianwenH5User currentUser) {
        int safePage = Math.max(1, page);
        int safeSize = Math.min(50, Math.max(1, pageSize));
        int offset = (safePage - 1) * safeSize;
        String cleanTab = normalizeTab(tab);
        String cleanMatchId = trim(matchId);

        Map<String, Object> query = new LinkedHashMap<>();
        query.put("tab", cleanTab);
        query.put("matchId", cleanMatchId);
        query.put("offset", offset);
        query.put("limit", safeSize);

        List<TianwenCommunityPost> posts = communityMapper.selectFeedPosts(query);
        long total = communityMapper.countFeedPosts(query);
        if (posts == null) {
            posts = List.of();
        }

        Set<String> likedPostIds = loadUserReactedIds(
                "POST_LIKE",
                currentUser,
                posts.stream().map(p -> String.valueOf(p.getId())).toList());
        Map<Long, List<Map<String, Object>>> previewCommentsByPost = loadPreviewComments(posts);

        List<Map<String, Object>> items = new ArrayList<>(posts.size());
        for (TianwenCommunityPost p : posts) {
            boolean likedByMe = likedPostIds.contains(String.valueOf(p.getId()));
            List<Map<String, Object>> previews = previewCommentsByPost.getOrDefault(p.getId(), List.of());
            items.add(toPostView(p, likedByMe, previews));
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("config", getPublicConfigMap());
        out.put("items", items);
        out.put("total", total);
        out.put("page", safePage);
        out.put("pageSize", safeSize);
        out.put("hasMore", (long) offset + items.size() < total);
        return out;
    }

    /**
     * 发布一条观赛圈动态，关联赛事时强制从数据库核实并固化真实赛事快照。
     *
     * @param user 当前登录 H5 用户
     * @param body 请求体（包含 content 及可选 matchId / recommendationId）
     * @return 新创建动态视图及审核提示
     */
    @Transactional
    public Map<String, Object> createPost(TianwenH5User user, Map<String, Object> body) {
        if (user == null || user.getId() == null) {
            throw new ServiceException("请先登录后发帖", 401);
        }
        Map<String, Boolean> cfg = getConfigMap();
        if (!Boolean.TRUE.equals(cfg.get("communityEnabled"))
                || !Boolean.TRUE.equals(cfg.get("postingEnabled"))) {
            throw new ServiceException("观赛圈发帖功能暂未开启");
        }

        String content = trim(body == null ? null : str(body.get("content")));
        if (content.length() < 2 || content.length() > 1000) {
            throw new ServiceException("动态内容需在 2 到 1000 字之间");
        }

        String reqMatchId = trim(body == null ? null : str(body.get("matchId")));
        String reqRecId = trim(body == null ? null : str(body.get("recommendationId")));
        Map<String, Object> matchRow = resolveVerifiedMatchRow(reqMatchId, reqRecId);
        if ((!reqMatchId.isEmpty() || !reqRecId.isEmpty()) && matchRow == null) {
            throw new ServiceException("关联的赛事记录不存在");
        }

        String resolvedMatchId = null;
        String resolvedRecId = null;
        String snapshotJson = null;
        String targetSummary = "观赛圈广场";
        if (matchRow != null) {
            resolvedMatchId = str(matchRow.get("match_id"));
            resolvedRecId = str(matchRow.get("id"));
            Map<String, Object> matchCard = buildMatchCard(matchRow);
            snapshotJson = JSON.toJSONString(matchCard);
            targetSummary = str(matchCard.get("leagueName")) + " · "
                    + str(matchCard.get("homeTeam")) + " vs " + str(matchCard.get("guestTeam"));
        }

        boolean requireAudit = Boolean.TRUE.equals(cfg.get("requireAudit"));
        TianwenCommunityPost post = new TianwenCommunityPost();
        post.setUserId(user.getId());
        post.setAuthorName(resolveUserDisplayName(user));
        post.setAuthorAvatar(trim(user.getAvatar()));
        post.setAuthorBadge("USER");
        post.setIsOfficial(0);
        post.setIsRealUser(1);
        post.setPostType("USER_POST");
        post.setMatchId(resolvedMatchId);
        post.setRecommendationId(resolvedRecId);
        post.setMatchSnapshotJson(snapshotJson);
        post.setContent(content);
        post.setLikeCount(0);
        post.setCommentCount(0);
        post.setIsPinned(0);
        post.setStatus(requireAudit ? "PENDING" : "APPROVED");
        communityMapper.insertPost(post);

        TianwenCommunityPost saved = communityMapper.selectPostById(post.getId());
        if (Boolean.TRUE.equals(cfg.get("tgNotifyEnabled")) && opsAlertService != null) {
            opsAlertService.notifyCommunityUserActivity("观赛圈发帖", user, targetSummary, content);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("msg", requireAudit ? "已提交审核" : "发布成功");
        out.put("pendingAudit", requireAudit);
        out.put("item", toPostView(saved != null ? saved : post, false, List.of()));
        return out;
    }

    /**
     * 幂等切换观赛圈动态点赞状态并实时重算点赞总数。
     *
     * @param user 当前登录 H5 用户
     * @param postId 动态主键 ID
     * @return 切换后的点赞状态与最新点赞数
     */
    @Transactional
    public Map<String, Object> togglePostLike(TianwenH5User user, Long postId) {
        if (user == null || user.getId() == null) {
            throw new ServiceException("请先登录", 401);
        }
        TianwenCommunityPost post = requireApprovedPost(postId);
        String targetId = String.valueOf(post.getId());
        Map<String, Object> existing = communityMapper.selectReaction("POST_LIKE", targetId, user.getId());
        boolean liked;
        if (existing != null) {
            communityMapper.deleteReaction("POST_LIKE", targetId, user.getId());
            liked = false;
        } else {
            communityMapper.insertReactionIgnore("POST_LIKE", targetId, user.getId(), "LIKE");
            liked = true;
        }
        communityMapper.recomputePostLikeCount(post.getId());
        TianwenCommunityPost updated = communityMapper.selectPostById(post.getId());
        int likeCount = updated != null && updated.getLikeCount() != null ? updated.getLikeCount() : 0;

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("postId", post.getId());
        out.put("liked", liked);
        out.put("likeCount", likeCount);
        return out;
    }

    /**
     * 分页查询单条观赛圈动态下的已审核评论列表。
     *
     * @param postId 动态 ID
     * @param page 页码
     * @param pageSize 每页条数
     * @param currentUser 当前登录 H5 用户（可为 null）
     * @return 评论分页响应
     */
    public Map<String, Object> getPostComments(
            Long postId, int page, int pageSize, TianwenH5User currentUser) {
        TianwenCommunityPost post = requireApprovedPost(postId);
        int safePage = Math.max(1, page);
        int safeSize = Math.min(100, Math.max(1, pageSize));
        int offset = (safePage - 1) * safeSize;

        List<TianwenCommunityComment> list =
                communityMapper.selectApprovedCommentsByPost(post.getId(), offset, safeSize);
        long total = communityMapper.countApprovedCommentsByPost(post.getId());
        return buildCommentPageResult(list, total, safePage, safeSize, currentUser, "postId", post.getId());
    }

    /**
     * 发表动态评论并在同一事务内实时重算动态 {@code comment_count}。
     *
     * @param user 当前登录 H5 用户
     * @param postId 动态主键 ID
     * @param body 请求体（content 及可选 parentId）
     * @return 新发布评论与最新评论总数
     */
    @Transactional
    public Map<String, Object> createPostComment(
            TianwenH5User user, Long postId, Map<String, Object> body) {
        if (user == null || user.getId() == null) {
            throw new ServiceException("请先登录后评论", 401);
        }
        Map<String, Boolean> cfg = getConfigMap();
        if (!Boolean.TRUE.equals(cfg.get("communityEnabled"))
                || !Boolean.TRUE.equals(cfg.get("commentEnabled"))) {
            throw new ServiceException("观赛圈评论功能暂未开启");
        }
        TianwenCommunityPost post = requireApprovedPost(postId);
        String content = trim(body == null ? null : str(body.get("content")));
        if (content.isEmpty() || content.length() > 1000) {
            throw new ServiceException("评论内容需在 1 到 1000 字之间");
        }

        Long parentId = nullableLong(body == null ? null : body.get("parentId"));
        String replyToName = "";
        if (parentId != null) {
            TianwenCommunityComment parent = communityMapper.selectCommentById(parentId);
            if (parent == null
                    || !"POST".equals(parent.getTargetType())
                    || !post.getId().equals(parent.getPostId())
                    || !"APPROVED".equals(parent.getStatus())) {
                throw new ServiceException("被回复的评论不存在");
            }
            replyToName = trim(parent.getAuthorName());
        }

        TianwenCommunityComment cmt = new TianwenCommunityComment();
        cmt.setTargetType("POST");
        cmt.setPostId(post.getId());
        cmt.setMatchId(post.getMatchId());
        cmt.setUserId(user.getId());
        cmt.setAuthorName(resolveUserDisplayName(user));
        cmt.setAuthorAvatar(trim(user.getAvatar()));
        cmt.setParentId(parentId);
        cmt.setReplyToName(replyToName);
        cmt.setContent(content);
        cmt.setLikeCount(0);
        cmt.setIsRealUser(1);
        cmt.setStatus("APPROVED");
        communityMapper.insertComment(cmt);
        communityMapper.recomputePostCommentCount(post.getId());

        TianwenCommunityPost updatedPost = communityMapper.selectPostById(post.getId());
        int commentCount = updatedPost != null && updatedPost.getCommentCount() != null
                ? updatedPost.getCommentCount()
                : 0;
        TianwenCommunityComment saved = communityMapper.selectCommentById(cmt.getId());

        if (Boolean.TRUE.equals(cfg.get("tgNotifyEnabled")) && opsAlertService != null) {
            opsAlertService.notifyCommunityUserActivity(
                    "观赛圈评论", user, "动态 #" + post.getId(), content);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("msg", "评论发布成功");
        out.put("postId", post.getId());
        out.put("commentCount", commentCount);
        out.put("item", toCommentView(saved != null ? saved : cmt, false));
        return out;
    }

    /**
     * 查询单场赛事阵营投票统计与当前用户站队选项。
     *
     * @param matchId 赛事 ID
     * @param currentUser 当前登录 H5 用户（可为 null）
     * @return 阵营票数、占比及当前用户投票态
     */
    public Map<String, Object> getMatchPoll(String matchId, TianwenH5User currentUser) {
        String cleanMatchId = requireMatchId(matchId);
        Map<String, Boolean> cfg = getConfigMap();
        boolean enabled = Boolean.TRUE.equals(cfg.get("communityEnabled"))
                && Boolean.TRUE.equals(cfg.get("pollEnabled"));

        long now = System.currentTimeMillis();
        PollCountSnapshot snap = pollCountCache.get(cleanMatchId);
        if (snap == null || snap.expiresAt <= now) {
            long h = 0L, d = 0L, a = 0L;
            List<Map<String, Object>> rows = communityMapper.countMatchPollByChoice(cleanMatchId);
            if (rows != null) {
                for (Map<String, Object> row : rows) {
                    String choice = str(row.get("choice")).toUpperCase(Locale.ROOT);
                    long cnt = toLong(row.get("cnt"));
                    if ("HOME".equals(choice)) {
                        h = cnt;
                    } else if ("DRAW".equals(choice)) {
                        d = cnt;
                    } else if ("AWAY".equals(choice)) {
                        a = cnt;
                    }
                }
            }
            snap = new PollCountSnapshot(h, d, a, now + COMMUNITY_READ_CACHE_MS);
            if (pollCountCache.size() > 500) {
                pollCountCache.clear();
            }
            pollCountCache.put(cleanMatchId, snap);
        }
        long homeVotes = snap.homeVotes;
        long drawVotes = snap.drawVotes;
        long awayVotes = snap.awayVotes;
        long totalVotes = homeVotes + drawVotes + awayVotes;
        int homePct = totalVotes <= 0 ? 0 : (int) Math.round(homeVotes * 100.0 / totalVotes);
        int drawPct = totalVotes <= 0 ? 0 : (int) Math.round(drawVotes * 100.0 / totalVotes);
        int awayPct = totalVotes <= 0 ? 0 : Math.max(0, 100 - homePct - drawPct);

        String myChoice = "";
        if (currentUser != null && currentUser.getId() != null) {
            Map<String, Object> mine =
                    communityMapper.selectReaction("MATCH_POLL", cleanMatchId, currentUser.getId());
            if (mine != null) {
                myChoice = str(mine.get("choice")).toUpperCase(Locale.ROOT);
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("matchId", cleanMatchId);
        out.put("enabled", enabled);
        out.put("homeVotes", homeVotes);
        out.put("drawVotes", drawVotes);
        out.put("awayVotes", awayVotes);
        out.put("totalVotes", totalVotes);
        out.put("homePct", homePct);
        out.put("drawPct", drawPct);
        out.put("awayPct", awayPct);
        out.put("myChoice", myChoice);
        return out;
    }

    /**
     * 提交或更改单场赛事的阵营投票（单用户单场幂等唯一）。
     *
     * @param user 当前登录 H5 用户
     * @param matchId 赛事 ID
     * @param choice 阵营选择（HOME / DRAW / AWAY）
     * @return 更新后的阵营投票统计结果
     */
    @Transactional
    public Map<String, Object> voteMatchPoll(TianwenH5User user, String matchId, String choice) {
        if (user == null || user.getId() == null) {
            throw new ServiceException("请先登录后参与投票", 401);
        }
        Map<String, Boolean> cfg = getConfigMap();
        if (!Boolean.TRUE.equals(cfg.get("communityEnabled"))
                || !Boolean.TRUE.equals(cfg.get("pollEnabled"))) {
            throw new ServiceException("阵营投票功能暂未开启");
        }
        String cleanMatchId = requireMatchId(matchId);
        String cleanChoice = trim(choice).toUpperCase(Locale.ROOT);
        if (!"HOME".equals(cleanChoice) && !"DRAW".equals(cleanChoice) && !"AWAY".equals(cleanChoice)) {
            throw new ServiceException("投票选项仅支持 HOME / DRAW / AWAY");
        }

        communityMapper.upsertMatchPoll(cleanMatchId, user.getId(), cleanChoice);
        pollCountCache.remove(cleanMatchId);
        if (Boolean.TRUE.equals(cfg.get("tgNotifyEnabled")) && opsAlertService != null) {
            CompletableFuture.runAsync(() -> {
                try {
                    opsAlertService.notifyCommunityUserActivity(
                            "阵营投票", user, "赛事 " + cleanMatchId + "（" + cleanChoice + "）", "");
                } catch (Exception ignored) {
                }
            });
        }
        return getMatchPoll(cleanMatchId, user);
    }

    /**
     * 分页查询指定赛事详情讨论区评论列表。
     *
     * @param matchId 赛事 ID
     * @param page 页码
     * @param pageSize 每页条数
     * @param currentUser 当前登录 H5 用户（可为 null）
     * @return 赛事讨论分页结果
     */
    public Map<String, Object> getMatchComments(
            String matchId, int page, int pageSize, TianwenH5User currentUser) {
        String cleanMatchId = requireMatchId(matchId);
        int safePage = Math.max(1, page);
        int safeSize = Math.min(100, Math.max(1, pageSize));
        int offset = (safePage - 1) * safeSize;

        List<TianwenCommunityComment> list;
        long total;
        if (safePage == 1) {
            String ckey = cleanMatchId + ":" + safeSize;
            long now = System.currentTimeMillis();
            MatchCommentSnapshot snap = matchCommentCache.get(ckey);
            if (snap != null && snap.expiresAt > now) {
                list = snap.list;
                total = snap.total;
            } else {
                list = communityMapper.selectApprovedCommentsByMatch(cleanMatchId, offset, safeSize);
                total = list != null && list.size() < safeSize
                        ? list.size()
                        : communityMapper.countApprovedCommentsByMatch(cleanMatchId);
                if (matchCommentCache.size() > 500) {
                    matchCommentCache.clear();
                }
                matchCommentCache.put(ckey, new MatchCommentSnapshot(list, total, now + COMMUNITY_READ_CACHE_MS));
            }
        } else {
            list = communityMapper.selectApprovedCommentsByMatch(cleanMatchId, offset, safeSize);
            total = communityMapper.countApprovedCommentsByMatch(cleanMatchId);
        }
        return buildCommentPageResult(list, total, safePage, safeSize, currentUser, "matchId", cleanMatchId);
    }

    /**
     * 在赛事详情讨论区发表一条评论。
     *
     * @param user 当前登录 H5 用户
     * @param matchId 赛事 ID
     * @param body 请求体（content 及可选 parentId）
     * @return 新发布评论与最新讨论总数
     */
    @Transactional
    public Map<String, Object> createMatchComment(
            TianwenH5User user, String matchId, Map<String, Object> body) {
        if (user == null || user.getId() == null) {
            throw new ServiceException("请先登录后参与讨论", 401);
        }
        Map<String, Boolean> cfg = getConfigMap();
        if (!Boolean.TRUE.equals(cfg.get("communityEnabled"))
                || !Boolean.TRUE.equals(cfg.get("commentEnabled"))) {
            throw new ServiceException("赛事讨论功能暂未开启");
        }
        String cleanMatchId = requireMatchId(matchId);
        String content = trim(body == null ? null : str(body.get("content")));
        if (content.isEmpty() || content.length() > 1000) {
            throw new ServiceException("评论内容需在 1 到 1000 字之间");
        }

        Long parentId = nullableLong(body == null ? null : body.get("parentId"));
        String replyToName = "";
        if (parentId != null) {
            TianwenCommunityComment parent = communityMapper.selectCommentById(parentId);
            if (parent == null
                    || !"MATCH".equals(parent.getTargetType())
                    || !cleanMatchId.equals(parent.getMatchId())
                    || !"APPROVED".equals(parent.getStatus())) {
                throw new ServiceException("被回复的评论不存在");
            }
            replyToName = trim(parent.getAuthorName());
        }

        TianwenCommunityComment cmt = new TianwenCommunityComment();
        cmt.setTargetType("MATCH");
        cmt.setPostId(null);
        cmt.setMatchId(cleanMatchId);
        cmt.setUserId(user.getId());
        cmt.setAuthorName(resolveUserDisplayName(user));
        cmt.setAuthorAvatar(trim(user.getAvatar()));
        cmt.setParentId(parentId);
        cmt.setReplyToName(replyToName);
        cmt.setContent(content);
        cmt.setLikeCount(0);
        cmt.setIsRealUser(1);
        cmt.setStatus("APPROVED");
        communityMapper.insertComment(cmt);
        matchCommentCache.keySet().removeIf(k -> k.startsWith(cleanMatchId + ":"));

        long total = communityMapper.countApprovedCommentsByMatch(cleanMatchId);
        TianwenCommunityComment saved = communityMapper.selectCommentById(cmt.getId());
        if (Boolean.TRUE.equals(cfg.get("tgNotifyEnabled")) && opsAlertService != null) {
            CompletableFuture.runAsync(() -> {
                try {
                    opsAlertService.notifyCommunityUserActivity(
                            "赛事讨论", user, "赛事 " + cleanMatchId, content);
                } catch (Exception ignored) {
                }
            });
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("msg", "讨论发布成功");
        out.put("matchId", cleanMatchId);
        out.put("total", total);
        out.put("item", toCommentView(saved != null ? saved : cmt, false));
        return out;
    }

    /**
     * 幂等切换单条评论的点赞状态并实时重算点赞总数。
     *
     * @param user 当前登录 H5 用户
     * @param commentId 评论主键 ID
     * @return 最新点赞态与点赞数
     */
    @Transactional
    public Map<String, Object> toggleCommentLike(TianwenH5User user, Long commentId) {
        if (user == null || user.getId() == null) {
            throw new ServiceException("请先登录", 401);
        }
        TianwenCommunityComment cmt = commentId == null ? null : communityMapper.selectCommentById(commentId);
        if (cmt == null || !"APPROVED".equals(cmt.getStatus())) {
            throw new ServiceException("评论不存在或已隐藏", 404);
        }
        String targetId = String.valueOf(cmt.getId());
        Map<String, Object> existing = communityMapper.selectReaction("COMMENT_LIKE", targetId, user.getId());
        boolean liked;
        if (existing != null) {
            communityMapper.deleteReaction("COMMENT_LIKE", targetId, user.getId());
            liked = false;
        } else {
            communityMapper.insertReactionIgnore("COMMENT_LIKE", targetId, user.getId(), "LIKE");
            liked = true;
        }
        communityMapper.recomputeCommentLikeCount(cmt.getId());
        TianwenCommunityComment updated = communityMapper.selectCommentById(cmt.getId());
        int likeCount = updated != null && updated.getLikeCount() != null ? updated.getLikeCount() : 0;

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("commentId", cmt.getId());
        out.put("liked", liked);
        out.put("likeCount", likeCount);
        return out;
    }

    /**
     * 获取近期开赛或热门赛事简要选项列表，供观赛圈发帖关联赛事卡片使用。
     *
     * @param limit 返回条数上限
     * @return 赛事简要选项列表
     */
    public Map<String, Object> getMatchOptions(int limit) {
        int safeLimit = Math.min(40, Math.max(1, limit));
        List<Map<String, Object>> rows = communityMapper.selectMatchOptions(safeLimit);
        List<Map<String, Object>> items = new ArrayList<>();
        Set<String> seenMatchIds = new HashSet<>();
        if (rows != null) {
            for (Map<String, Object> row : rows) {
                String matchId = str(row.get("match_id"));
                if (matchId.isEmpty() || !seenMatchIds.add(matchId)) {
                    continue;
                }
                Map<String, Object> card = buildMatchCard(row);
                card.put("label", str(card.get("leagueName")) + " · "
                        + str(card.get("homeTeam")) + " vs " + str(card.get("guestTeam")));
                items.add(card);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("items", items);
        return out;
    }

    /**
     * 查询管理端观赛圈统计概览与运行开关配置。
     *
     * @return 统计数据与开关配置
     */
    public Map<String, Object> getAdminOverview() {
        Map<String, Object> postStats = communityMapper.selectOverviewPostStats();
        Map<String, Object> cmtStats = communityMapper.selectOverviewCommentAndVoteStats();
        long totalPosts = postStats == null ? 0L : toLong(postStats.get("totalPosts"));
        long realUserPosts = postStats == null ? 0L : toLong(postStats.get("realUserPosts"));
        long officialPosts = postStats == null ? 0L : toLong(postStats.get("officialPosts"));
        long pendingPosts = postStats == null ? 0L : toLong(postStats.get("pendingPosts"));
        long hiddenPosts = postStats == null ? 0L : toLong(postStats.get("hiddenPosts"));
        long pinnedPosts = postStats == null ? 0L : toLong(postStats.get("pinnedPosts"));

        long totalComments = cmtStats == null ? 0L : toLong(cmtStats.get("totalComments"));
        long approvedComments = cmtStats == null ? 0L : toLong(cmtStats.get("approvedComments"));
        long hiddenComments = cmtStats == null ? 0L : toLong(cmtStats.get("hiddenComments"));
        long totalVotes = cmtStats == null ? 0L : toLong(cmtStats.get("totalVotes"));

        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("totalPosts", totalPosts);
        stats.put("realUserPosts", realUserPosts);
        stats.put("officialPosts", officialPosts);
        stats.put("pendingPosts", pendingPosts);
        stats.put("hiddenPosts", hiddenPosts);
        stats.put("pinnedPosts", pinnedPosts);
        stats.put("totalComments", totalComments);
        stats.put("approvedComments", approvedComments);
        stats.put("hiddenComments", hiddenComments);
        stats.put("totalVotes", totalVotes);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("stats", stats);
        out.put("totalPosts", totalPosts);
        out.put("realUserPosts", realUserPosts);
        out.put("officialPosts", officialPosts);
        out.put("pendingPosts", pendingPosts);
        out.put("totalComments", totalComments);
        out.put("totalVotes", totalVotes);
        out.put("config", getConfigMap());
        return out;
    }

    /**
     * 分页查询管理端动态审核列表。
     *
     * @param status 状态筛选（APPROVED / PENDING / HIDDEN / DELETED）
     * @param authorType 作者类型筛选（all / real / official）
     * @param q 搜索关键词
     * @param page 页码
     * @param pageSize 每页条数
     * @return 管理端动态分页响应
     */
    public Map<String, Object> getAdminPosts(
            String status, String authorType, String q, int page, int pageSize) {
        int safePage = Math.max(1, page);
        int safeSize = Math.min(100, Math.max(1, pageSize));
        int offset = (safePage - 1) * safeSize;

        Map<String, Object> query = new LinkedHashMap<>();
        query.put("status", trim(status).toUpperCase(Locale.ROOT));
        query.put("authorType", normalizeAuthorType(authorType));
        query.put("q", trim(q));
        query.put("offset", offset);
        query.put("limit", safeSize);

        List<TianwenCommunityPost> posts = communityMapper.selectAdminPosts(query);
        long total = communityMapper.countAdminPosts(query);
        if (posts == null) {
            posts = List.of();
        }
        List<Map<String, Object>> items = new ArrayList<>(posts.size());
        for (TianwenCommunityPost p : posts) {
            items.add(toPostView(p, false, List.of()));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("items", items);
        out.put("total", total);
        out.put("page", safePage);
        out.put("pageSize", safeSize);
        out.put("hasMore", (long) offset + items.size() < total);
        return out;
    }

    /**
     * 管理端审核、隐藏、删除或置顶动态。
     *
     * @param postId 动态主键 ID
     * @param action 操作类型（APPROVE / HIDE / DELETE / PIN / UNPIN）
     * @return 更新后的动态详情
     */
    @Transactional
    public Map<String, Object> moderatePost(Long postId, String action) {
        TianwenCommunityPost post = requireAnyPost(postId);
        String act = trim(action).toUpperCase(Locale.ROOT);
        switch (act) {
            case "APPROVE":
                communityMapper.updatePostStatus(post.getId(), "APPROVED");
                break;
            case "HIDE":
                communityMapper.updatePostStatus(post.getId(), "HIDDEN");
                break;
            case "DELETE":
                communityMapper.updatePostStatus(post.getId(), "DELETED");
                break;
            case "PIN":
                communityMapper.updatePostPinned(post.getId(), 1);
                break;
            case "UNPIN":
                communityMapper.updatePostPinned(post.getId(), 0);
                break;
            default:
                throw new ServiceException("不支持的操作类型，仅支持 APPROVE/HIDE/DELETE/PIN/UNPIN");
        }
        TianwenCommunityPost updated = communityMapper.selectPostById(post.getId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("msg", "操作成功");
        out.put("item", toPostView(updated != null ? updated : post, false, List.of()));
        return out;
    }

    /**
     * 管理端更新动态作者真实用户标识与徽章类型。
     *
     * @param postId 动态主键 ID
     * @param isRealUser 是否真实用户（可选）
     * @param authorBadge 作者徽章（USER / OFFICIAL_AI / VERIFIED_USER，可选）
     * @return 更新后的动态详情
     */
    @Transactional
    public Map<String, Object> updatePostBadge(Long postId, Boolean isRealUser, String authorBadge) {
        TianwenCommunityPost post = requireAnyPost(postId);
        String cleanBadge = trim(authorBadge).toUpperCase(Locale.ROOT);
        if (!cleanBadge.isEmpty()
                && !"USER".equals(cleanBadge)
                && !"OFFICIAL_AI".equals(cleanBadge)
                && !"VERIFIED_USER".equals(cleanBadge)) {
            throw new ServiceException("徽章类型仅支持 USER / OFFICIAL_AI / VERIFIED_USER");
        }
        Integer realFlag = isRealUser == null ? null : (Boolean.TRUE.equals(isRealUser) ? 1 : 0);
        String badgeVal = cleanBadge.isEmpty() ? null : cleanBadge;
        communityMapper.updatePostBadge(post.getId(), realFlag, badgeVal);

        TianwenCommunityPost updated = communityMapper.selectPostById(post.getId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("msg", "徽章更新成功");
        out.put("item", toPostView(updated != null ? updated : post, false, List.of()));
        return out;
    }

    /**
     * 分页查询管理端评论列表。
     *
     * @param status 状态筛选（APPROVED / HIDDEN / DELETED）
     * @param q 搜索关键词
     * @param page 页码
     * @param pageSize 每页条数
     * @return 管理端评论分页响应
     */
    public Map<String, Object> getAdminComments(String status, String q, int page, int pageSize) {
        int safePage = Math.max(1, page);
        int safeSize = Math.min(100, Math.max(1, pageSize));
        int offset = (safePage - 1) * safeSize;

        Map<String, Object> query = new LinkedHashMap<>();
        query.put("status", trim(status).toUpperCase(Locale.ROOT));
        query.put("q", trim(q));
        query.put("offset", offset);
        query.put("limit", safeSize);

        List<TianwenCommunityComment> list = communityMapper.selectAdminComments(query);
        long total = communityMapper.countAdminComments(query);
        if (list == null) {
            list = List.of();
        }
        List<Map<String, Object>> items = new ArrayList<>(list.size());
        for (TianwenCommunityComment c : list) {
            items.add(toCommentView(c, false));
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("items", items);
        out.put("total", total);
        out.put("page", safePage);
        out.put("pageSize", safeSize);
        out.put("hasMore", (long) offset + items.size() < total);
        return out;
    }

    /**
     * 管理端审核、隐藏或删除评论，并在同一事务内重算所属动态的 {@code comment_count}。
     *
     * @param commentId 评论主键 ID
     * @param action 操作类型（APPROVE / HIDE / DELETE）
     * @return 更新后的评论详情
     */
    @Transactional
    public Map<String, Object> moderateComment(Long commentId, String action) {
        TianwenCommunityComment cmt = commentId == null ? null : communityMapper.selectCommentById(commentId);
        if (cmt == null) {
            throw new ServiceException("评论不存在", 404);
        }
        String act = trim(action).toUpperCase(Locale.ROOT);
        String nextStatus;
        switch (act) {
            case "APPROVE":
                nextStatus = "APPROVED";
                break;
            case "HIDE":
                nextStatus = "HIDDEN";
                break;
            case "DELETE":
                nextStatus = "DELETED";
                break;
            default:
                throw new ServiceException("不支持的操作类型，仅支持 APPROVE / HIDE / DELETE");
        }
        communityMapper.updateCommentStatus(cmt.getId(), nextStatus);
        if ("POST".equals(cmt.getTargetType()) && cmt.getPostId() != null) {
            communityMapper.recomputePostCommentCount(cmt.getPostId());
        }
        TianwenCommunityComment updated = communityMapper.selectCommentById(cmt.getId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("msg", "操作成功");
        out.put("item", toCommentView(updated != null ? updated : cmt, false));
        return out;
    }

    /**
     * 更新观赛圈 7 项运行开关配置。
     *
     * @param body 包含布尔开关键值对的请求体
     * @return 保存后的完整开关配置
     */
    @Transactional
    public Map<String, Object> saveConfig(Map<String, Object> body) {
        if (body != null) {
            for (String key : DEFAULT_CONFIG.keySet()) {
                if (body.containsKey(key)) {
                    boolean val = parseBool(body.get(key), DEFAULT_CONFIG.get(key));
                    communityMapper.upsertConfig(key, String.valueOf(val));
                }
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("msg", "观赛圈配置已保存");
        out.put("config", getConfigMap());
        return out;
    }

    /**
     * 每日 10:15（北京时间）自动发布早场高信心焦点赛事预告。
     */
    @Scheduled(cron = "0 15 10 * * ?", zone = "Asia/Shanghai")
    public void scheduledMorningPreview() {
        runScheduledOfficial("preview");
    }

    /**
     * 每日 18:15（北京时间）自动发布晚间焦点赛事预告。
     */
    @Scheduled(cron = "0 15 18 * * ?", zone = "Asia/Shanghai")
    public void scheduledEveningPreview() {
        runScheduledOfficial("preview");
    }

    /**
     * 每日 11:30（北京时间）自动发布近 24 小时完场真实命中战报复盘。
     */
    @Scheduled(cron = "0 30 11 * * ?", zone = "Asia/Shanghai")
    public void scheduledDailyRecap() {
        runScheduledOfficial("recap");
    }

    private void runScheduledOfficial(String type) {
        try {
            Map<String, Boolean> cfg = getConfigMap();
            if (!Boolean.TRUE.equals(cfg.get("communityEnabled"))
                    || !Boolean.TRUE.equals(cfg.get("autoReportEnabled"))) {
                return;
            }
            generateOfficialReports(type);
        } catch (Exception e) {
            log.warn("观赛圈定时战报任务执行异常: type={}, reason={}", type, e.getMessage());
        }
    }

    /**
     * 生成当日官方焦点预告或完场真实命中复盘动态（支持管理端手动触发与定时任务调用）。
     *
     * <p>通过 {@code unique_biz_key} + {@code INSERT IGNORE} 并兜底捕获 {@link DuplicateKeyException}
     * 保证同一赛事当日仅发布一次，绝不因重复键抛异常。
     *
     * @param type 生成类型（preview / recap / both）
     * @return 包含 {@code createdCount} 与 {@code skippedCount} 的统计响应
     */
    public Map<String, Object> generateOfficialReports(String type) {
        String mode = trim(type).toLowerCase(Locale.ROOT);
        if (!"preview".equals(mode) && !"recap".equals(mode)) {
            mode = "both";
        }
        String day = LocalDate.now(SHANGHAI_ZONE).toString();
        boolean tgEnabled = Boolean.TRUE.equals(getConfigMap().get("tgNotifyEnabled"));

        int createdCount = 0;
        int skippedCount = 0;

        if ("preview".equals(mode) || "both".equals(mode)) {
            List<Map<String, Object>> candidates = communityMapper.selectOfficialPreviewCandidates(5);
            if (candidates != null) {
                for (Map<String, Object> row : candidates) {
                    if (createdCount >= 3) {
                        break;
                    }
                    String matchId = str(row.get("match_id"));
                    if (matchId.isEmpty()) {
                        continue;
                    }
                    TianwenCommunityPost post = buildOfficialPreviewPost(day, row);
                    if (tryInsertOfficialPost(post, tgEnabled)) {
                        createdCount++;
                    } else {
                        skippedCount++;
                    }
                }
            }
        }

        if ("recap".equals(mode) || "both".equals(mode)) {
            List<Map<String, Object>> candidates = communityMapper.selectOfficialRecapCandidates(5);
            if (candidates != null) {
                for (Map<String, Object> row : candidates) {
                    String matchId = str(row.get("match_id"));
                    if (matchId.isEmpty()) {
                        continue;
                    }
                    TianwenCommunityPost post = buildOfficialRecapPost(day, row);
                    if (tryInsertOfficialPost(post, tgEnabled)) {
                        createdCount++;
                    } else {
                        skippedCount++;
                    }
                }
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("type", mode);
        out.put("createdCount", createdCount);
        out.put("skippedCount", skippedCount);
        return out;
    }

    private boolean tryInsertOfficialPost(TianwenCommunityPost post, boolean tgEnabled) {
        try {
            int inserted = communityMapper.insertPostIgnore(post);
            if (inserted > 0) {
                if (tgEnabled && opsAlertService != null) {
                    opsAlertService.notifyCommunityOfficialPost(post);
                }
                return true;
            }
            return false;
        } catch (DuplicateKeyException dup) {
            return false;
        }
    }

    private TianwenCommunityPost buildOfficialPreviewPost(String day, Map<String, Object> row) {
        String matchId = str(row.get("match_id"));
        Map<String, Object> card = buildMatchCard(row);
        String league = str(card.get("leagueName"));
        String home = str(card.get("homeTeam"));
        String guest = str(card.get("guestTeam"));
        String matchTime = str(card.get("matchTime"));
        String rateText = str(card.get("rate"));

        String content = String.format(
                "【焦点赛事预告】%s｜%s vs %s（开赛时间：%s）模型置信度 %s 分。欢迎点击下方赛事卡片参与赛前阵营投票与球友交流。\n（数据仅供参考统计，不构成任何投注建议。）",
                league, home, guest, matchTime, rateText);

        TianwenCommunityPost post = new TianwenCommunityPost();
        post.setUserId(0L);
        post.setAuthorName("天问 AI 观察员");
        post.setAuthorAvatar("");
        post.setAuthorBadge("OFFICIAL_AI");
        post.setIsOfficial(1);
        post.setIsRealUser(0);
        post.setPostType("MATCH_PREVIEW");
        post.setMatchId(matchId);
        post.setRecommendationId(str(row.get("id")));
        post.setMatchSnapshotJson(JSON.toJSONString(card));
        post.setContent(content);
        post.setLikeCount(0);
        post.setCommentCount(0);
        post.setIsPinned(0);
        post.setStatus("APPROVED");
        post.setUniqueBizKey("preview:" + day + ":" + matchId);
        return post;
    }

    private TianwenCommunityPost buildOfficialRecapPost(String day, Map<String, Object> row) {
        String matchId = str(row.get("match_id"));
        Map<String, Object> card = buildMatchCard(row);
        String league = str(card.get("leagueName"));
        String home = str(card.get("homeTeam"));
        String guest = str(card.get("guestTeam"));
        String actualScore = str(card.get("actualScore"));
        String scoreText = actualScore.isEmpty() ? "已完场结算" : ("终场比分 " + actualScore);
        String resultLabel = mapResultLabel(toInt(row.get("result_status"), 0));
        String rateText = str(card.get("rate"));

        String content = String.format(
                "【完场战报复盘】%s｜%s vs %s %s，赛前模型方向评估：%s（置信度 %s 分）。\n（以上战报均取材于系统赛前已锁定真实记录，仅供参考统计，不构成任何投注建议。）",
                league, home, guest, scoreText, resultLabel, rateText);

        TianwenCommunityPost post = new TianwenCommunityPost();
        post.setUserId(0L);
        post.setAuthorName("天问 AI 观察员");
        post.setAuthorAvatar("");
        post.setAuthorBadge("OFFICIAL_AI");
        post.setIsOfficial(1);
        post.setIsRealUser(0);
        post.setPostType("MATCH_RECAP");
        post.setMatchId(matchId);
        post.setRecommendationId(str(row.get("id")));
        post.setMatchSnapshotJson(JSON.toJSONString(card));
        post.setContent(content);
        post.setLikeCount(0);
        post.setCommentCount(0);
        post.setIsPinned(0);
        post.setStatus("APPROVED");
        post.setUniqueBizKey("recap:" + day + ":" + matchId);
        return post;
    }

    private Map<String, Object> resolveVerifiedMatchRow(String reqMatchId, String reqRecId) {
        String cleanRecId = trim(reqRecId);
        if (!cleanRecId.isEmpty()) {
            Matcher matcher = SYNTHETIC_REC_PATTERN.matcher(cleanRecId);
            if (matcher.matches()) {
                String extractedMatchId = matcher.group(2);
                Map<String, Object> byMatch = communityMapper.selectLatestRecommendByMatchId(extractedMatchId);
                if (byMatch != null) {
                    return byMatch;
                }
            } else {
                Long numericRecId = nullableLong(cleanRecId);
                if (numericRecId != null) {
                    Map<String, Object> byId = communityMapper.selectRecommendById(numericRecId);
                    if (byId != null) {
                        return byId;
                    }
                }
            }
        }
        String cleanMatchId = trim(reqMatchId);
        if (!cleanMatchId.isEmpty()) {
            return communityMapper.selectLatestRecommendByMatchId(cleanMatchId);
        }
        return null;
    }

    private Map<String, Object> buildMatchCard(Map<String, Object> row) {
        Map<String, Object> card = new LinkedHashMap<>();
        String matchId = str(row.get("match_id"));
        String recId = str(row.get("id"));
        String sport = str(row.get("sport")).isEmpty() ? "football" : str(row.get("sport"));
        int status = toInt(row.get("result_status"), 0);
        String actualScore = "";
        Object fh = row.get("final_home_score");
        Object fg = row.get("final_guest_score");
        if (fh != null && fg != null && !str(fh).isEmpty() && !str(fg).isEmpty()) {
            actualScore = str(fh) + "-" + str(fg);
        }
        card.put("matchId", matchId);
        card.put("recommendationId", recId);
        card.put("sport", sport);
        card.put("leagueName", str(row.get("league_name")));
        card.put("homeTeam", str(row.get("home_team")));
        card.put("guestTeam", str(row.get("guest_team")));
        card.put("matchTime", str(row.get("match_time")));
        card.put("rate", row.get("rate"));
        card.put("actualScore", actualScore);
        card.put("resultType", mapResultType(status));
        card.put("market", str(row.get("market")));
        card.put("direction", str(row.get("direction")));
        return card;
    }

    private Map<String, Object> toPostView(
            TianwenCommunityPost p, boolean likedByMe, List<Map<String, Object>> previewComments) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.getId());
        m.put("userId", p.getUserId());
        m.put("authorName", trim(p.getAuthorName()));
        m.put("authorAvatar", trim(p.getAuthorAvatar()));
        m.put("authorBadge", trim(p.getAuthorBadge()).isEmpty() ? "USER" : trim(p.getAuthorBadge()));
        m.put("isOfficial", Integer.valueOf(1).equals(p.getIsOfficial()));
        m.put("isRealUser", !Integer.valueOf(0).equals(p.getIsRealUser()));
        m.put("postType", trim(p.getPostType()).isEmpty() ? "USER_POST" : trim(p.getPostType()));
        m.put("matchId", p.getMatchId());
        m.put("recommendationId", p.getRecommendationId());
        m.put("matchCard", parseMatchSnapshot(p.getMatchSnapshotJson()));
        m.put("content", p.getContent());
        m.put("likeCount", p.getLikeCount() == null ? 0 : p.getLikeCount());
        m.put("commentCount", p.getCommentCount() == null ? 0 : p.getCommentCount());
        m.put("isPinned", Integer.valueOf(1).equals(p.getIsPinned()));
        m.put("status", trim(p.getStatus()).isEmpty() ? "APPROVED" : trim(p.getStatus()));
        m.put("uniqueBizKey", p.getUniqueBizKey());
        m.put("likedByMe", likedByMe);
        m.put("previewComments", previewComments == null ? List.of() : previewComments);
        m.put("createdAt", p.getCreatedAt() == null ? "" : p.getCreatedAt().format(TIME_FMT));
        m.put("updatedAt", p.getUpdatedAt() == null ? "" : p.getUpdatedAt().format(TIME_FMT));
        return m;
    }

    private Map<String, Object> toCommentView(TianwenCommunityComment c, boolean likedByMe) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.getId());
        m.put("targetType", trim(c.getTargetType()));
        m.put("postId", c.getPostId());
        m.put("matchId", c.getMatchId());
        m.put("userId", c.getUserId());
        m.put("authorName", trim(c.getAuthorName()));
        m.put("authorAvatar", trim(c.getAuthorAvatar()));
        m.put("parentId", c.getParentId());
        m.put("replyToName", trim(c.getReplyToName()));
        m.put("content", c.getContent());
        m.put("likeCount", c.getLikeCount() == null ? 0 : c.getLikeCount());
        m.put("isRealUser", !Integer.valueOf(0).equals(c.getIsRealUser()));
        m.put("status", trim(c.getStatus()).isEmpty() ? "APPROVED" : trim(c.getStatus()));
        m.put("likedByMe", likedByMe);
        m.put("createdAt", c.getCreatedAt() == null ? "" : c.getCreatedAt().format(TIME_FMT));
        return m;
    }

    private Map<String, Object> buildCommentPageResult(
            List<TianwenCommunityComment> list,
            long total,
            int page,
            int pageSize,
            TianwenH5User currentUser,
            String idKey,
            Object idVal) {
        List<TianwenCommunityComment> safeList = list == null ? List.of() : list;
        Set<String> likedCommentIds = loadUserReactedIds(
                "COMMENT_LIKE",
                currentUser,
                safeList.stream().map(c -> String.valueOf(c.getId())).toList());
        List<Map<String, Object>> items = new ArrayList<>(safeList.size());
        for (TianwenCommunityComment c : safeList) {
            items.add(toCommentView(c, likedCommentIds.contains(String.valueOf(c.getId()))));
        }
        int offset = (page - 1) * pageSize;
        Map<String, Boolean> cfg = getConfigMap();
        boolean enabled = Boolean.TRUE.equals(cfg.get("communityEnabled"))
                && Boolean.TRUE.equals(cfg.get("commentEnabled"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put(idKey, idVal);
        out.put("enabled", enabled);
        out.put("items", items);
        out.put("total", total);
        out.put("page", page);
        out.put("pageSize", pageSize);
        out.put("hasMore", (long) offset + items.size() < total);
        return out;
    }

    private Map<Long, List<Map<String, Object>>> loadPreviewComments(List<TianwenCommunityPost> posts) {
        Map<Long, List<Map<String, Object>>> grouped = new HashMap<>();
        if (posts == null || posts.isEmpty()) {
            return grouped;
        }
        List<Long> postIds = posts.stream()
                .map(TianwenCommunityPost::getId)
                .filter(id -> id != null && id > 0)
                .toList();
        if (postIds.isEmpty()) {
            return grouped;
        }
        List<TianwenCommunityComment> rows =
                communityMapper.selectPreviewCommentsForPosts(postIds, postIds.size() * 3);
        if (rows == null) {
            return grouped;
        }
        for (TianwenCommunityComment c : rows) {
            if (c.getPostId() == null) {
                continue;
            }
            List<Map<String, Object>> bucket = grouped.computeIfAbsent(c.getPostId(), k -> new ArrayList<>());
            if (bucket.size() < 2) {
                bucket.add(toCommentView(c, false));
            }
        }
        return grouped;
    }

    private Set<String> loadUserReactedIds(
            String targetType, TianwenH5User currentUser, List<String> targetIds) {
        if (currentUser == null
                || currentUser.getId() == null
                || targetIds == null
                || targetIds.isEmpty()) {
            return Set.of();
        }
        List<String> reacted = communityMapper.selectUserReactedTargetIds(
                targetType, currentUser.getId(), targetIds);
        return reacted == null ? Set.of() : new HashSet<>(reacted);
    }

    private TianwenCommunityPost requireApprovedPost(Long postId) {
        TianwenCommunityPost post = postId == null ? null : communityMapper.selectPostById(postId);
        if (post == null || !"APPROVED".equals(post.getStatus())) {
            throw new ServiceException("动态不存在或暂不可见", 404);
        }
        return post;
    }

    private TianwenCommunityPost requireAnyPost(Long postId) {
        TianwenCommunityPost post = postId == null ? null : communityMapper.selectPostById(postId);
        if (post == null) {
            throw new ServiceException("动态不存在", 404);
        }
        return post;
    }

    private static String requireMatchId(String matchId) {
        String clean = trim(matchId);
        if (clean.isEmpty() || clean.length() > 64) {
            throw new ServiceException("赛事 ID 不合法");
        }
        return clean;
    }

    private static JSONObject parseMatchSnapshot(String json) {
        String clean = trim(json);
        if (clean.isEmpty()) {
            return null;
        }
        try {
            return JSON.parseObject(clean);
        } catch (Exception e) {
            return null;
        }
    }

    private static String resolveUserDisplayName(TianwenH5User user) {
        String nick = trim(user.getNickname());
        if (!nick.isEmpty()) {
            return nick.length() > 60 ? nick.substring(0, 60) : nick;
        }
        return TianwenOpsAlertService.maskAccount(user.getPhone());
    }

    private static String normalizeTab(String tab) {
        String t = trim(tab).toLowerCase(Locale.ROOT);
        if ("official".equals(t) || "hot".equals(t)) {
            return t;
        }
        return "all";
    }

    private static String normalizeAuthorType(String authorType) {
        String t = trim(authorType).toLowerCase(Locale.ROOT);
        if ("real".equals(t) || "official".equals(t)) {
            return t;
        }
        return "all";
    }

    private static String mapResultType(int status) {
        switch (status) {
            case 1:
                return "win";
            case 2:
                return "loss";
            case 3:
                return "push";
            case 4:
                return "half_win";
            case 5:
                return "half_loss";
            case 9:
                return "obsolete";
            default:
                return "pending";
        }
    }

    private static String mapResultLabel(int status) {
        switch (status) {
            case 1:
                return "全赢命中";
            case 3:
                return "走水";
            case 4:
                return "半赢命中";
            default:
                return "已命中";
        }
    }

    private static boolean parseBool(Object val, boolean fallback) {
        if (val instanceof Boolean b) {
            return b;
        }
        if (val == null) {
            return fallback;
        }
        String s = String.valueOf(val).trim().toLowerCase(Locale.ROOT);
        if ("true".equals(s) || "1".equals(s) || "yes".equals(s) || "on".equals(s)) {
            return true;
        }
        if ("false".equals(s) || "0".equals(s) || "no".equals(s) || "off".equals(s)) {
            return false;
        }
        return fallback;
    }

    private static Long nullableLong(Object val) {
        if (val instanceof Number n) {
            return n.longValue();
        }
        String s = trim(val == null ? null : String.valueOf(val));
        if (s.isEmpty()) {
            return null;
        }
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static long toLong(Object val) {
        if (val instanceof Number n) {
            return n.longValue();
        }
        try {
            return val == null ? 0L : Long.parseLong(String.valueOf(val).trim());
        } catch (Exception e) {
            return 0L;
        }
    }

    private static int toInt(Object val, int fallback) {
        if (val instanceof Number n) {
            return n.intValue();
        }
        try {
            return val == null ? fallback : Integer.parseInt(String.valueOf(val).trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    private static String str(Object val) {
        return val == null ? "" : String.valueOf(val).trim();
    }

    private static String trim(String val) {
        return val == null ? "" : val.trim();
    }
}
