package io.github.khopland.ssequerybridge;

import java.util.Collection;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/** Validation and formatting for tags: exact, case-sensitive names of something a query read. */
public final class Tags {
    /** The tag grammar of protocol v2. */
    public static final Pattern GRAMMAR = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}");

    private Tags() {}

    /** Returns {@code true} when {@code tag} matches {@link #GRAMMAR}. */
    public static boolean isValid(String tag) {
        return tag != null && GRAMMAR.matcher(tag).matches();
    }

    /** Returns {@code tag}, or throws {@link IllegalArgumentException} when it does not match {@link #GRAMMAR}. */
    public static String require(String tag) {
        if (!isValid(tag)) throw new IllegalArgumentException("Invalid tag: " + describe(tag));
        return tag;
    }

    /** Validates every tag and returns them sorted and without duplicates. */
    public static Set<String> normalize(Collection<String> tags) {
        Objects.requireNonNull(tags, "tags");
        var sorted = new TreeSet<String>();
        for (var tag : tags) sorted.add(require(tag));
        return java.util.Collections.unmodifiableSet(sorted);
    }

    /** Formats tags for the {@code Live-Tags} and {@code Live-Invalidated} headers. */
    public static String header(Collection<String> tags) {
        return String.join(" ", normalize(tags));
    }

    private static String describe(String tag) {
        if (tag == null) return "null";
        return tag.length() > 40 ? "\"" + tag.substring(0, 40) + "…\"" : "\"" + tag + "\"";
    }
}
