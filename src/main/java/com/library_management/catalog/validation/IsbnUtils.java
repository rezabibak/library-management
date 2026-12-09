
package com.library_management.catalog.validation;

import java.util.Locale;

public final class IsbnUtils {

    private IsbnUtils() {
    }

    public static String normalize(String rawIsbn) {

        if (rawIsbn == null) {
            throw new IllegalArgumentException("ISBN is required");
        }

        String isbn = rawIsbn
                .replaceAll("[\\s-]", "")
                .toUpperCase(Locale.ROOT);

        if (isbn.matches("[0-9]{9}[0-9X]")) {

            if (!isValidIsbn10(isbn)) {
                throw invalidIsbn();
            }

            String prefix = "978" + isbn.substring(0, 9);

            return prefix + calculateCheckDigit(prefix);
        }

        if (isbn.matches("(978|979)[0-9]{10}")) {

            int expected = calculateCheckDigit(isbn.substring(0, 12));

            int actual = isbn.charAt(12) - '0';

            if (expected != actual) {
                throw invalidIsbn();
            }

            return isbn;
        }

        throw invalidIsbn();
    }

    private static boolean isValidIsbn10(String isbn) {
        int sum = 0;

        for (int i = 0; i < 10; i++) {
            char character = isbn.charAt(i);
            int digit = character == 'X' ? 10 : character - '0';
            sum += digit * (10 - i);
        }

        return sum % 11 == 0;
    }

    private static int calculateCheckDigit(String firstTwelveDigits) {
        int sum = 0;

        for (int i = 0; i < 12; i++) {

            int digit = firstTwelveDigits.charAt(i) - '0';
            int weight = i % 2 == 0 ? 1 : 3;
            sum += digit * weight;
        }

        return (10 - (sum % 10)) % 10;
    }

    private static IllegalArgumentException invalidIsbn() {

        return new IllegalArgumentException("Invalid ISBN");
    }
}
