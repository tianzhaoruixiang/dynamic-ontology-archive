package com.archive.platform;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.net.http.HttpClient;
import java.time.Duration;

@Configuration
public class PlatformConfig {
    @Bean
    public PlatformClient platformClient(
            @Value("${archive.platform.base-url}") String baseUrl,
            @Value("${archive.platform.dev-grant-all:false}") boolean devGrantAll) {
        HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofSeconds(5));
        RestClient restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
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
