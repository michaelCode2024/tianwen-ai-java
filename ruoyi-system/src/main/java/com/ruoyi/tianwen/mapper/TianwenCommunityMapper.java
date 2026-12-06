package com.ruoyi.tianwen.mapper;

import com.ruoyi.tianwen.domain.TianwenCommunityComment;
import com.ruoyi.tianwen.domain.TianwenCommunityPost;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Param;

/**
 * 天问体育观赛圈、评论、阵营投票及运行开关持久化 Mapper 接口。
 */
public interface TianwenCommunityMapper {

    /** 幂等创建观赛圈动态表 {@code tw_community_post}（单语句 DDL）。 */
    void ensurePostTable();

    /** 幂等创建观赛圈评论表 {@code tw_community_comment}（单语句 DDL）。 */
    void ensureCommentTable();

    /** 幂等创建观赛圈互动投票表 {@code tw_community_reaction}（单语句 DDL）。 */
    void ensureReactionTable();

    /** 幂等创建观赛圈配置开关表 {@code tw_community_config}（单语句 DDL）。 */
    void ensureConfigTable();

    /** 查询全部观赛圈配置开关键值对。 */
    List<Map<String, Object>> selectAllConfig();

    /** 仅当配置键不存在时写入默认开关值。 */
    int insertConfigIgnore(@Param("key") String key, @Param("value") String value);

    /** 新增或覆盖指定观赛圈配置开关值。 */
    int upsertConfig(@Param("key") String key, @Param("value") String value);

    /** 分页查询前台可见动态列表。 */
    List<TianwenCommunityPost> selectFeedPosts(@Param("q") Map<String, Object> q);

    /** 统计前台可见动态总数。 */
    long countFeedPosts(@Param("q") Map<String, Object> q);

    /** 分页查询管理端动态列表。 */
    List<TianwenCommunityPost> selectAdminPosts(@Param("q") Map<String, Object> q);

    /** 统计管理端筛选条件下的动态总数。 */
    long countAdminPosts(@Param("q") Map<String, Object> q);

    /** 根据主键查询动态详情。 */
    TianwenCommunityPost selectPostById(@Param("id") Long id);

    /** 插入普通用户动态并回填自增主键。 */
    int insertPost(TianwenCommunityPost post);

    /** 按业务防重键幂等插入官方战报动态。 */
    int insertPostIgnore(TianwenCommunityPost post);

    /** 更新动态审核状态（APPROVED / PENDING / HIDDEN / DELETED）。 */
    int updatePostStatus(@Param("id") Long id, @Param("status") String status);

    /** 更新动态置顶状态（1=置顶，0=取消）。 */
    int updatePostPinned(@Param("id") Long id, @Param("isPinned") Integer isPinned);

    /** 更新动态作者真实用户标识与徽章类型。 */
    int updatePostBadge(
            @Param("id") Long id,
            @Param("isRealUser") Integer isRealUser,
            @Param("authorBadge") String authorBadge);

    /** 根据互动记录实时重算动态点赞数。 */
    int recomputePostLikeCount(@Param("postId") Long postId);

    /** 根据已审核评论行实时重算动态评论数。 */
    int recomputePostCommentCount(@Param("postId") Long postId);

    /** 查询观赛圈动态统计概览。 */
    Map<String, Object> selectOverviewPostStats();

    /** 分页查询动态下已审核通过的评论列表。 */
    List<TianwenCommunityComment> selectApprovedCommentsByPost(
            @Param("postId") Long postId, @Param("offset") int offset, @Param("limit") int limit);

    /** 统计动态下已审核通过的评论总数。 */
    long countApprovedCommentsByPost(@Param("postId") Long postId);

    /** 分页查询赛事讨论区已审核通过的评论列表。 */
    List<TianwenCommunityComment> selectApprovedCommentsByMatch(
            @Param("matchId") String matchId, @Param("offset") int offset, @Param("limit") int limit);

    /** 统计赛事讨论区已审核通过的评论总数。 */
    long countApprovedCommentsByMatch(@Param("matchId") String matchId);

    /** 批量查询动态的最新预览评论列表。 */
    List<TianwenCommunityComment> selectPreviewCommentsForPosts(
            @Param("postIds") List<Long> postIds, @Param("limit") int limit);

    /** 分页查询管理端评论列表。 */
    List<TianwenCommunityComment> selectAdminComments(@Param("q") Map<String, Object> q);

    /** 统计管理端筛选条件下的评论总数。 */
    long countAdminComments(@Param("q") Map<String, Object> q);

    /** 根据主键查询单条评论。 */
    TianwenCommunityComment selectCommentById(@Param("id") Long id);

    /** 插入评论并回填自增主键。 */
    int insertComment(TianwenCommunityComment comment);

    /** 更新评论审核状态（APPROVED / HIDDEN / DELETED）。 */
    int updateCommentStatus(@Param("id") Long id, @Param("status") String status);

    /** 根据互动记录实时重算评论点赞数。 */
    int recomputeCommentLikeCount(@Param("commentId") Long commentId);

    /** 查询观赛圈评论与投票统计概览。 */
    Map<String, Object> selectOverviewCommentAndVoteStats();

    /** 批量查询指定用户已点赞或已投票的目标 ID 集合。 */
    List<String> selectUserReactedTargetIds(
            @Param("targetType") String targetType,
            @Param("userId") Long userId,
            @Param("targetIds") List<String> targetIds);

    /** 查询指定用户对单个目标的互动记录。 */
    Map<String, Object> selectReaction(
            @Param("targetType") String targetType,
            @Param("targetId") String targetId,
            @Param("userId") Long userId);

    /** 幂等写入点赞记录。 */
    int insertReactionIgnore(
            @Param("targetType") String targetType,
            @Param("targetId") String targetId,
            @Param("userId") Long userId,
            @Param("choice") String choice);

    /** 删除点赞或互动记录。 */
    int deleteReaction(
            @Param("targetType") String targetType,
            @Param("targetId") String targetId,
            @Param("userId") Long userId);

    /** 幂等写入或更新单用户单场阵营投票。 */
    int upsertMatchPoll(
            @Param("matchId") String matchId,
            @Param("userId") Long userId,
            @Param("choice") String choice);

    /** 按选项聚合统计赛事阵营票数。 */
    List<Map<String, Object>> countMatchPollByChoice(@Param("matchId") String matchId);

    /** 根据推荐记录主键查询真实赛事行。 */
    Map<String, Object> selectRecommendById(@Param("recId") Long recId);

    /** 根据 {@code match_id} 查询最新有效推荐记录。 */
    Map<String, Object> selectLatestRecommendByMatchId(@Param("matchId") String matchId);

    /** 查询近期开赛或热门赛事简要选项列表。 */
    List<Map<String, Object>> selectMatchOptions(@Param("limit") int limit);

    /** 查询符合每日赛前焦点预告条件的高分主推未开赛赛事。 */
    List<Map<String, Object>> selectOfficialPreviewCandidates(@Param("limit") int limit);

    /** 查询近 24 小时内赛前锁定且已结算命中的官方复盘候选赛事。 */
    List<Map<String, Object>> selectOfficialRecapCandidates(@Param("limit") int limit);
}
