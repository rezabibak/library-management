
package com.library_management.catalog.validation;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class IsbnUtilsTest {

    @Test
    void shouldAcceptValidIsbn13() {

        assertEquals(
                "9780134685991",
                IsbnUtils.normalize("9780134685991")
        );
    }

    @Test
    void shouldConvertIsbn10ToIsbn13() {

        assertEquals(
                "9780134685991",
                IsbnUtils.normalize("0134685997")
        );
    }

    @Test
    void shouldRemoveHyphensAndSpaces() {

        assertEquals(
                "9780134685991",
                IsbnUtils.normalize("978-0-13-468599-1")
        );
    }

    @Test
    void shouldRejectInvalidIsbn13Checksum() {

        assertThrows(
                IllegalArgumentException.class,
                () -> IsbnUtils.normalize(
                        "9780134685992"
                )
        );
    }

    @Test
    void shouldRejectInvalidIsbn10Checksum() {

        assertThrows(
                IllegalArgumentException.class,
                () -> IsbnUtils.normalize("0134685998")
        );
    }

    @Test
    void shouldRejectInvalidCharacters() {

        assertThrows(
                IllegalArgumentException.class,
                () -> IsbnUtils.normalize("invalid-isbn")
        );
    }

    @Test
    void shouldRejectNullIsbn() {

        assertThrows(
                IllegalArgumentException.class,
                () -> IsbnUtils.normalize(null)
        );
    }

    @Test
    void shouldSupportIsbn10EndingWithX() {

        assertEquals(
                "9780804429573",
                IsbnUtils.normalize("080442957X")
        );
    }
}
