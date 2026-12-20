package io.github.khopland.ssequerybridge.mvc;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Records when each request started. A token's read time must not be later than the moment its
 * query read data, so {@link Live#reads(String...)} stamps tokens with the request's start.
 */
final class LiveRequestFilter extends OncePerRequestFilter {
    static final String STARTED_AT = LiveRequestFilter.class.getName() + ".startedAt";
    private final Clock clock;

    LiveRequestFilter(Clock clock) { this.clock = clock; }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getAttribute(STARTED_AT) == null) request.setAttribute(STARTED_AT, clock.instant());
        chain.doFilter(request, response);
    }
}
