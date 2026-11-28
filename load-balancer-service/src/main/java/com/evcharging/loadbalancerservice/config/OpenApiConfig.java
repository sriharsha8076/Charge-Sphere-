package com.evcharging.loadbalancerservice.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI loadBalancerServiceOpenAPI() {
        return new OpenAPI()
                .addServersItem(new Server().url("/").description("API Gateway"))
                .info(new Info()
                        .title("ChargeSphere — Smart Load Balancer Orchestrator")
                        .version("1.0.0")
                        .description("SOA Orchestrator for Grid-Aware Optimal Station Selection & Allocation (:8085)"))
                .components(new Components().addSecuritySchemes("bearerAuth",
                        new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList("bearerAuth"));
    }
}
