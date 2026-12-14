package com.ruoyi.tianwen.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "tianwen.pay")
public class TianwenPayProperties {
    private String gatewayBaseUrl = "https://pay.spaceiax.com";
    private String merchantKey = "tianwen_ai";
    private String merchantSecret = "";
    private String notifyUrl = "";
    private String returnUrl = "";
    private String defaultCoin = "USDT";
    private String defaultChain = "arb";
    private int expireSeconds = 1800;

    private String unlockUsdAmount = "1.50";
    private String unlockCnyAmount = "9.90";

    private String pass72hUsdAmount = "1.99";
    private String pass72hCnyAmount = "14.50";
    private int pass72hHours = 72;

    private String monthlyUsdAmount = "9.90";
    private String monthlyCnyAmount = "72.00";
    private int monthlyDays = 30;

    private String weeklyUsdAmount = "9.90";
    private String weeklyCnyAmount = "72.00";
    private int weeklyDays = 30;

    private String quarterlyUsdAmount = "19.90";
    private String quarterlyCnyAmount = "144.00";
    private int quarterlyDays = 90;

    private String yearlyUsdAmount = "39.90";
    private String yearlyCnyAmount = "289.00";
    private int yearlyDays = 365;

    private String vipUsdAmount = "13.90";
    private String vipCnyAmount = "98.00";
    private int vipDays = 30;

    private String svipUsdAmount = "41.90";
    private String svipCnyAmount = "298.00";
    private int svipDays = 30;

    private String supremeUsdAmount = "139.00";
    private String supremeCnyAmount = "998.00";
    private int supremeDays = 30;

    public String getGatewayBaseUrl() { return gatewayBaseUrl; }
    public void setGatewayBaseUrl(String gatewayBaseUrl) { this.gatewayBaseUrl = gatewayBaseUrl; }

    public String getMerchantKey() { return merchantKey; }
    public void setMerchantKey(String merchantKey) { this.merchantKey = merchantKey; }

    public String getMerchantSecret() { return merchantSecret; }
    public void setMerchantSecret(String merchantSecret) { this.merchantSecret = merchantSecret; }

    public String getNotifyUrl() { return notifyUrl; }
    public void setNotifyUrl(String notifyUrl) { this.notifyUrl = notifyUrl; }

    public String getReturnUrl() { return returnUrl; }
    public void setReturnUrl(String returnUrl) { this.returnUrl = returnUrl; }

    public String getDefaultCoin() { return defaultCoin; }
    public void setDefaultCoin(String defaultCoin) { this.defaultCoin = defaultCoin; }

    public String getDefaultChain() { return defaultChain; }
    public void setDefaultChain(String defaultChain) { this.defaultChain = defaultChain; }

    public int getExpireSeconds() { return expireSeconds; }
    public void setExpireSeconds(int expireSeconds) { this.expireSeconds = expireSeconds; }

    public String getUnlockUsdAmount() { return unlockUsdAmount; }
    public void setUnlockUsdAmount(String unlockUsdAmount) { this.unlockUsdAmount = unlockUsdAmount; }

    public String getUnlockCnyAmount() { return unlockCnyAmount; }
    public void setUnlockCnyAmount(String unlockCnyAmount) { this.unlockCnyAmount = unlockCnyAmount; }

    /** 获取免注册 72 小时周末看球口令卡 USD 售价（默认 1.99）。 */
    public String getPass72hUsdAmount() { return pass72hUsdAmount; }
    public void setPass72hUsdAmount(String pass72hUsdAmount) { this.pass72hUsdAmount = pass72hUsdAmount; }

    /** 获取免注册 72 小时周末看球口令卡 CNY 参考价（默认 14.50）。 */
    public String getPass72hCnyAmount() { return pass72hCnyAmount; }
    public void setPass72hCnyAmount(String pass72hCnyAmount) { this.pass72hCnyAmount = pass72hCnyAmount; }

    /** 获取免注册周末看球口令卡有效小时数（默认 72 小时）。 */
    public int getPass72hHours() { return pass72hHours; }
    public void setPass72hHours(int pass72hHours) { this.pass72hHours = pass72hHours; }

    /** 获取月卡全站畅看 USD 售价（默认 9.90）。 */
    public String getMonthlyUsdAmount() { return monthlyUsdAmount; }
    public void setMonthlyUsdAmount(String monthlyUsdAmount) { this.monthlyUsdAmount = monthlyUsdAmount; }

