package com.example.chat_client.exception;

import lombok.extern.slf4j.Slf4j;
import com.example.chat_client.config.LlmResilienceProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.util.stream.Collectors;

/**
 * Returns RFC 7807 ProblemDetail JSON for all errors.
 * ResponseStatusException (404/409/400 from the services) is handled by the base class.
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    /** Text shown to users when the LLM can't answer (app.llm.messages.unavailable). */
    private final String llmUnavailableMessage;
    /** Retry-After seconds when the circuit is open = configured open-state wait. */
    private final long retryAfterSeconds;

    public GlobalExceptionHandler(@Value("${app.llm.messages.unavailable}") String llmUnavailableMessage,
                                  LlmResilienceProperties resilience) {
        this.llmUnavailableMessage = llmUnavailableMessage;
        this.retryAfterSeconds = resilience.cbOpenStateWait().toSeconds();
    }


    /** 404 / 409 / 400 raised by services (ResponseStatusException): log, then default ProblemDetail handling. */
    @Override
    protected ResponseEntity<Object> handleErrorResponseException(ErrorResponseException ex,
                                                                  HttpHeaders headers,
                                                                  HttpStatusCode status,
                                                                  WebRequest request) {
        log.warn("FAILED request {} -> {} {}", request.getDescription(false), status.value(),
                ex.getBody().getDetail());
        return super.handleErrorResponseException(ex, headers, status, request);
    }

    /** Bean-validation errors -> 400 with field messages, e.g. "modelName: must not be blank". */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
                                                                  HttpHeaders headers,
                                                                  HttpStatusCode status,
                                                                  WebRequest request) {
        String detail = ex.getBindingResult().getFieldErrors().stream()
                .map(e -> e.getField() + ": " + e.getDefaultMessage())
                .collect(Collectors.joining("; "));
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
        pd.setTitle("Validation failed");
        log.warn("FAILED request {} -> 400 validation: {}", request.getDescription(false), detail);
        return ResponseEntity.badRequest().body(pd);
    }

    /** Unique-constraint violations that slip past the service checks. */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ProblemDetail handleConstraint(DataIntegrityViolationException ex) {
        log.warn("FAILED request -> 409 constraint violation: {}", ex.getMostSpecificCause().getMessage());
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "This provider/model combination already exists");
        pd.setTitle("Conflict");
        return pd;
    }

    /** Any LLM failure -> 503 with a friendly message; technical cause stays in the server log. */
    @ExceptionHandler(LlmUnavailableException.class)
    public ResponseEntity<ProblemDetail> handleLlmUnavailable(LlmUnavailableException ex) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, llmUnavailableMessage);
        pd.setTitle("LLM unavailable");
        pd.setProperty("reason", ex.reason().name());
        ResponseEntity.BodyBuilder response = ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE);
        if (ex.reason() == LlmUnavailableException.Reason.CIRCUIT_OPEN) response.header(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds));
        log.warn("FAILED request -> 503 LLM unavailable, reason={} ({})", ex.reason(), ex.getMessage());
        return response.body(pd);
    }
}
