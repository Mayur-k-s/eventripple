package com.eventripple.hr;

import com.eventripple.producer.config.ProducerProperties;
import com.eventripple.producer.info.controller.AppInfoController;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = AppInfoController.class, excludeAutoConfiguration = SecurityAutoConfiguration.class)
@ContextConfiguration(classes = AppInfoController.class)
@EnableConfigurationProperties(ProducerProperties.class)
@TestPropertySource(properties = {
        "HR_DB_PASSWORD=test-db-password",
        "HR_SERVICE_TOKEN=test-service-token"
})
class HrWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void servesHrStaticPageAndAppInfo() throws Exception {
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(forwardedUrl("index.html"));

        mockMvc.perform(get("/index.html"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(content().string(containsString("id=\"app-title\"")))
                .andExpect(content().string(containsString("id=\"user-role\"")))
                .andExpect(content().string(not(containsString("id=\"leave-actor\""))))
                .andExpect(content().string(containsString("/app.js")));

        mockMvc.perform(get("/styles.css"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/css"))
                .andExpect(content().string(containsString("[hidden]")))
                .andExpect(content().string(containsString("display: none !important")));

        mockMvc.perform(get("/app.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("textContent")))
                .andExpect(content().string(not(containsString("innerHTML"))));

        mockMvc.perform(get("/api/app-info"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("hr"))
                .andExpect(jsonPath("$.displayName").value("HR"));
    }
}
