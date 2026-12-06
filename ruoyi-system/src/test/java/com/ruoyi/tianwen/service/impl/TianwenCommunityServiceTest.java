package com.ruoyi.tianwen.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.tianwen.domain.TianwenCommunityComment;
import com.ruoyi.tianwen.domain.TianwenCommunityPost;
import com.ruoyi.tianwen.domain.TianwenH5User;
import com.ruoyi.tianwen.mapper.TianwenCommunityMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

/**
 * 天问体育观赛圈动态、阵营投票、评论审核重算、官方战报幂等及 Telegram 通知单元测试。
 */
class TianwenCommunityServiceTest {

    private static final Executor DIRECT_EXECUTOR = Runnable::run;

    private TianwenCommunityMapper communityMapper;
    private TianwenOpsAlertService opsAlertService;
    private TianwenCommunityService communityService;
    private TianwenH5User sampleUser;

    @BeforeEach
    void setUp() {
        communityMapper = mock(TianwenCommunityMapper.class);
        opsAlertService = mock(TianwenOpsAlertService.class);
        communityService = new TianwenCommunityService(communityMapper, opsAlertService);

        when(communityMapper.selectAllConfig()).thenReturn(List.of());

        sampleUser = new TianwenH5User();
        sampleUser.setId(101L);
        sampleUser.setPhone("13800138000");
        sampleUser.setNickname("球友小陈");
        sampleUser.setAvatar("https://sports.kitspry.com/avatar/101.png");
    }

    @Test
    void voteMatchPoll_deduplicatesVotesRejectsInvalidChoiceAndRecomputesPercentages() {
        // 未登录用户禁止投票并抛出 401
        ServiceException unauthEx = assertThrows(
                ServiceException.class,
                () -> communityService.voteMatchPoll(null, "m-1001", "HOME"));
        assertEquals(401, unauthEx.getCode());

        // 非法阵营选项拦截
        assertThrows(
                ServiceException.class,
                () -> communityService.voteMatchPoll(sampleUser, "m-1001", "INVALID"));

        // 模拟单场赛事聚合投票：HOME=2, DRAW=1, AWAY=1（总计 4 票 -> 50% / 25% / 25%）
        when(communityMapper.countMatchPollByChoice("m-1001")).thenReturn(List.of(
                Map.of("choice", "HOME", "cnt", 2L),
                Map.of("choice", "DRAW", "cnt", 1L),
                Map.of("choice", "AWAY", "cnt", 1L)));
        when(communityMapper.selectReaction("MATCH_POLL", "m-1001", 101L))
                .thenReturn(Map.of("choice", "HOME"));

        Map<String, Object> firstVote = communityService.voteMatchPoll(sampleUser, "m-1001", "home");
        verify(communityMapper).upsertMatchPoll("m-1001", 101L, "HOME");
        verify(opsAlertService).notifyCommunityUserActivity(
                eq("阵营投票"), eq(sampleUser), contains("m-1001"), eq(""));
        assertEquals(200, firstVote.get("code"));
        assertEquals("m-1001", firstVote.get("matchId"));
        assertEquals(2L, firstVote.get("homeVotes"));
        assertEquals(1L, firstVote.get("drawVotes"));
        assertEquals(1L, firstVote.get("awayVotes"));
        assertEquals(4L, firstVote.get("totalVotes"));
        assertEquals(50, firstVote.get("homePct"));
        assertEquals(25, firstVote.get("drawPct"));
        assertEquals(25, firstVote.get("awayPct"));
        assertEquals("HOME", firstVote.get("myChoice"));

        // 同一用户改投 AWAY，总票数仍为 4（通过 ON DUPLICATE KEY UPDATE 幂等覆盖），比例重算为 25% / 25% / 50%
        when(communityMapper.countMatchPollByChoice("m-1001")).thenReturn(List.of(
                Map.of("choice", "HOME", "cnt", 1L),
                Map.of("choice", "DRAW", "cnt", 1L),
                Map.of("choice", "AWAY", "cnt", 2L)));
        when(communityMapper.selectReaction("MATCH_POLL", "m-1001", 101L))
                .thenReturn(Map.of("choice", "AWAY"));

        Map<String, Object> changedVote = communityService.voteMatchPoll(sampleUser, "m-1001", "AWAY");
        verify(communityMapper).upsertMatchPoll("m-1001", 101L, "AWAY");
        assertEquals(4L, changedVote.get("totalVotes"));
        assertEquals(25, changedVote.get("homePct"));
        assertEquals(25, changedVote.get("drawPct"));
        assertEquals(50, changedVote.get("awayPct"));
        assertEquals("AWAY", changedVote.get("myChoice"));
    }

