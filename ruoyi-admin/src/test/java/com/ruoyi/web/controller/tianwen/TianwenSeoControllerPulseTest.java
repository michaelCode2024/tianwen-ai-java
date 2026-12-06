package com.ruoyi.web.controller.tianwen;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ruoyi.tianwen.service.ITianwenAnalyticsService;
import com.ruoyi.tianwen.service.ITianwenRecommendationService;
import java.util.Collections;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 天问体育公开 SEO 直出页面 Pulse SDK 接入、防重采集及 6 语种页脚隐私声明单元测试。
 */
class TianwenSeoControllerPulseTest {

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        ITianwenRecommendationService recSvc = mock(ITianwenRecommendationService.class);
        ITianwenAnalyticsService analyticsSvc = mock(ITianwenAnalyticsService.class);
        when(recSvc.homeLatest(any(), any())).thenReturn(Map.of("items", Collections.emptyList()));
        when(recSvc.list(any(), any())).thenReturn(Map.of("items", Collections.emptyList()));
        when(analyticsSvc.performance(any())).thenReturn(Map.of(
                "overview", Map.of("settled", 10, "hit", 7, "hit_rate", 70.0),
                "modelStats", Collections.emptyList()));
        TianwenSeoController controller = new TianwenSeoController(recSvc, analyticsSvc);
        mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @Test
    void seoPages_useUnifiedPulseSdkWithoutInlineLifecycleLoops_andIncludePrivacyNotice() throws Exception {
        MvcResult enRes = mockMvc.perform(get("/predictions/methodology/"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("https://kitspry.com/api/pulse/sdk.js")))
                .andExpect(content().string(containsString("Privacy &amp; Analytics:")))
                .andExpect(content().string(not(containsString("/api/pulse/collect"))))
                .andExpect(content().string(not(containsString("sendPulse('heartbeat'"))))
                .andReturn();

        String enHtml = enRes.getResponse().getContentAsString();
        assertFalse(enHtml.contains("隐私与统计说明"), "English SSR page must use English privacy notice");
        assertFalse(enHtml.contains("免责声明"), "English SSR page must use English disclaimer");

        MvcResult zhRes = mockMvc.perform(get("/zh/predictions/methodology/"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("https://kitspry.com/api/pulse/sdk.js")))
                .andExpect(content().string(containsString("隐私与统计说明")))
                .andReturn();
        assertTrue(zhRes.getResponse().getContentAsString().contains("KitSpryPulse.track"));

        for (String lang : new String[] {"es", "ja", "ko", "pt"}) {
            MvcResult res = mockMvc.perform(get("/" + lang + "/predictions/methodology/"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("class=\"privacy-note\"")))
                    .andExpect(content().string(containsString("https://kitspry.com/api/pulse/sdk.js")))
                    .andReturn();
            String body = res.getResponse().getContentAsString();
            assertFalse(
                    body.contains("隐私与统计说明") || body.contains("免责声明"),
                    "Localized non-ZH SSR page /" + lang + " must not leak Chinese privacy or disclaimer copy");
        }
    }
}
