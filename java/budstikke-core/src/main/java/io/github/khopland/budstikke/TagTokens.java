package io.github.khopland.budstikke;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collection;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Signs and verifies protocol v2 tag tokens.
 *
 * <p>A token proves that a subject ran a query that read its tags at a known time. Every node must
 * share the secret.
 */
public final class TagTokens {
    private static final String ALGORITHM = "HmacSHA256";
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();
    /** The smallest accepted secret, in bytes. */
    public static final int MIN_SECRET_BYTES = 32;
    /** Longer tokens are never verified, so they are never signed either. */
    static final int MAX_TOKEN_LENGTH = 16_384;

    private final SecretKeySpec key;
    /** Initialized once and cloned per use: cheaper than a provider lookup and key setup every time. */
    private final Mac prototype;
    private final Duration ttl;
    private final int maxTagsPerToken;

    /** A token that passed verification. */
    public record Verified(Set<String> tags, Instant readAt) {
        public Verified {
            tags = Set.copyOf(tags);
            Objects.requireNonNull(readAt, "readAt");
        }
    }

    public TagTokens(byte[] secret, Duration ttl, int maxTagsPerToken) {
        Objects.requireNonNull(secret, "secret");
        if (secret.length < MIN_SECRET_BYTES)
            throw new IllegalArgumentException("secret must be at least " + MIN_SECRET_BYTES + " bytes");
        if (ttl == null || ttl.isNegative() || ttl.isZero()) throw new IllegalArgumentException("ttl must be positive");
        if (maxTagsPerToken < 1) throw new IllegalArgumentException("maxTagsPerToken must be positive");
        this.key = new SecretKeySpec(secret.clone(), ALGORITHM);
        this.prototype = newMac();
        this.ttl = ttl;
        this.maxTagsPerToken = maxTagsPerToken;
    }

    /** Signs a token for {@code tags}, read by {@code subject} in a request that started at {@code readAt}. */
    public String sign(Collection<String> tags, String subject, Instant readAt) {
        var normalized = Tags.normalize(tags);
        if (normalized.isEmpty()) throw new IllegalArgumentException("A token needs at least one tag");
        if (normalized.size() > maxTagsPerToken)
            throw new IllegalArgumentException("A token can name at most " + maxTagsPerToken + " tags");
        long readAtMillis = readAt.toEpochMilli();
        String payload = "2|" + readAtMillis + "|" + (readAtMillis + ttl.toMillis()) + "|" + String.join(" ", normalized);
        byte[] payloadBytes = payload.getBytes(StandardCharsets.UTF_8);
        String token = ENCODER.encodeToString(payloadBytes) + "." + ENCODER.encodeToString(mac(payloadBytes, subject));
        if (token.length() > MAX_TOKEN_LENGTH)
            throw new IllegalArgumentException("The tags are too long for one token; use fewer or shorter tags");
        return token;
    }

    /** Verifies {@code token} for {@code subject} at {@code now}; empty when it is invalid for any reason. */
    public Optional<Verified> verify(String token, String subject, Instant now) {
        if (token == null || token.length() > MAX_TOKEN_LENGTH) return Optional.empty();
        int dot = token.indexOf('.');
        if (dot < 1 || dot != token.lastIndexOf('.')) return Optional.empty();
        try {
            byte[] payloadBytes = DECODER.decode(token.substring(0, dot));
            byte[] presented = DECODER.decode(token.substring(dot + 1));
            if (!MessageDigest.isEqual(presented, mac(payloadBytes, subject))) return Optional.empty();
            String[] parts = new String(payloadBytes, StandardCharsets.UTF_8).split("\\|", -1);
            if (parts.length != 4 || !parts[0].equals("2")) return Optional.empty();
            long readAt = Long.parseLong(parts[1]);
            long expiresAt = Long.parseLong(parts[2]);
            if (now.toEpochMilli() >= expiresAt) return Optional.empty();
            var tags = Arrays.asList(parts[3].split(" ", -1));
            if (tags.isEmpty() || tags.size() > maxTagsPerToken || !tags.stream().allMatch(Tags::isValid))
                return Optional.empty();
            return Optional.of(new Verified(Set.copyOf(tags), Instant.ofEpochMilli(readAt)));
        } catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }

    private byte[] mac(byte[] payload, String subject) {
        Mac mac;
        try {
            mac = (Mac) prototype.clone();
        } catch (CloneNotSupportedException notCloneable) {
            mac = newMac();
        }
        mac.update(payload);
        mac.update((byte) 0);
        mac.update((subject == null ? "" : subject).getBytes(StandardCharsets.UTF_8));
        return mac.doFinal();
    }

    private Mac newMac() {
        try {
            var mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return mac;
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("HmacSHA256 is unavailable", failure);
        }
    }
}