    @Test
    void createPost_withMatchIdOnlyBackfillsLatestRecommendationIdAndPersistsSnapshot() {
        Map<String, Object> latestRow = new LinkedHashMap<>();
        latestRow.put("id", 98765L);
        latestRow.put("match_id", "m-2002");
        latestRow.put("sport", "football");
        latestRow.put("league_name", "英超");
        latestRow.put("home_team", "阿森纳");
        latestRow.put("guest_team", "切尔西");
        latestRow.put("match_time", "2026-12-06 23:30:00");
        latestRow.put("rate", 92);
        latestRow.put("result_status", 0);
        latestRow.put("market", "让球");
        latestRow.put("direction", "主胜");

        when(communityMapper.selectLatestRecommendByMatchId("m-2002")).thenReturn(latestRow);
        when(communityMapper.insertPost(any(TianwenCommunityPost.class))).thenAnswer(inv -> {
            TianwenCommunityPost p = inv.getArgument(0);
            p.setId(501L);
            return 1;
        });
        when(communityMapper.selectPostById(501L)).thenAnswer(inv -> {
            TianwenCommunityPost p = new TianwenCommunityPost();
            p.setId(501L);
            p.setUserId(101L);
            p.setAuthorName("球友小陈");
            p.setAuthorBadge("USER");
            p.setIsOfficial(0);
            p.setIsRealUser(1);
            p.setPostType("USER_POST");
            p.setMatchId("m-2002");
            p.setRecommendationId("98765");
            p.setMatchSnapshotJson("{\"matchId\":\"m-2002\",\"recommendationId\":\"98765\"}");
            p.setContent("阿森纳主场控球优势明显");
            p.setStatus("APPROVED");
            return p;
        });

        Map<String, Object> body = Map.of(
                "content", "阿森纳主场控球优势明显",
                "matchId", "m-2002");
        Map<String, Object> resp = communityService.createPost(sampleUser, body);

        ArgumentCaptor<TianwenCommunityPost> captor = ArgumentCaptor.forClass(TianwenCommunityPost.class);
        verify(communityMapper).insertPost(captor.capture());
        TianwenCommunityPost inserted = captor.getValue();

        assertEquals("m-2002", inserted.getMatchId());
        assertEquals("98765", inserted.getRecommendationId());
        assertNotNull(inserted.getMatchSnapshotJson());
        assertTrue(inserted.getMatchSnapshotJson().contains("\"recommendationId\":\"98765\""));
        assertTrue(inserted.getMatchSnapshotJson().contains("\"homeTeam\":\"阿森纳\""));
        assertEquals("APPROVED", inserted.getStatus());

        assertEquals(200, resp.get("code"));
        assertEquals(Boolean.FALSE, resp.get("pendingAudit"));
        verify(opsAlertService).notifyCommunityUserActivity(
                eq("观赛圈发帖"), eq(sampleUser), contains("阿森纳 vs 切尔西"), eq("阿森纳主场控球优势明显"));

        // 传入不存在的 matchId 应抛出异常阻止伪造赛事卡片
        when(communityMapper.selectLatestRecommendByMatchId("m-missing")).thenReturn(null);
        assertThrows(
                ServiceException.class,
                () -> communityService.createPost(sampleUser, Map.of("content", "无效赛事动态", "matchId", "m-missing")));
    }

