package io.github.khopland.ssequerybridge.mvc;

import java.security.Principal;
import java.util.Set;

/** Authorizes a principal to subscribe to a normalized set of exact topics. */
@FunctionalInterface
public interface TopicAccessPolicy {
    boolean canSubscribe(Principal principal, Set<String> topics);
}
