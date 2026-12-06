package com.ruoyi.tianwen.domain;

import java.time.LocalDateTime;

/**
 * 天问体育观赛圈动态实体，对应数据表 {@code tw_community_post}。
 */
public class TianwenCommunityPost {

    /** 动态主键 ID。 */
    private Long id;

    /** 发帖用户 ID（官方战报号固定为 0）。 */
    private Long userId;

    /** 展示作者昵称。 */
    private String authorName;

    /** 展示作者头像 URL。 */
    private String authorAvatar;

    /** 作者徽章类型（USER / OFFICIAL_AI / VERIFIED_USER）。 */
    private String authorBadge;

    /** 是否为官方战报动态（1=是，0=否）。 */
    private Integer isOfficial;

    /** 是否为真实用户发布（1=是，0=否）。 */
    private Integer isRealUser;

    /** 动态类型（USER_POST / MATCH_PREVIEW / MATCH_RECAP）。 */
    private String postType;

    /** 关联赛事 {@code match_id}。 */
    private String matchId;

    /** 关联推荐记录主键 ID。 */
    private String recommendationId;

    /** 服务端固化的真实赛事快照 JSON。 */
    private String matchSnapshotJson;

    /** 动态正文内容。 */
    private String content;

    /** 点赞总数。 */
    private Integer likeCount;

    /** 已审核通过的评论总数。 */
    private Integer commentCount;

    /** 是否置顶（1=置顶，0=普通）。 */
    private Integer isPinned;

    /** 动态审核状态（APPROVED / PENDING / HIDDEN / DELETED）。 */
    private String status;

    /** 业务防重唯一键（如官方战报按日期与赛事生成）。 */
    private String uniqueBizKey;

    /** 创建时间。 */
    private LocalDateTime createdAt;

    /** 更新时间。 */
    private LocalDateTime updatedAt;

    /** 获取动态主键 ID。 */
    public Long getId() {
        return id;
    }

    /** 设置动态主键 ID。 */
    public void setId(Long id) {
        this.id = id;
    }

    /** 获取发帖用户 ID。 */
    public Long getUserId() {
        return userId;
    }

    /** 设置发帖用户 ID。 */
    public void setUserId(Long userId) {
        this.userId = userId;
    }

    /** 获取作者昵称。 */
    public String getAuthorName() {
        return authorName;
    }

    /** 设置作者昵称。 */
    public void setAuthorName(String authorName) {
        this.authorName = authorName;
    }

    /** 获取作者头像地址。 */
    public String getAuthorAvatar() {
        return authorAvatar;
    }

    /** 设置作者头像地址。 */
    public void setAuthorAvatar(String authorAvatar) {
        this.authorAvatar = authorAvatar;
    }

    /** 获取作者徽章标识。 */
    public String getAuthorBadge() {
        return authorBadge;
    }

    /** 设置作者徽章标识。 */
    public void setAuthorBadge(String authorBadge) {
        this.authorBadge = authorBadge;
    }

    /** 获取是否官方战报标记。 */
    public Integer getIsOfficial() {
        return isOfficial;
    }

    /** 设置是否官方战报标记。 */
    public void setIsOfficial(Integer isOfficial) {
        this.isOfficial = isOfficial;
    }

    /** 获取是否真实用户标记。 */
    public Integer getIsRealUser() {
        return isRealUser;
    }

    /** 设置是否真实用户标记。 */
    public void setIsRealUser(Integer isRealUser) {
        this.isRealUser = isRealUser;
    }

    /** 获取动态类型。 */
    public String getPostType() {
        return postType;
    }

    /** 设置动态类型。 */
    public void setPostType(String postType) {
        this.postType = postType;
    }

    /** 获取关联赛事 ID。 */
    public String getMatchId() {
        return matchId;
    }

    /** 设置关联赛事 ID。 */
    public void setMatchId(String matchId) {
        this.matchId = matchId;
    }

    /** 获取关联推荐记录 ID。 */
    public String getRecommendationId() {
        return recommendationId;
    }

    /** 设置关联推荐记录 ID。 */
    public void setRecommendationId(String recommendationId) {
        this.recommendationId = recommendationId;
    }

    /** 获取赛事快照 JSON。 */
    public String getMatchSnapshotJson() {
        return matchSnapshotJson;
    }

    /** 设置赛事快照 JSON。 */
    public void setMatchSnapshotJson(String matchSnapshotJson) {
        this.matchSnapshotJson = matchSnapshotJson;
    }

    /** 获取动态正文。 */
    public String getContent() {
        return content;
    }

    /** 设置动态正文。 */
    public void setContent(String content) {
        this.content = content;
    }

    /** 获取点赞数。 */
    public Integer getLikeCount() {
        return likeCount;
    }

    /** 设置点赞数。 */
    public void setLikeCount(Integer likeCount) {
        this.likeCount = likeCount;
    }

    /** 获取评论数。 */
    public Integer getCommentCount() {
        return commentCount;
    }

    /** 设置评论数。 */
    public void setCommentCount(Integer commentCount) {
        this.commentCount = commentCount;
    }

    /** 获取是否置顶标记。 */
    public Integer getIsPinned() {
        return isPinned;
    }

    /** 设置是否置顶标记。 */
    public void setIsPinned(Integer isPinned) {
        this.isPinned = isPinned;
    }

    /** 获取动态状态。 */
    public String getStatus() {
        return status;
    }

    /** 设置动态状态。 */
    public void setStatus(String status) {
        this.status = status;
    }

    /** 获取业务防重唯一键。 */
    public String getUniqueBizKey() {
        return uniqueBizKey;
    }

    /** 设置业务防重唯一键。 */
    public void setUniqueBizKey(String uniqueBizKey) {
        this.uniqueBizKey = uniqueBizKey;
    }

    /** 获取创建时间。 */
    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    /** 设置创建时间。 */
    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    /** 获取更新时间。 */
    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    /** 设置更新时间。 */
    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