    @Test
    void likesAndCommentModeration_recomputeTransactionalCountsOnApproveHideAndDelete() {
        TianwenCommunityPost post = new TianwenCommunityPost();
        post.setId(88L);
        post.setStatus("APPROVED");
        post.setLikeCount(0);
        post.setCommentCount(0);

        AtomicInteger postLikeCounter = new AtomicInteger(0);
        when(communityMapper.selectPostById(88L)).thenAnswer(inv -> {
            TianwenCommunityPost copy = new TianwenCommunityPost();
            copy.setId(88L);
            copy.setStatus("APPROVED");
            copy.setLikeCount(postLikeCounter.get());
            copy.setCommentCount(post.getCommentCount());
            return copy;
        });

        // 1. 首次点赞写入 POST_LIKE 并重算 likeCount = 1
        when(communityMapper.selectReaction("POST_LIKE", "88", 101L)).thenReturn(null);
        when(communityMapper.recomputePostLikeCount(88L)).thenAnswer(inv -> {
            postLikeCounter.set(1);
            return 1;
        });
        Map<String, Object> likedRes = communityService.togglePostLike(sampleUser, 88L);
        verify(communityMapper).insertReactionIgnore("POST_LIKE", "88", 101L, "LIKE");
        assertEquals(Boolean.TRUE, likedRes.get("liked"));
        assertEquals(1, likedRes.get("likeCount"));

        // 2. 再次点赞删除 POST_LIKE 并重算 likeCount = 0
        when(communityMapper.selectReaction("POST_LIKE", "88", 101L)).thenReturn(Map.of("id", 1L));
        when(communityMapper.recomputePostLikeCount(88L)).thenAnswer(inv -> {
            postLikeCounter.set(0);
            return 1;
        });
        Map<String, Object> unlikedRes = communityService.togglePostLike(sampleUser, 88L);
        verify(communityMapper).deleteReaction("POST_LIKE", "88", 101L);
        assertEquals(Boolean.FALSE, unlikedRes.get("liked"));
        assertEquals(0, unlikedRes.get("likeCount"));

        // 3. 发表动态评论并实时重算 post.commentCount
        when(communityMapper.insertComment(any(TianwenCommunityComment.class))).thenAnswer(inv -> {
            TianwenCommunityComment c = inv.getArgument(0);
            c.setId(301L);
            return 1;
        });
        when(communityMapper.recomputePostCommentCount(88L)).thenAnswer(inv -> {
            post.setCommentCount(1);
            return 1;
        });
        Map<String, Object> cmtRes = communityService.createPostComment(
                sampleUser, 88L, Map.of("content", "这场定位球防守需要注意"));
        assertEquals(200, cmtRes.get("code"));
        assertEquals(1, cmtRes.get("commentCount"));
        verify(opsAlertService).notifyCommunityUserActivity(
                eq("观赛圈评论"), eq(sampleUser), eq("动态 #88"), eq("这场定位球防守需要注意"));

        // 4. 管理端对评论执行 HIDE / DELETE / APPROVE 后必须同步重算所属动态的 APPROVED 评论数
        TianwenCommunityComment storedCmt = new TianwenCommunityComment();
        storedCmt.setId(301L);
        storedCmt.setTargetType("POST");
        storedCmt.setPostId(88L);
        storedCmt.setStatus("APPROVED");
        storedCmt.setContent("这场定位球防守需要注意");
        when(communityMapper.selectCommentById(301L)).thenReturn(storedCmt);

        communityService.moderateComment(301L, "HIDE");
        verify(communityMapper).updateCommentStatus(301L, "HIDDEN");

        communityService.moderateComment(301L, "DELETE");
        verify(communityMapper).updateCommentStatus(301L, "DELETED");

        communityService.moderateComment(301L, "APPROVE");
        verify(communityMapper).updateCommentStatus(301L, "APPROVED");

        // 创建 1 次 + HIDE + DELETE + APPROVE 共调用 4 次重算
        verify(communityMapper, times(4)).recomputePostCommentCount(88L);

        // 不存在的评论审核应返回 404
        when(communityMapper.selectCommentById(999L)).thenReturn(null);
        ServiceException notFoundEx = assertThrows(
                ServiceException.class,
                () -> communityService.moderateComment(999L, "HIDE"));
        assertEquals(404, notFoundEx.getCode());
    }

