package com.ruoyi.tianwen.config;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 天问 AI 业务与统一管理员 SSO 认证配置属性绑定类。
 */
@Component
@ConfigurationProperties(prefix = "tianwen.ai")
public class TianwenAiProperties {
    private long sessionSeconds = 30L * 24 * 60 * 60;
    private int freeViewCount = 2;
    private int checkinRewardDays = 7;
    private int checkinRewardFreeViews = 0;
    private int checkinRewardPoints = 10;
    private int pointsPerUsd = 100;
    private double maxPointDiscountRatio = 0.50D;
    private double defaultMinRate = 90D;
    private String defaultModel = "jiebao";
    private String paidUnlockAmount = "9.90";
    private boolean allowManualPaidUnlock = false;
    private String paymentNotifySecret = "";
    private String exportKey = "";
    private String adminKey = "";
    private String posterDir = "";
    private int posterKeepDays = 7;
    private String analysisDir = "";
    private int analysisKeepDays = 14;
    private String ssoBaseUrl = "https://auth.kitspry.com";
    private String ssoSharedSecret = "";
    private String adminAllowedEmails = null;

    public long getSessionSeconds(){return sessionSeconds;} public void setSessionSeconds(long v){sessionSeconds=v;}
    public int getFreeViewCount(){return freeViewCount;} public void setFreeViewCount(int v){freeViewCount=v;}
    public int getCheckinRewardDays(){return checkinRewardDays;} public void setCheckinRewardDays(int v){checkinRewardDays=v;}
    public int getCheckinRewardFreeViews(){return checkinRewardFreeViews;} public void setCheckinRewardFreeViews(int v){checkinRewardFreeViews=v;}
    public int getCheckinRewardPoints(){return checkinRewardPoints;} public void setCheckinRewardPoints(int v){checkinRewardPoints=v;}
    public int getPointsPerUsd(){return pointsPerUsd;} public void setPointsPerUsd(int v){pointsPerUsd=v;}
    public double getMaxPointDiscountRatio(){return maxPointDiscountRatio;} public void setMaxPointDiscountRatio(double v){maxPointDiscountRatio=v;}
    public double getDefaultMinRate(){return defaultMinRate;} public void setDefaultMinRate(double v){defaultMinRate=v;}
    public String getDefaultModel(){return defaultModel;} public void setDefaultModel(String v){defaultModel=v;}
    public String getPaidUnlockAmount(){return paidUnlockAmount;} public void setPaidUnlockAmount(String v){paidUnlockAmount=v;}
    public boolean isAllowManualPaidUnlock(){return allowManualPaidUnlock;} public void setAllowManualPaidUnlock(boolean v){allowManualPaidUnlock=v;}
    public String getPaymentNotifySecret(){return paymentNotifySecret;} public void setPaymentNotifySecret(String v){paymentNotifySecret=v;}
    public String getExportKey(){return exportKey;} public void setExportKey(String v){exportKey=v;}
    public String getAdminKey(){return adminKey;} public void setAdminKey(String v){adminKey=v;}
    public String getPosterDir(){return posterDir;} public void setPosterDir(String v){posterDir=v;}
    public int getPosterKeepDays(){return posterKeepDays;} public void setPosterKeepDays(int v){posterKeepDays=v;}
    public String getAnalysisDir(){return analysisDir;} public void setAnalysisDir(String v){analysisDir=v;}
    public int getAnalysisKeepDays(){return analysisKeepDays;} public void setAnalysisKeepDays(int v){analysisKeepDays=v;}
    public String getSsoBaseUrl(){return ssoBaseUrl;} public void setSsoBaseUrl(String v){ssoBaseUrl=v;}
    public String getSsoSharedSecret(){return ssoSharedSecret;} public void setSsoSharedSecret(String v){ssoSharedSecret=v;}
    public String getAdminAllowedEmails(){return adminAllowedEmails;} public void setAdminAllowedEmails(String v){adminAllowedEmails=v;}

