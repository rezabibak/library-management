
package com.library_management.audit.service;

import org.springframework.security.authentication
        .AnonymousAuthenticationToken;

import org.springframework.security.core.Authentication;

import org.springframework.security.core.context
        .SecurityContextHolder;

import org.springframework.stereotype.Component;

@Component
public class AuditActorResolver {

    public record AuditActor(
            String name,
            String type
    ) {}

    public AuditActor resolve() {

        Authentication authentication =
                SecurityContextHolder
                        .getContext()
                        .getAuthentication();

        // Scheduled jobs and internal operations may run
        // without an authenticated HTTP user.
        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication
                instanceof AnonymousAuthenticationToken) {

            return systemActor();
        }

        // Use the authenticated identity instead of
        // trusting actor information from the request body.
        return new AuditActor(
                authentication.getName(),
                "USER"
        );
    }

    public AuditActor systemActor() {

        return new AuditActor(
                "SYSTEM",
                "SYSTEM"
        );
    }
}
