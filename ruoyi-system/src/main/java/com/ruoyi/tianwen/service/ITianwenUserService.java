package com.ruoyi.tianwen.service;

import com.ruoyi.tianwen.domain.TianwenH5User;
import java.math.BigDecimal;
import java.util.Map;

public interface ITianwenUserService {
    Map<String, Object> register(String phone, String password);
    Map<String, Object> login(String phone, String password);
    Map<String, Object> loginOrRegisterByGoogle(String email);
    /** 通过 Google 邮箱登录或注册，并同步保存 Google 昵称与头像地址。 */
    Map<String, Object> loginOrRegisterByGoogle(String email, String nickname, String avatar);
    /** 仅当 Google 邮箱对应账号已存在时签发登录态，未注册时不自动建号。 */
    Map<String, Object> loginExistingByGoogle(String email, String nickname, String avatar);
    TianwenH5User currentUser(String bearerToken);
    Map<String, Object> me(String bearerToken);
    Map<String, Object> checkin(String bearerToken);
    Map<String, Object> unlock(String bearerToken, String recommendationId, String unlockType);
    /** 更新或首次设置独立登录密码（Google SSO 用户首次设置可免填旧密码）。 */
    Map<String, Object> updatePassword(String bearerToken, String oldPassword, String newPassword);
    /** 查询当前用户的已解锁赛事历史记录列表。 */
    Map<String, Object> unlockedHistory(String bearerToken, int limit);
    Map<String, Object> adminUsers(String q, int page, int pageSize);
    Map<String, Object> adminAdjust(Long userId, BigDecimal balanceDelta, Integer freeViewsDelta, String remark, String adminUsername);
    void evictUserCacheById(Long userId);
    Map<String, Object> buildPublicUser(TianwenH5User user);
}
