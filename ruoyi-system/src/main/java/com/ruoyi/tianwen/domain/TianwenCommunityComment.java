package com.ruoyi.tianwen.domain;

import java.time.LocalDateTime;

/**
 * 天问体育观赛圈与赛事讨论评论实体，对应数据表 {@code tw_community_comment}。
 */
public class TianwenCommunityComment {

    /** 评论主键 ID。 */
    private Long id;

    /** 评论挂载目标类型（POST / MATCH）。 */
    private String targetType;

    /** 所属动态 ID（当 {@code targetType=POST} 时有效）。 */
    private Long postId;

    /** 所属赛事 ID（当 {@code targetType=MATCH} 时有效）。 */
    private String matchId;

    /** 评论发表者用户 ID。 */
    private Long userId;

    /** 评论者展示昵称。 */
    private String authorName;

    /** 评论者头像 URL。 */
    private String authorAvatar;

    /** 父评论 ID（回复另一条评论时非空）。 */
    private Long parentId;

    /** 被回复者展示昵称。 */
    private String replyToName;

    /** 评论正文内容（最多 1000 字符）。 */
    private String content;

    /** 评论点赞总数。 */
    private Integer likeCount;

    /** 是否为真实用户评论（1=是，0=否）。 */
    private Integer isRealUser;

    /** 评论审核状态（APPROVED / HIDDEN / DELETED）。 */
    private String status;

    /** 创建时间。 */
    private LocalDateTime createdAt;

    /** 获取评论主键 ID。 */
    public Long getId() {
        return id;
    }

    /** 设置评论主键 ID。 */
    public void setId(Long id) {
        this.id = id;
    }

    /** 获取挂载目标类型。 */
    public String getTargetType() {
        return targetType;
    }

    /** 设置挂载目标类型。 */
    public void setTargetType(String targetType) {
        this.targetType = targetType;
    }

    /** 获取所属动态 ID。 */
    public Long getPostId() {
        return postId;
    }

    /** 设置所属动态 ID。 */
    public void setPostId(Long postId) {
        this.postId = postId;
    }

    /** 获取所属赛事 ID。 */
    public String getMatchId() {
        return matchId;
    }

    /** 设置所属赛事 ID。 */
    public void setMatchId(String matchId) {
        this.matchId = matchId;
    }

    /** 获取评论者用户 ID。 */
    public Long getUserId() {
        return userId;
    }

    /** 设置评论者用户 ID。 */
    public void setUserId(Long userId) {
        this.userId = userId;
    }

    /** 获取评论者昵称。 */
    public String getAuthorName() {
        return authorName;
    }

    /** 设置评论者昵称。 */
    public void setAuthorName(String authorName) {
        this.authorName = authorName;
    }

    /** 获取评论者头像 URL。 */
    public String getAuthorAvatar() {
        return authorAvatar;
    }

    /** 设置评论者头像 URL。 */
    public void setAuthorAvatar(String authorAvatar) {
        this.authorAvatar = authorAvatar;
    }

    /** 获取父评论 ID。 */
    public Long getParentId() {
        return parentId;
    }

    /** 设置父评论 ID。 */
    public void setParentId(Long parentId) {
        this.parentId = parentId;
    }

    /** 获取被回复人昵称。 */
    public String getReplyToName() {
        return replyToName;
    }

    /** 设置被回复人昵称。 */
    public void setReplyToName(String replyToName) {
        this.replyToName = replyToName;
    }

    /** 获取评论正文。 */
    public String getContent() {
        return content;
    }

    /** 设置评论正文。 */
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

    /** 获取是否真实用户标记。 */
    public Integer getIsRealUser() {
        return isRealUser;
    }

    /** 设置是否真实用户标记。 */
    public void setIsRealUser(Integer isRealUser) {
        this.isRealUser = isRealUser;
    }

    /** 获取审核状态。 */
    public String getStatus() {
        return status;
    }

    /** 设置审核状态。 */
    public void setStatus(String status) {
        this.status = status;
    }

    /** 获取创建时间。 */
    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    /** 设置创建时间。 */
    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
