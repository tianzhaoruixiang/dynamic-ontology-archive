package com.archive.web;

import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class TomcatConfig {
    @Bean
    public WebServerFactoryCustomizer<TomcatServletWebServerFactory> encodedSolidusCustomizer() {
        return factory -> factory.addConnectorCustomizers(
            connector -> connector.setEncodedSolidusHandling("decode"));
    }
}
