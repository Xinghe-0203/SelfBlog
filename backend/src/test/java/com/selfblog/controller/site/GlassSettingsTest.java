package com.selfblog.controller.site;

import com.selfblog.config.cache.CaffeineCacheConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.CacheManager;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class GlassSettingsTest {
    @Autowired MockMvc mvc;
    @Autowired CacheManager caches;

    @BeforeEach
    @AfterEach
    void clearCache() {
        var settings = caches.getCache(CaffeineCacheConfig.SITE_SETTINGS_CACHE);
        if (settings != null) settings.clear();
    }

    @Test
    void legacySitesKeepClassicDefaultsUntilTheAuthorOptsIn() throws Exception {
        mvc.perform(get("/site/public"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.glassStyle").value("classic"))
                .andExpect(jsonPath("$.data.glassHighlight").value("38"))
                .andExpect(jsonPath("$.data.glassSaturation").value("135"))
                .andExpect(jsonPath("$.data.glassCornerRadius").value("0"));

        save("""
                {"glassStyle":"liquid","glassHighlight":"0","glassSaturation":"180","glassCornerRadius":"6"}
                """);
        mvc.perform(get("/site/public"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.glassStyle").value("liquid"))
                .andExpect(jsonPath("$.data.glassHighlight").value("0"))
                .andExpect(jsonPath("$.data.glassSaturation").value("180"))
                .andExpect(jsonPath("$.data.glassCornerRadius").value("6"))
                .andExpect(jsonPath("$.data.llmApiKey").doesNotExist());

        save("""
                {"glassMode":"off","glassHighlight":100,"glassSaturation":100,"glassCornerRadius":40}
                """);
        mvc.perform(get("/site/public"))
                .andExpect(jsonPath("$.data.glassStyle").value("liquid"))
                .andExpect(jsonPath("$.data.glassMode").value("off"))
                .andExpect(jsonPath("$.data.glassHighlight").value("100"))
                .andExpect(jsonPath("$.data.glassSaturation").value("100"))
                .andExpect(jsonPath("$.data.glassCornerRadius").value("40"));
        save("""
                {"glassStyle":"classic","glassCornerRadius":"0"}
                """);
        mvc.perform(get("/site/public"))
                .andExpect(jsonPath("$.data.glassStyle").value("classic"))
                .andExpect(jsonPath("$.data.glassCornerRadius").value("0"));
    }

    private void save(String payload) throws Exception {
        mvc.perform(put("/admin/site-settings").with(user("author").roles("admin"))
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200));
    }

    @ParameterizedTest
    @CsvSource({"glassStyle,Liquid", "glassStyle,off", "glassHighlight,-1", "glassHighlight,101",
            "glassSaturation,99", "glassSaturation,181", "glassSaturation,1e2", "glassCornerRadius,1",
            "glassCornerRadius,5", "glassCornerRadius,41", "glassCornerRadius,16.5", "glassCornerRadius,12px"})
    void rejectsUnknownStylesAndInvalidNumbers(String key, String value) throws Exception {
        mvc.perform(put("/admin/site-settings").with(user("author").roles("admin"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"" + key + "\":\"" + value + "\"}"))
                .andExpect(status().isBadRequest());
    }
}
