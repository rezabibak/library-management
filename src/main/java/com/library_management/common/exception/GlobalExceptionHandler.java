
package com.library_management.common.exception;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;

import lombok.extern.slf4j.Slf4j;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;

import org.springframework.http.*;

import org.springframework.http.converter
        .HttpMessageNotReadableException;

import org.springframework.security.access
        .AccessDeniedException;

import org.springframework.security.core
        .AuthenticationException;

import org.springframework.web.bind
        .MethodArgumentNotValidException;

import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;

import org.springframework.web.servlet.mvc.method.annotation
        .ResponseEntityExceptionHandler;

import java.util.LinkedHashMap;
import java.util.Map;

@Slf4j
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class GlobalExceptionHandler
        extends ResponseEntityExceptionHandler {

    @ExceptionHandler(ResourceNotFoundException.class)
    public ProblemDetail handleNotFound(
            ResourceNotFoundException exception,
            HttpServletRequest request) {

        return problem(
                HttpStatus.NOT_FOUND,
                "Resource not found",
                exception.getMessage(),
                request
        );
    }

    @ExceptionHandler(ConflictException.class)
    public ProblemDetail handleConflict(
            ConflictException exception,
            HttpServletRequest request) {

        return problem(
                HttpStatus.CONFLICT,
                "Resource conflict",
                exception.getMessage(),
                request
        );
    }

    @ExceptionHandler(BusinessRuleException.class)
    public ProblemDetail handleBusinessRule(
            BusinessRuleException exception,
            HttpServletRequest request) {

        // Business rule failures are different from
        // authentication or authorization failures.
        return problem(
                HttpStatus.UNPROCESSABLE_ENTITY,
                "Business rule violation",
                exception.getMessage(),
                request
        );
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ProblemDetail handleIllegalArgument(
            IllegalArgumentException exception,
            HttpServletRequest request) {

        return problem(
                HttpStatus.BAD_REQUEST,
                "Invalid request",
                "One or more request parameters are invalid",
                request
        );
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ProblemDetail handleConstraintViolation(
            ConstraintViolationException exception,
            HttpServletRequest request) {

        Map<String, String> errors =
                new LinkedHashMap<>();

        // Include validation messages but never
        // expose rejected values such as passwords.
        exception.getConstraintViolations()
                .forEach(violation ->
                        errors.putIfAbsent(
                                violation.getPropertyPath()
                                        .toString(),
                                violation.getMessage()
                        )
                );

        ProblemDetail problem = problem(
                HttpStatus.BAD_REQUEST,
                "Validation failed",
                "Request validation failed",
                request
        );

        problem.setProperty("errors", errors);

        return problem;
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ProblemDetail> handleAuthentication(
            AuthenticationException exception,
            HttpServletRequest request) {

        // Do not reveal whether a username exists
        // or an account is disabled.
        ProblemDetail problem = problem(
                HttpStatus.UNAUTHORIZED,
                "Authentication failed",
                "Invalid authentication credentials",
                request
        );

        return ResponseEntity
                .status(HttpStatus.UNAUTHORIZED)
                .header(
                        HttpHeaders.WWW_AUTHENTICATE,
                        "Bearer"
                )
                .contentType(
                        MediaType.APPLICATION_PROBLEM_JSON
                )
                .body(problem);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ProblemDetail handleAccessDenied(
            AccessDeniedException exception,
            HttpServletRequest request) {

        return problem(
                HttpStatus.FORBIDDEN,
                "Access denied",
                "You do not have permission "
                        + "to perform this operation",
                request
        );
    }

    @ExceptionHandler(PessimisticLockingFailureException.class)
    public ProblemDetail handleConcurrencyConflict(
            PessimisticLockingFailureException exception,
            HttpServletRequest request) {

        // Database locking failures are reported as
        // retryable resource conflicts.
        log.warn(
                "Concurrent modification detected: exception={}",
                exception.getClass().getSimpleName()
        );

        return problem(
                HttpStatus.CONFLICT,
                "Concurrency conflict",
                "Concurrent modification detected. "
                        + "Please retry the request.",
                request
        );
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ProblemDetail handleDataIntegrityViolation(
            DataIntegrityViolationException exception,
            HttpServletRequest request) {

        // Never return raw SQL errors or internal
        // database constraint names to API clients.
        log.warn(
                "Database integrity constraint violated"
        );

        return problem(
                HttpStatus.CONFLICT,
                "Data integrity conflict",
                "The operation conflicts with "
                        + "existing data or constraints",
                request
        );
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException exception,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request) {

        Map<String, String> errors =
                new LinkedHashMap<>();

        exception.getBindingResult()
                .getFieldErrors()
                .forEach(error ->
                        errors.putIfAbsent(
                                error.getField(),
                                error.getDefaultMessage() == null
                                        ? "Invalid value"
                                        : error.getDefaultMessage()
                        )
                );

        ProblemDetail problem =
                ProblemDetail.forStatusAndDetail(
                        HttpStatus.BAD_REQUEST,
                        "Request validation failed"
                );

        problem.setTitle("Validation failed");

        problem.setProperty("errors", errors);

        return handleExceptionInternal(
                exception,
                problem,
                headers,
                HttpStatus.BAD_REQUEST,
                request
        );
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(
            HttpMessageNotReadableException exception,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request) {

        // JSON parsing exceptions can contain raw input.
        // Return a safe message instead of the original error.
        ProblemDetail problem =
                ProblemDetail.forStatusAndDetail(
                        HttpStatus.BAD_REQUEST,
                        "Malformed or unreadable request body"
                );

        problem.setTitle("Invalid request body");

        return handleExceptionInternal(
                exception,
                problem,
                headers,
                HttpStatus.BAD_REQUEST,
                request
        );
    }

    @Override
    protected ResponseEntity<Object> createResponseEntity(
            Object body,
            HttpHeaders headers,
            HttpStatusCode statusCode,
            WebRequest request) {

        // Enrich all framework-generated Problem Details,
        // including missing headers and unsupported methods.
        if (body instanceof ProblemDetail problem) {

            String path = null;

            if (request instanceof ServletWebRequest servletRequest) {

                path = servletRequest
                        .getRequest()
                        .getRequestURI();
            }

            if (statusCode.is5xxServerError()) {

                problem.setTitle("Internal server error");

                problem.setDetail(
                        "An unexpected server error occurred"
                );
            }

            ProblemDetailFactory.enrich(
                    problem,
                    path
            );

            HttpHeaders responseHeaders =
                    new HttpHeaders();

            responseHeaders.putAll(headers);

            responseHeaders.setContentType(
                    MediaType.APPLICATION_PROBLEM_JSON
            );

            return super.createResponseEntity(
                    problem,
                    responseHeaders,
                    statusCode,
                    request
            );
        }

        return super.createResponseEntity(
                body,
                headers,
                statusCode,
                request
        );
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail handleUnexpectedException(
            Exception exception,
            HttpServletRequest request) {

        // Keep internal exception information on the server.
        // Clients receive a generic error and a correlation ID.
        log.error(
                "Unexpected application error: exception={}",
                exception.getClass().getName()
        );

        return problem(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "Internal server error",
                "An unexpected server error occurred",
                request
        );
    }

    private ProblemDetail problem(
            HttpStatusCode status,
            String title,
            String detail,
            HttpServletRequest request) {

        return ProblemDetailFactory.create(
                status,
                title,
                detail,
                request.getRequestURI()
        );
    }
}
