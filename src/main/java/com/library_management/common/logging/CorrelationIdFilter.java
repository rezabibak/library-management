
package com.library_management.common.logging;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import lombok.extern.slf4j.Slf4j;

import org.slf4j.MDC;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationIdFilter
        extends OncePerRequestFilter {

    private static final Pattern VALID_CORRELATION_ID =
            Pattern.compile(
                    "[A-Za-z0-9._-]{1,100}"
            );

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain)
            throws ServletException, IOException {

        String correlationId = resolveCorrelationId(
                request.getHeader(
                        CorrelationId.HEADER_NAME
                )
        );

        // Preserve any existing MDC value before
        // assigning the identifier for this request.
        String previousCorrelationId =
                MDC.get(CorrelationId.MDC_KEY);

        MDC.put(
                CorrelationId.MDC_KEY,
                correlationId
        );

        // Set the response header before processing security
        // so authentication and authorization errors include it.
        response.setHeader(
                CorrelationId.HEADER_NAME,
                correlationId
        );

        long startedAt = System.nanoTime();

        try {

            log.debug(
                    "HTTP request started: method={}",
                    request.getMethod()
            );

            filterChain.doFilter(
                    request,
                    response
            );

            long durationMs =
                    elapsedMillis(startedAt);

            // Do not log request bodies, query parameters,
            // authorization headers or authentication tokens.
            log.info(
                    "HTTP request completed: "
                            + "method={}, status={}, durationMs={}",
                    request.getMethod(),
                    response.getStatus(),
                    durationMs
            );

        } catch (IOException
                 | ServletException
                 | RuntimeException exception) {

            // Record failures before the MDC value is removed.
            log.error(
                    "HTTP request failed: "
                            + "method={}, exception={}, durationMs={}",
                    request.getMethod(),
                    exception.getClass().getSimpleName(),
                    elapsedMillis(startedAt)
            );

            throw exception;

        } finally {

            // Servlet container threads are reused.
            // Never allow the current request's identifier
            // to leak into another request.
            if (previousCorrelationId == null) {

                MDC.remove(
                        CorrelationId.MDC_KEY
                );

            } else {

                MDC.put(
                        CorrelationId.MDC_KEY,
                        previousCorrelationId
                );
            }
        }
    }

    private String resolveCorrelationId(
            String incomingId) {

        // Accept only bounded, safe identifiers.
        // Replace malformed client values with a UUID.
        if (incomingId != null
                && VALID_CORRELATION_ID
                .matcher(incomingId)
                .matches()) {

            return incomingId;
        }

        return UUID.randomUUID().toString();
    }

    private long elapsedMillis(long startedAt) {

        return (System.nanoTime() - startedAt)
                / 1_000_000;
    }
}
