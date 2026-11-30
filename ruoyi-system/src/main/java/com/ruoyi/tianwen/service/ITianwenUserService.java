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
    TianwenH5User currentUser(String bearerToken);
    Map<String, Object> me(String bearerToken);
    Map<String, Object> checkin(String bearerToken);
    Map<String, Object> unlock(String bearerToken, String recommendationId, String unlockType);
    Map<String, Object> adminUsers(String q, int page, int pageSize);
    Map<String, Object> adminAdjust(Long userId, BigDecimal balanceDelta, Integer freeViewsDelta, String remark, String adminUsername);
    void evictUserCacheById(Long userId);
    Map<String, Object> buildPublicUser(TianwenH5User user);
}
