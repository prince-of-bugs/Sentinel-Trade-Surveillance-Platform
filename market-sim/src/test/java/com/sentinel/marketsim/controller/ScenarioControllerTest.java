package com.sentinel.marketsim.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class ScenarioControllerTest {

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new ScenarioController()).build();

    @Test
    void knownScenarioIsAcceptedAsAUrlButNotImplementedYet() throws Exception {
        mvc.perform(post("/scenarios/spoofing")).andExpect(status().isNotImplemented())
                .andExpect(jsonPath("$.scenario").value("SPOOFING"));
        mvc.perform(post("/scenarios/wash-trading")).andExpect(status().isNotImplemented());
    }

    @Test
    void unknownScenarioIsABadRequest() throws Exception {
        mvc.perform(post("/scenarios/front-running")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").exists());
    }
}
