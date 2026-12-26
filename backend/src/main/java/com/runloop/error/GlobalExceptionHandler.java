package com.runloop.error;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import org.springframework.validation.FieldError;

/**
 * Turns errors into RFC 9457 ProblemDetail JSON (application/problem+json).
 *
 * The base class already covers Spring MVC's standard errors (malformed JSON,
 * wrong method, ...) and ResponseStatusException, whose reason becomes "detail".
 * We only add a field -> message "errors" map for @Valid failures.
 * Unexpected exceptions are not handled here; they stay plain 500s without stack traces.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

	@Override
	protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		Map<String, String> errors = new LinkedHashMap<>();
		// TODO(human): fill errors from ex.getBindingResult().getFieldErrors()
		for (FieldError fieldError : ex.getBindingResult().getFieldErrors()) {
			errors.merge(fieldError.getField(), fieldError.getDefaultMessage(), (a, b) -> a + "; " + b);
		}

		ProblemDetail problem = ex.getBody(); // already has status 400 and a title
		problem.setProperty("errors", errors);
		return handleExceptionInternal(ex, problem, headers, status, request);
	}
}
