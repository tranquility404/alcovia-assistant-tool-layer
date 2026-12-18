package com.alcovia.tools;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "alcovia.actions-log-path=target/test-actions-sample.jsonl")
class SampleCallsTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void resetState() throws Exception {
        mockMvc.perform(post("/reset")).andExpect(status().isOk());
    }

    @Test
    void matchesAllSampleCallsExactly() throws Exception {
        JsonNode samples = objectMapper.readTree(Files.readString(Path.of("data/sample_calls.json")));
        for (JsonNode sample : samples) {
            String tool = sample.get("tool").asString();
            String requestBody = objectMapper.writeValueAsString(sample.get("request"));
            JsonNode expected = sample.get("response");

            String actualBody = mockMvc.perform(post("/tools/" + tool)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(requestBody))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();

            JsonNode actual = objectMapper.readTree(actualBody);
            if ("search_faqs".equals(tool)) {
                assertEquals(true, actual.get("ok").asBoolean(), "search_faqs should succeed");
                JsonNode expectedFirst = expected.get("data").get("results").get(0);
                JsonNode actualResults = actual.get("data").get("results");
                assertEquals(true, actualResults.size() >= 1, "search_faqs should return at least one result");
                assertEquals(expectedFirst, actualResults.get(0), "First FAQ result must match sample_calls.json");
            } else {
                assertEquals(expected, actual, "Mismatch for sample call tool=" + tool);
            }
        }
    }
}