    @Test
    void generateOfficialReports_handlesPreviewRecapAndUniqueBizKeyIdempotency() {
        Map<String, Object> previewRow = new LinkedHashMap<>();
        previewRow.put("id", 7001L);
        previewRow.put("match_id", "m-preview-1");
        previewRow.put("sport", "football");
        previewRow.put("league_name", "欧冠");
        previewRow.put("home_team", "皇马");
        previewRow.put("guest_team", "拜仁");
        previewRow.put("match_time", "2026-12-07 04:00:00");
        previewRow.put("rate", 94);
        previewRow.put("result_status", 0);

        Map<String, Object> recapRow = new LinkedHashMap<>();
        recapRow.put("id", 7002L);
        recapRow.put("match_id", "m-recap-1");
        recapRow.put("sport", "football");
        recapRow.put("league_name", "英超");
        recapRow.put("home_team", "利物浦");
        recapRow.put("guest_team", "曼城");
        recapRow.put("match_time", "2026-12-06 00:30:00");
        recapRow.put("rate", 91);
        recapRow.put("result_status", 1);
        recapRow.put("final_home_score", 2);
        recapRow.put("final_guest_score", 1);

        when(communityMapper.selectOfficialPreviewCandidates(anyInt())).thenReturn(List.of(previewRow));
        when(communityMapper.selectOfficialRecapCandidates(anyInt())).thenReturn(List.of(recapRow));

        // 首次生成：均成功插入并触发两次官方战报 TG 通知
        when(communityMapper.insertPostIgnore(any(TianwenCommunityPost.class))).thenReturn(1);

        Map<String, Object> firstRun = communityService.generateOfficialReports("both");
        assertEquals(200, firstRun.get("code"));
        assertEquals(2, firstRun.get("createdCount"));
        assertEquals(0, firstRun.get("skippedCount"));

        ArgumentCaptor<TianwenCommunityPost> postCaptor = ArgumentCaptor.forClass(TianwenCommunityPost.class);
        verify(communityMapper, times(2)).insertPostIgnore(postCaptor.capture());
        List<TianwenCommunityPost> generatedPosts = postCaptor.getAllValues();

        TianwenCommunityPost previewPost = generatedPosts.get(0);
        assertEquals("MATCH_PREVIEW", previewPost.getPostType());
        assertEquals("OFFICIAL_AI", previewPost.getAuthorBadge());
        assertEquals(1, previewPost.getIsOfficial());
        assertEquals(0, previewPost.getIsRealUser());
        assertTrue(previewPost.getUniqueBizKey().startsWith("preview:"));
        assertTrue(previewPost.getUniqueBizKey().endsWith(":m-preview-1"));
        assertTrue(previewPost.getContent().contains("仅供参考统计"));

        TianwenCommunityPost recapPost = generatedPosts.get(1);
        assertEquals("MATCH_RECAP", recapPost.getPostType());
        assertTrue(recapPost.getUniqueBizKey().startsWith("recap:"));
        assertTrue(recapPost.getUniqueBizKey().endsWith(":m-recap-1"));
        assertTrue(recapPost.getContent().contains("2-1"));
        assertTrue(recapPost.getContent().contains("仅供参考统计"));

        verify(opsAlertService, times(2)).notifyCommunityOfficialPost(any(TianwenCommunityPost.class));

        // 幂等重复触发：1 条返回 0（INSERT IGNORE 跳过），1 条抛 DuplicateKeyException（兜底捕获跳过），均不抛异常且不再重复推 TG
        when(communityMapper.insertPostIgnore(any(TianwenCommunityPost.class)))
                .thenReturn(0)
                .thenThrow(new DuplicateKeyException("Duplicate entry for unique_biz_key"));

        Map<String, Object> secondRun = communityService.generateOfficialReports("both");
        assertEquals(200, secondRun.get("code"));
        assertEquals(0, secondRun.get("createdCount"));
        assertEquals(2, secondRun.get("skippedCount"));
        verify(opsAlertService, times(2)).notifyCommunityOfficialPost(any(TianwenCommunityPost.class));
    }

