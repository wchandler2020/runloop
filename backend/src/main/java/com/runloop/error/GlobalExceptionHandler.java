package com.runloop.error;

import com.runloop.route.GraphHopperClient.GraphHopperUnavailableException;
import com.runloop.route.GraphHopperClient.RouteStartNotFoundException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import org.springframework.validation.FieldError;

/**
 * Turns errors into RFC 9457 ProblemDetail JSON (application/problem+json).
 *
 * The base class already covers Spring MVC's standard errors (malformed JSON,
 * wrong method, ...) and ResponseStatusException, whose reason becomes "detail".
 * We add a field -> message "errors" map for validation failures, and map the
 * route search's two failures to 400 and 503.
 * Unexpected exceptions are not handled here; they stay plain 500s without stack traces.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

	/** @Valid @RequestBody failures: errors keyed by field, e.g. errors.email. */
	@Override
	protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		Map<String, String> errors = new LinkedHashMap<>();
		for (FieldError fieldError : ex.getBindingResult().getFieldErrors()) {
			errors.merge(fieldError.getField(), fieldError.getDefaultMessage(), (a, b) -> a + "; " + b);
		}

		ProblemDetail problem = ex.getBody(); // already has status 400 and a title
		problem.setProperty("errors", errors);
		return handleExceptionInternal(ex, problem, headers, status, request);
	}

	/**
	 * Constraints on plain parameters (@RequestParam, @PathVariable) fail through method
	 * validation instead: the same errors map, keyed by parameter name, e.g. errors.lat.
	 */
	@Override
	protected ResponseEntity<Object> handleHandlerMethodValidationException(HandlerMethodValidationException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		Map<String, String> errors = new LinkedHashMap<>();
		for (ParameterValidationResult result : ex.getParameterValidationResults()) {
			String parameter = result.getMethodParameter().getParameterName();
			for (MessageSourceResolvable error : result.getResolvableErrors()) {
				errors.merge(parameter, error.getDefaultMessage(), (a, b) -> a + "; " + b);
			}
		}

		ProblemDetail problem = ex.getBody(); // already has status 400 and a title
		problem.setProperty("errors", errors);
		return handleExceptionInternal(ex, problem, headers, status, request);
	}

	/** The caller's start point can't be routed from: their input, so 400 (don't just retry). */
	@ExceptionHandler(RouteStartNotFoundException.class)
	ProblemDetail handleRouteStartNotFound(RouteStartNotFoundException ex) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "No route from this start point");
	}

	/** GraphHopper down or slow: our problem and usually temporary, so 503 (try again). */
	@ExceptionHandler(GraphHopperUnavailableException.class)
	ProblemDetail handleRouteServiceUnavailable(GraphHopperUnavailableException ex) {
		log.warn("Route search failed: {}", ex.getMessage(), ex); // the client sees no internals
		return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "Route service unavailable, try again");
	}
}