    /**
     * 解析统一登录中心基础地址（去除末尾斜杠）。
     *
     * @return 统一登录中心基地址，默认返回 {@code https://auth.kitspry.com}
     */
    public String resolvedSsoBaseUrl() {
        String env = System.getenv("SSO_BASE_URL");
        String val = (ssoBaseUrl != null && !ssoBaseUrl.isBlank()) ? ssoBaseUrl : (env != null && !env.isBlank() ? env : "https://auth.kitspry.com");
        return val.trim().replaceAll("/+$", "");
    }

    /**
     * 解析统一登录中心 HMAC-SHA256 共享密钥。
     *
     * @return 去除首尾空白后的共享密钥，未配置时返回空字符串
     */
    public String resolvedSsoSharedSecret() {
        if (ssoSharedSecret != null && !ssoSharedSecret.isBlank()) {
            return ssoSharedSecret.trim();
        }
        String env = System.getenv("SSO_SHARED_SECRET");
        return env == null ? "" : env.trim();
    }

    /**
     * 解析定时任务数据导出密钥（依次读取 {@code tianwen.ai.export-key} 与环境变量 {@code TIANWEN_EXPORT_KEY}）。
     *
     * @return 去除首尾空白后的导出密钥，未配置时返回空字符串
     */
    public String resolvedExportKey() {
        if (exportKey != null && !exportKey.isBlank()) {
            return exportKey.trim();
        }
        String env = System.getenv("TIANWEN_EXPORT_KEY");
        return env == null ? "" : env.trim();
    }

    /**
     * 解析机器批处理定时任务管理密钥（仅用于非浏览器自动化接口，依次读取配置与 {@code TIANWEN_ADMIN_KEY} 后回退导出密钥）。
     *
     * @return 去除首尾空白后的机器管理密钥，未配置时返回空字符串
     */
    public String resolvedAdminKey() {
        if (adminKey != null && !adminKey.isBlank()) {
            return adminKey.trim();
        }
        String env = System.getenv("TIANWEN_ADMIN_KEY");
        if (env != null && !env.isBlank()) {
            return env.trim();
        }
        return resolvedExportKey();
    }

    /**
     * 解析管理员 Google 账号邮箱白名单集合（统一转为小写并去重）。
     *
     * <p>优先使用配置项 {@code tianwen.ai.admin-allowed-emails}；仅当该字段为 {@code null} 时
     * 回退读取环境变量 {@code ADMIN_ALLOWED_EMAILS}。两者均未配置或为空时返回空集合（默认拒绝）。
     *
     * @return 不可变的管理员邮箱白名单集合
     */
    public Set<String> resolvedAdminAllowedEmails() {
        String raw = adminAllowedEmails != null ? adminAllowedEmails : System.getenv("ADMIN_ALLOWED_EMAILS");
        if (raw == null || raw.isBlank()) {
            return Set.of();
        }
        Set<String> allowed = new LinkedHashSet<>();
        for (String part : raw.split("[,;\\r\\n]+")) {
            String clean = part == null ? "" : part.trim().toLowerCase(Locale.ROOT);
            if (!clean.isEmpty()) {
                allowed.add(clean);
            }
        }
        return Collections.unmodifiableSet(allowed);
    }

    /**
     * 校验给定邮箱是否属于已配置且非空的管理员 Google 白名单。
     *
     * @param email 待校验邮箱地址
     * @return 白名单非空且包含该邮箱（忽略大小写与空白）时返回 {@code true}
     */
    public boolean isAdminEmailAllowed(String email) {
        if (email == null || email.isBlank()) {
            return false;
        }
        Set<String> allowed = resolvedAdminAllowedEmails();
        if (allowed.isEmpty()) {
            return false;
        }
        return allowed.contains(email.trim().toLowerCase(Locale.ROOT));
    }
}
