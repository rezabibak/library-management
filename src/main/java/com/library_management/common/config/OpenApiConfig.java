
package com.library_management.common.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    public static final String BEARER_AUTH = "bearerAuth";

    @Bean
    public OpenAPI libraryOpenAPI() {

        return new OpenAPI()
                .info(new Info().title("Library Management API")
                                .version("1.0.0")
                                .description("""
                                        REST API for managing library members,
                                        book inventory, loans, FIFO reservations
                                        and overdue fines.
                                        
                                        Protected endpoints require a valid
                                        JWT access token.
                                        
                                        Borrowing and fine settlement require
                                        an Idempotency-Key header.
                                        """))

                .components(new Components()
                                // Register JWT authentication so Swagger UI
                                // can send access tokens to protected APIs.
                                .addSecuritySchemes(BEARER_AUTH,
                                        new SecurityScheme()
                                                .name(BEARER_AUTH)
                                                .type(SecurityScheme.Type.HTTP)
                                                .scheme("bearer")
                                                .bearerFormat("JWT")
                                )
                );
    }
}
