
package com.library_management.integration.openapi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import com.library_management.integration.AbstractIntegrationTest;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;

import org.springframework.http.HttpStatus;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class OpenApiIntegrationTest
        extends AbstractIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;

    private JsonNode documentation;

    @Test
    void shouldDocumentEveryMappedBusinessOperation() {
        Set<String> mapped = new HashSet<>();
        mappings.getHandlerMethods().keySet().forEach(mapping -> {
            for (String path : mapping.getPatternValues()) {
                if (path.startsWith("/api/v1/")) {
                    mapping.getMethodsCondition().getMethods().forEach(
                            method -> mapped.add(method.name() + " " + path));
                }
            }
        });

        Set<String> documented = new HashSet<>();
        documentation.path("paths").fields().forEachRemaining(path ->
                path.getValue().fieldNames().forEachRemaining(method -> {
                    if (Set.of("get", "post", "put", "patch", "delete").contains(method)) {
                        documented.add(method.toUpperCase(Locale.ROOT) + " " + path.getKey());
                    }
                }));

        assertEquals(24, mapped.size());
        assertEquals(mapped, documented);
    }

    @BeforeEach
    void loadDocumentation() throws Exception {

        // Retrieve the actual generated OpenAPI document
        // rather than testing configuration in isolation.
        var response = restTemplate.getForEntity(
                "/v3/api-docs",
                String.class
        );

        assertEquals(
                HttpStatus.OK,
                response.getStatusCode(),
                response.getBody()
        );

        assertNotNull(response.getBody());

        documentation = objectMapper.readTree(
                response.getBody()
        );
    }

    @Test
    void shouldExposeOpenApiDocumentation() {

        assertTrue(
                documentation.path("openapi")
                        .asText()
                        .startsWith("3.")
        );

        assertEquals(
                "Library Management API",
                documentation.path("info")
                        .path("title")
                        .asText()
        );
    }

    @Test
    void shouldExposeSwaggerUiWithoutAuthentication() {

        var response = restTemplate.getForEntity(
                "/swagger-ui/index.html",
                String.class
        );

        assertEquals(
                HttpStatus.OK,
                response.getStatusCode()
        );

        assertNotNull(response.getBody());

        assertTrue(
                response.getBody()
                        .contains("Swagger UI")
        );
    }

    @Test
    void shouldDocumentJwtBearerAuthentication() {

        JsonNode securityScheme = documentation

                .path("components")

                .path("securitySchemes")

                .path("bearerAuth");

        assertEquals(
                "http",
                securityScheme.path("type").asText()
        );

        assertEquals(
                "bearer",
                securityScheme.path("scheme").asText()
        );

        assertEquals(
                "JWT",
                securityScheme.path("bearerFormat").asText()
        );
    }

    @Test
    void shouldNotRequireAccessTokenForLogin() {

        JsonNode login = operation(
                "/api/v1/auth/login",
                "post"
        );

        // Authentication endpoints must not require
        // an access token that has not been issued yet.
        assertTrue(
                login.path("security").isArray()
        );

        assertEquals(
                0,
                login.path("security").size()
        );
    }

    @Test
    void shouldDocumentProtectedBorrowOperation() {

        JsonNode borrow = operation(
                "/api/v1/loans",
                "post"
        );

        assertTrue(
                borrow.path("security")
                        .get(0)
                        .has("bearerAuth")
        );

        assertTrue(
                borrow.path("responses")
                        .has("201")
        );

        assertTrue(
                borrow.path("responses")
                        .has("409")
        );

        assertTrue(
                borrow.path("responses")
                        .has("422")
        );
    }

    @Test
    void shouldDocumentRequiredIdempotencyKey() {

        JsonNode borrow = operation(
                "/api/v1/loans",
                "post"
        );

        JsonNode payment = operation(
                "/api/v1/librarian/fines/{loanId}/pay",
                "post"
        );

        // Both sensitive operations require a unique key.
        assertRequiredHeader(
                borrow,
                "Idempotency-Key"
        );

        assertRequiredHeader(
                payment,
                "Idempotency-Key"
        );
    }

    @Test
    void shouldDocumentProblemDetailsAndCorrelationHeader() {

        JsonNode borrow = operation(
                "/api/v1/loans",
                "post"
        );

        JsonNode unauthorized = borrow
                .path("responses")
                .path("401");

        assertTrue(
                unauthorized.path("content")
                        .has("application/problem+json")
        );

        assertTrue(
                unauthorized.path("headers")
                        .has("X-Correlation-ID")
        );

        assertTrue(
                documentation.path("components")
                        .path("schemas")
                        .has("ApiProblem")
        );
    }

    @Test
    void shouldKeepBusinessEndpointsProtected() {

        // Public documentation must never weaken
        // authentication rules for the business API.
        var response = restTemplate.getForEntity(
                "/api/v1/books",
                String.class
        );

        assertEquals(
                HttpStatus.UNAUTHORIZED,
                response.getStatusCode()
        );
    }

    private JsonNode operation(
            String path,
            String method) {

        JsonNode operation = documentation

                .path("paths")

                .path(path)

                .path(method);

        assertFalse(
                operation.isMissingNode(),
                "Missing operation: " + method + " " + path
        );

        return operation;
    }

    private void assertRequiredHeader(
            JsonNode operation,
            String headerName) {

        int matchingHeaders = 0;

        for (JsonNode parameter :
                operation.path("parameters")) {

            if (headerName.equalsIgnoreCase(
                    parameter.path("name").asText())) {

                matchingHeaders++;

                assertEquals(
                        "header",
                        parameter.path("in").asText()
                );

                assertTrue(
                        parameter.path("required")
                                .asBoolean()
                );
            }
        }

        // Verify that the header is documented exactly once.
        assertEquals(
                1,
                matchingHeaders
        );
    }
}
