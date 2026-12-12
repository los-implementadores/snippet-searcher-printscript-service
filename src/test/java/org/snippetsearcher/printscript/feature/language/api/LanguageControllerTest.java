package org.snippetsearcher.printscript.feature.language.api;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.snippetsearcher.printscript.core.language.LanguageEngine;
import org.snippetsearcher.printscript.core.language.LanguageInfo;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class LanguageControllerTest {

  @Autowired private MockMvc mvc;

  @MockitoBean private LanguageEngine engine;

  @Test
  void answersTheLanguageItsVersionsAndItsExtension() throws Exception {
    when(engine.language())
        .thenReturn(new LanguageInfo("printscript", "ps", List.of("1.0", "1.1", "1.2")));

    mvc.perform(get("/language").with(jwt()))
        .andExpect(status().isOk())
        .andExpect(
            content()
                .json(
                    "{\"language\": \"printscript\", \"versions\": [\"1.0\", \"1.1\", \"1.2\"],"
                        + " \"extension\": \"ps\", \"defaultVersion\": \"1.2\"}",
                    JsonCompareMode.STRICT));
  }

  @Test
  void needsAToken() throws Exception {
    mvc.perform(get("/language")).andExpect(status().isUnauthorized());

    verifyNoInteractions(engine);
  }
}
