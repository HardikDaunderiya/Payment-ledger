package com.hardik.payledger.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Metadata for the generated OpenAPI spec. Endpoints, request bodies and
 * validation constraints are picked up from the controllers automatically.
 */
@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI payLedgerOpenApi() {
        return new OpenAPI().info(new Info()
                .title("PayLedger API")
                .version("v1")
                .description("""
                        Double-entry payment ledger.
                        All amounts are integer minor units (paise/cents); currencies are ISO-4217 codes."""));
    }
}