    /** 获取月卡全站畅看 CNY 售价（默认 72.00）。 */
    public String getMonthlyCnyAmount() { return monthlyCnyAmount; }
    public void setMonthlyCnyAmount(String monthlyCnyAmount) { this.monthlyCnyAmount = monthlyCnyAmount; }

    /** 获取月卡有效天数（默认 30 天）。 */
    public int getMonthlyDays() { return monthlyDays; }
    public void setMonthlyDays(int monthlyDays) { this.monthlyDays = monthlyDays; }

    public String getWeeklyUsdAmount() { return weeklyUsdAmount; }
    public void setWeeklyUsdAmount(String weeklyUsdAmount) { this.weeklyUsdAmount = weeklyUsdAmount; }

    public String getWeeklyCnyAmount() { return weeklyCnyAmount; }
    public void setWeeklyCnyAmount(String weeklyCnyAmount) { this.weeklyCnyAmount = weeklyCnyAmount; }

    public int getWeeklyDays() { return weeklyDays; }
    public void setWeeklyDays(int weeklyDays) { this.weeklyDays = weeklyDays; }

    public String getVipUsdAmount() { return vipUsdAmount; }
    public void setVipUsdAmount(String vipUsdAmount) { this.vipUsdAmount = vipUsdAmount; }

    public String getVipCnyAmount() { return vipCnyAmount; }
    public void setVipCnyAmount(String vipCnyAmount) { this.vipCnyAmount = vipCnyAmount; }

    public int getVipDays() { return vipDays; }
    public void setVipDays(int vipDays) { this.vipDays = vipDays; }

    public String getSvipUsdAmount() { return svipUsdAmount; }
    public void setSvipUsdAmount(String svipUsdAmount) { this.svipUsdAmount = svipUsdAmount; }

    public String getSvipCnyAmount() { return svipCnyAmount; }
    public void setSvipCnyAmount(String svipCnyAmount) { this.svipCnyAmount = svipCnyAmount; }

    public int getSvipDays() { return svipDays; }
    public void setSvipDays(int svipDays) { this.svipDays = svipDays; }

    public String getSupremeUsdAmount() { return supremeUsdAmount; }
    public void setSupremeUsdAmount(String supremeUsdAmount) { this.supremeUsdAmount = supremeUsdAmount; }

    public String getSupremeCnyAmount() { return supremeCnyAmount; }
    public void setSupremeCnyAmount(String supremeCnyAmount) { this.supremeCnyAmount = supremeCnyAmount; }

    public int getSupremeDays() { return supremeDays; }
    public void setSupremeDays(int supremeDays) { this.supremeDays = supremeDays; }

    /** 获取季卡全站畅看 USD 售价（默认 20.00）。 */
    public String getQuarterlyUsdAmount() { return quarterlyUsdAmount; }
    public void setQuarterlyUsdAmount(String quarterlyUsdAmount) { this.quarterlyUsdAmount = quarterlyUsdAmount; }

    /** 获取季卡全站畅看 CNY 售价（默认 144.00）。 */
    public String getQuarterlyCnyAmount() { return quarterlyCnyAmount; }
    public void setQuarterlyCnyAmount(String quarterlyCnyAmount) { this.quarterlyCnyAmount = quarterlyCnyAmount; }

    /** 获取季卡有效天数（默认 90 天）。 */
    public int getQuarterlyDays() { return quarterlyDays; }
    public void setQuarterlyDays(int quarterlyDays) { this.quarterlyDays = quarterlyDays; }

    /** 获取年卡全站畅看 USD 售价（默认 50.00）。 */
    public String getYearlyUsdAmount() { return yearlyUsdAmount; }
    public void setYearlyUsdAmount(String yearlyUsdAmount) { this.yearlyUsdAmount = yearlyUsdAmount; }

    /** 获取年卡全站畅看 CNY 售价（默认 360.00）。 */
    public String getYearlyCnyAmount() { return yearlyCnyAmount; }
    public void setYearlyCnyAmount(String yearlyCnyAmount) { this.yearlyCnyAmount = yearlyCnyAmount; }

    /** 获取年卡有效天数（默认 365 天）。 */
    public int getYearlyDays() { return yearlyDays; }
    public void setYearlyDays(int yearlyDays) { this.yearlyDays = yearlyDays; }
}
