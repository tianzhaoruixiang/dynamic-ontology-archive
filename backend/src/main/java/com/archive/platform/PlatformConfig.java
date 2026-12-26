package com.archive.platform;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class PlatformConfig {
    @Bean
    public PlatformClient platformClient(
            @Value("${archive.platform.base-url}") String baseUrl,
            @Value("${archive.platform.dev-grant-all:false}") boolean devGrantAll) {
        RestClient restClient = RestClient.builder().baseUrl(baseUrl).build();
        return new PlatformClient(restClient, devGrantAll);
    }

    @Bean
    public WebMvcConfigurer authInterceptorConfigurer(AuthInterceptor authInterceptor) {
        return new WebMvcConfigurer() {
            @Override
            public void addInterceptors(InterceptorRegistry registry) {
                registry.addInterceptor(authInterceptor)
                    .addPathPatterns("/api/**")
                    .excludePathPatterns("/api/health");
            }
        };
    }
}
