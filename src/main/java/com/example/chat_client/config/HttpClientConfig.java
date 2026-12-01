package com.example.chat_client.config;

import com.example.chat_client.correlation.CorrelationIdClientInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

/**
 * Use this RestClient for calls to other internal services (e.g. booking, payment):
 * it forwards X-Correlation-Id automatically.
 *   restClient.get().uri("http://booking-service/api/trips").retrieve().body(...)
 */
@Configuration
public class HttpClientConfig {

    @Bean
    public RestClient serviceRestClient() {
        return RestClient.builder()
                .requestInterceptor(new CorrelationIdClientInterceptor())
                .build();
    }
}
