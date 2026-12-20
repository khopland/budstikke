package io.github.khopland.ssequerybridge.mvc;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Names the subject that tag tokens are bound to. A token signed for one subject is rejected for
 * another, so a token copied out of one session cannot subscribe in another.
 *
 * <p>The default uses the authenticated principal's name, or the empty string for anonymous requests.
 * Declare a bean to bind tokens to something else, such as a tenant and user id.
 */
@FunctionalInterface
public interface LiveSubjectResolver {
    String subject(HttpServletRequest request);

    static LiveSubjectResolver principalName() {
        return request -> {
            var principal = request.getUserPrincipal();
            return principal == null || principal.getName() == null ? "" : principal.getName();
        };
    }
}