    @Test
    void telegramNotifications_distinguishUserActivityFromOfficialPostsAndMaskPii() throws IOException {
        List<JSONObject> receivedPayloads = Collections.synchronizedList(new ArrayList<>());
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/portal/ops-alert", exchange -> {
            byte[] bodyBytes = exchange.getRequestBody().readAllBytes();
            receivedPayloads.add(JSON.parseObject(new String(bodyBytes, StandardCharsets.UTF_8)));
            byte[] resp = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, resp.length);
            exchange.getResponseBody().write(resp);
            exchange.close();
        });
        server.start();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            TianwenOpsAlertService realAlertSvc = new TianwenOpsAlertService(
                    baseUrl,
                    "community-test-secret",
                    "",
                    "",
                    "https://sports.kitspry.com/tianwen-admin.html",
                    null,
                    DIRECT_EXECUTOR);

            // 1. 真实用户观赛圈互动通知：必须包含 [真实用户互动] 前缀且隐藏明文手机号
            realAlertSvc.notifyCommunityUserActivity(
                    "观赛圈发帖",
                    sampleUser,
                    "英超 · 阿森纳 vs 切尔西",
                    "看好主队小胜一球");

            // 2. 官方战报动态通知：必须包含 [官方战报/AI观察员] 前缀与 [官方动态] 横幅
            TianwenCommunityPost officialPost = new TianwenCommunityPost();
            officialPost.setId(601L);
            officialPost.setPostType("MATCH_RECAP");
            officialPost.setMatchId("m-recap-601");
            officialPost.setUniqueBizKey("recap:2026-12-06:m-recap-601");
            officialPost.setContent("【完场战报复盘】英超｜利物浦 vs 曼城 终场比分 2-1，赛前模型方向评估：全赢命中。");
            realAlertSvc.notifyCommunityOfficialPost(officialPost);

            assertEquals(2, receivedPayloads.size());

            JSONObject userAlert = receivedPayloads.get(0);
            assertTrue(userAlert.getString("title").contains("[真实用户互动]"));
            assertTrue(userAlert.getString("banner").startsWith("[真实用户互动]"));
            String userLines = userAlert.getJSONArray("lines").toJavaList(String.class).toString();
            assertTrue(userLines.contains("138****8000"));
            assertFalse(userLines.contains("13800138000"));
            assertTrue(userLines.contains("看好主队小胜一球"));

            JSONObject officialAlert = receivedPayloads.get(1);
            assertTrue(officialAlert.getString("title").contains("[官方战报/AI观察员]"));
            assertTrue(officialAlert.getString("banner").startsWith("[官方动态]"));
            String officialLines = officialAlert.getJSONArray("lines").toJavaList(String.class).toString();
            assertTrue(officialLines.contains("官方战报 / AI观察员"));
            assertTrue(officialLines.contains("m-recap-601"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void getMatchComments_exposesEnabledFlagFromCommunityAndCommentConfig() {
        when(communityMapper.selectApprovedCommentsByMatch("m-cfg-1", 0, 30)).thenReturn(List.of());
        when(communityMapper.countApprovedCommentsByMatch("m-cfg-1")).thenReturn(0L);

        // 1. 默认均开启时 enabled 必须返回 true
        when(communityMapper.selectAllConfig()).thenReturn(List.of(
                Map.of("config_key", "communityEnabled", "config_value", "true"),
                Map.of("config_key", "commentEnabled", "config_value", "true")));
        Map<String, Object> enabledResp = communityService.getMatchComments("m-cfg-1", 1, 30, sampleUser);
        assertEquals(200, enabledResp.get("code"));
        assertEquals(Boolean.TRUE, enabledResp.get("enabled"));

        // 2. commentEnabled 为 false 时 enabled 必须返回 false
        when(communityMapper.selectAllConfig()).thenReturn(List.of(
                Map.of("config_key", "communityEnabled", "config_value", "true"),
                Map.of("config_key", "commentEnabled", "config_value", "false")));
        Map<String, Object> commentDisabledResp = communityService.getMatchComments("m-cfg-1", 1, 30, sampleUser);
        assertEquals(Boolean.FALSE, commentDisabledResp.get("enabled"));

        // 3. communityEnabled 为 false 时即便 commentEnabled 为 true，enabled 也必须返回 false
        when(communityMapper.selectAllConfig()).thenReturn(List.of(
                Map.of("config_key", "communityEnabled", "config_value", "false"),
                Map.of("config_key", "commentEnabled", "config_value", "true")));
        Map<String, Object> communityDisabledResp = communityService.getMatchComments("m-cfg-1", 1, 30, sampleUser);
        assertEquals(Boolean.FALSE, communityDisabledResp.get("enabled"));
    }
}
