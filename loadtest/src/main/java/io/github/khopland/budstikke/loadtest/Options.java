package io.github.khopland.budstikke.loadtest;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Client options, given as {@code --name=value}.
 *
 * @param url where the tabs connect: a proxy, or a node
 * @param nodes every node's own address, for resource usage and stream counts
 * @param tabs simulated browser tabs, one stream each
 * @param tags distinct tags; every tab reads two of them and one tag that all tabs share
 * @param writes writes per second in the steady and moving phases
 * @param steady how long the steady phase lasts
 * @param moves streams replaced per second in the moving phase
 * @param cap the connection limit of each node: fills every node up to it and checks that it holds; zero skips this
 * @param cleanup how long nodes may take to notice that streams are gone
 * @param maxP99 fails the run when the steady p99 invalidation latency is above this; zero turns it off
 * @param out where to write the report as well, if anywhere
 */
record Options(URI url, List<URI> nodes, int tabs, int tags, int writes, Duration steady, int moves, int cap,
               Duration cleanup, Duration maxP99, Path out) {

    static Options parse(String... args) {
        var given = new HashMap<String, String>();
        for (var arg : args) {
            int equals = arg.indexOf('=');
            if (!arg.startsWith("--") || equals < 0) throw new IllegalArgumentException("Expected --name=value: " + arg);
            given.put(arg.substring(2, equals), arg.substring(equals + 1));
        }
        var url = take(given, "url", "http://localhost:8080");
        var options = new Options(URI.create(url),
            Arrays.stream(take(given, "nodes", url).split(",")).map(URI::create).toList(),
            Integer.parseInt(take(given, "tabs", "500")),
            Integer.parseInt(take(given, "tags", "200")),
            Integer.parseInt(take(given, "writes", "20")),
            seconds(take(given, "steady", "60")),
            Integer.parseInt(take(given, "moves", "20")),
            Integer.parseInt(take(given, "cap", "0")),
            seconds(take(given, "cleanup", "30")),
            Duration.ofMillis(Long.parseLong(take(given, "max-p99-ms", "0"))),
            given.containsKey("out") ? Path.of(given.remove("out")) : null);
        if (!given.isEmpty()) throw new IllegalArgumentException("Unknown options: " + given.keySet());
        if (options.tabs < 1 || options.tags < 2 || options.writes < 1 || options.moves < 1)
            throw new IllegalArgumentException("tabs, writes and moves must be positive, and tags at least 2");
        return options;
    }

    private static String take(Map<String, String> given, String name, String fallback) {
        var value = given.remove(name);
        return value == null ? fallback : value;
    }

    private static Duration seconds(String value) { return Duration.ofSeconds(Long.parseLong(value)); }
}
