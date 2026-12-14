package com.ruoyi.tianwen.service.impl;

import com.ruoyi.tianwen.config.TianwenAiProperties;
import com.ruoyi.tianwen.domain.*;
import com.ruoyi.tianwen.service.ITianwenAccessPolicyService;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class TianwenAccessPolicyServiceImpl implements ITianwenAccessPolicyService {
  private static final Set<String> SETTLED = Set.of("1", "2", "3", "4", "5");

  @Autowired(required = false)
  private TianwenAiProperties properties;

  /**
   * 判断当前用户是否属于谷歌白名单账号；白名单账号默认享有最高级全站免费畅看权益。
   *
   * @param u H5 用户实体
   * @return 命中白名单时返回 {@code true}
   */
  private boolean isWhitelisted(TianwenH5User u) {
    return properties != null && u != null && properties.isAdminEmailAllowed(u.getPhone());
  }

  public TianwenAccessResult check(TianwenH5User user, Map<String, Object> rec, boolean unlocked) {
    String status = text(rec.get("result_status")), latest = def(rec.get("is_latest"), "1");
    BigDecimal rate = decimal(rec.get("rate"));
    if (isWhitelisted(user)) {
      return allow("whitelist_vip", "白名单顶配全站畅看", user, TianwenVipLevel.SUPREME, true, null, rate);
    }
    if (TianwenPassContext.hasValidPass()) {
      return allow("pass_code", "看球口令全站畅看", user, TianwenVipLevel.SUPREME, true, null, rate);
    }
    TianwenVipLevel raw = TianwenVipLevel.of(user == null ? null : user.getVipLevel());
    boolean active = isVipActive(user);
    TianwenVipLevel level = active ? raw : TianwenVipLevel.NORMAL;
    if (SETTLED.contains(status))
      return allow("settled_public", "已结算推荐公开查看", user, level, active, null, rate);
    if ("9".equals(status))
      return allow("history_public", "历史推荐公开查看", user, level, active, null, rate);
    if (Boolean.TRUE.equals(rec.get("dailyFree")))
      return allow("daily_free", "每日公开免费场", user, level, active, null, rate);
    if (unlocked) return allow("manual_unlock", "本场已单独解锁", user, level, active, null, rate);
    // 任意未过期付费会员等级（含历史 VIP/SVIP/至尊）均平滑享全站全分数段畅看权限
    if (level != TianwenVipLevel.NORMAL)
      return allow("all_access_vip", "会员全站推荐直接查看", user, level, true, null, rate);
    return new TianwenAccessResult(
        false,
        "unlock_required",
        "当前推荐需要解锁或开通会员",
        level,
        active,
        TianwenVipLevel.requiredForRate(rate),
        rate,
        user == null ? null : user.getVipExpireAt());
  }

  private boolean isVipActive(TianwenH5User u) {
    if (u == null) return false;
    if (isWhitelisted(u)) return true;
    if (TianwenVipLevel.of(u.getVipLevel()) == TianwenVipLevel.NORMAL) return false;
    LocalDateTime e = u.getVipExpireAt();
    return e == null || e.isAfter(LocalDateTime.now());
  }

  private TianwenAccessResult allow(
      String t,
      String r,
      TianwenH5User u,
      TianwenVipLevel l,
      boolean a,
      TianwenVipLevel req,
      BigDecimal rate) {
    return new TianwenAccessResult(
        true, t, r, l, a, req, rate, u == null ? null : u.getVipExpireAt());
  }

  private BigDecimal decimal(Object v) {
    try {
      return v == null ? null : new BigDecimal(String.valueOf(v));
    } catch (Exception e) {
      return null;
    }
  }

  private String text(Object v) {
    return v == null ? "" : String.valueOf(v);
  }

  private String def(Object v, String d) {
    String s = text(v);
    return s.isEmpty() ? d : s;
  }
}
