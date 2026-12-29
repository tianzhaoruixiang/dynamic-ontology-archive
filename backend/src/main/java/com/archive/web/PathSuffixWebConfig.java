package com.archive.web;

import org.springframework.boot.autoconfigure.web.servlet.WebMvcRegistrations;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.mvc.condition.RequestCondition;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.lang.reflect.Method;

@Configuration
public class PathSuffixWebConfig {
    @Bean
    public WebMvcRegistrations webMvcRegistrations() {
        return new WebMvcRegistrations() {
            @Override
            public RequestMappingHandlerMapping getRequestMappingHandlerMapping() {
                return new RequestMappingHandlerMapping() {
                    @Override
                    protected RequestCondition<?> getCustomMethodCondition(Method method) {
                        PathSuffix suffix = method.getAnnotation(PathSuffix.class);
                        if (suffix == null) {
                            suffix = method.getDeclaringClass().getAnnotation(PathSuffix.class);
                        }
                        if (suffix == null) {
                            return null;
                        }
                        return new PathSuffixCondition(suffix.value(), suffix.negate(), suffix.exclude());
                    }
                };
            }
        };
    }
}
