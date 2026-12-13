
package com.library_management.common.exception;

import com.library_management.common.logging.CorrelationId;

import org.slf4j.MDC;

import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;

import java.net.URI;

public final class ProblemDetailFactory {

    private ProblemDetailFactory() {
    }

    public static ProblemDetail create(
            HttpStatusCode status,
            String title,
            String detail,
            String path) {

        ProblemDetail problem =
                ProblemDetail.forStatusAndDetail(
                        status,
                        detail
                );

        problem.setTitle(title);

        return enrich(problem, path);
    }

    public static ProblemDetail enrich(
            ProblemDetail problem,
            String path) {

        // Include the request path without query parameters
        // to avoid exposing potentially sensitive values.
        if (problem.getInstance() == null
                && path != null) {

            problem.setInstance(
                    URI.create(path)
            );
        }

        // Allow clients to correlate API errors
        // with application logs and audit records.
        String correlationId =
                MDC.get(CorrelationId.MDC_KEY);

        if (correlationId != null) {

            problem.setProperty(
                    "correlationId",
                    correlationId
            );
        }

        return problem;
    }
}
