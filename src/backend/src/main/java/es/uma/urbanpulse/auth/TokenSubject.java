package es.uma.urbanpulse.auth;

import java.util.UUID;

import es.uma.urbanpulse.user.Role;

/** Who a valid access token was issued to. */
public record TokenSubject(UUID userId, Role role) {
}
