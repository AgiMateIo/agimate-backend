package ru.agimate.controlapi.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

@DisplayName("JwtAuthenticationFilter: разбор subject")
class JwtAuthenticationFilterTest {

    @Test
    @DisplayName("subject не ломает фильтр: null и не-UUID дают null")
    void subjectParsedSafely() {
        UUID id = UUID.randomUUID();

        assertNull(JwtAuthenticationFilter.uuidOrNull(null));
        assertNull(JwtAuthenticationFilter.uuidOrNull("not-a-uuid"));
        assertEquals(id, JwtAuthenticationFilter.uuidOrNull(id.toString()));
    }
}
