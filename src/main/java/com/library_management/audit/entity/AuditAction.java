package com.library_management.audit.entity;

/**
 * Defines the sensitive business operations
 * that must be recorded in the audit history.
 */
public enum AuditAction {

    USER_CREATED,

    USER_ROLE_CHANGED,

    USER_STATUS_CHANGED,

    BOOK_CREATED,

    BOOK_UPDATED,

    BOOK_DELETED,

    LOAN_CREATED,

    LOAN_RETURNED,

    RESERVATION_CREATED,

    RESERVATION_ALLOCATED,

    RESERVATION_FULFILLED,

    RESERVATION_CANCELLED,

    RESERVATION_EXPIRED,

    FINE_UPDATED,

    FINE_PAID
}