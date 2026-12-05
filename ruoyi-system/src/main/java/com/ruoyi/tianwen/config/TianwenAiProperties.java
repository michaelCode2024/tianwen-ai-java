package com.ruoyi.tianwen.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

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

    public String resolvedSsoBaseUrl() {
        String env = System.getenv("SSO_BASE_URL");
        String val = (ssoBaseUrl != null && !ssoBaseUrl.isBlank()) ? ssoBaseUrl : (env != null && !env.isBlank() ? env : "https://auth.kitspry.com");
        return val.trim().replaceAll("/+$", "");
    }

    public String resolvedSsoSharedSecret() {
        if (ssoSharedSecret != null && !ssoSharedSecret.isBlank()) {
            return ssoSharedSecret.trim();
        }
        String env = System.getenv("SSO_SHARED_SECRET");
        return env == null ? "" : env.trim();
    }

    public String resolvedAdminKey() {
        if (adminKey != null && !adminKey.isBlank()) {
            return adminKey.trim();
        }
        return exportKey == null ? "" : exportKey.trim();
    }
}
