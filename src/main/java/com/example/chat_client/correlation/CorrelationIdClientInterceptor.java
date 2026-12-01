package com.example.chat_client.correlation;

import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

import java.io.IOException;

/**
 * Outbound side: adds the current X-Correlation-Id to every HTTP call made through a RestClient /
 * RestTemplate that uses this interceptor, so the next service logs the same id.
 */
public class CorrelationIdClientInterceptor implements ClientHttpRequestInterceptor {

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution)
            throws IOException {
        String id = CorrelationId.current();
        if (id != null && !request.getHeaders().containsHeader(CorrelationId.HEADER)) {
            request.getHeaders().set(CorrelationId.HEADER, id);
        }
        return execution.execute(request, body);
    }
}
