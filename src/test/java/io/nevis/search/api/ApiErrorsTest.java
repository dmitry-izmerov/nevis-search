package io.nevis.search.api;

import io.nevis.generated.api.ClientsApiController;
import io.nevis.generated.api.SearchApiController;
import io.nevis.generated.api.SearchApiDelegate;
import io.nevis.search.document.IndexingProperties;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static io.nevis.generated.api.ClientsApi.PATH_CREATE_CLIENT;
import static io.nevis.generated.api.SearchApi.PATH_SEARCH;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class ApiErrorsTest {
    private static final String MESSAGE = "$.message";
    private final SearchApiDelegate searches = mock(SearchApiDelegate.class);
    private final MockMvc mvc = standaloneSetup(new SearchApiController(searches), new ClientsApiController(null))
            .setControllerAdvice(new ApiErrors(new IndexingProperties(1, 2, 1, 1, 0, Duration.ZERO)))
            .build();

    @Test
    void missingQueryPreservesInvalidRequestMessage() throws Exception {
        mvc.perform(get(PATH_SEARCH))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(MESSAGE).value("Invalid request"));
    }

    @Test
    void unsupportedMethodPreservesAllowHeader() throws Exception {
        mvc.perform(post(PATH_SEARCH))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string(HttpHeaders.ALLOW, containsString("GET")))
                .andExpect(jsonPath(MESSAGE).value("Method Not Allowed"));
    }

    @Test
    void incompatibleAcceptHeaderReturnsNotAcceptable() throws Exception {
        mvc.perform(get(PATH_SEARCH).param("q", "statement").accept(MediaType.TEXT_PLAIN))
                .andExpect(status().isNotAcceptable());
    }

    @Test
    void unsupportedContentTypePreservesAcceptedMediaTypes() throws Exception {
        mvc.perform(post(PATH_CREATE_CLIENT).contentType(MediaType.TEXT_PLAIN).content("text"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(header().string(HttpHeaders.ACCEPT, containsString(MediaType.APPLICATION_JSON_VALUE)))
                .andExpect(jsonPath(MESSAGE).value("Unsupported Media Type"));
    }

    @Test
    void unexpectedFailureHidesInternalDetails() throws Exception {
        String query = "statement";
        when(searches.search(query)).thenThrow(new IllegalStateException("Private database details"));
        mvc.perform(get(PATH_SEARCH).param("q", query))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath(MESSAGE).value("Internal server error"))
                .andExpect(jsonPath("$.length()").value(1));
    }
}
