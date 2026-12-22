package io.github.khopland.budstikke.loadtest;

import com.sun.management.UnixOperatingSystemMXBean;
import io.github.khopland.budstikke.mvc.Live;
import io.github.khopland.budstikke.mvc.LiveController;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** An application node whose only data is one version number per tag, so clients can prove they are up to date. */
@SpringBootApplication
@RestController
public class LoadServer {
    private static final String VERSIONS = "budstikke-loadtest:versions";
    private final Live live;
    private final LiveController streams;
    private final StringRedisTemplate redis;
    private final Map<String, Long> local = new ConcurrentHashMap<>();

    LoadServer(Live live, LiveController streams, StringRedisTemplate redis, @Value("${budstikke.provider}") String provider) {
        this.live = live;
        this.streams = streams;
        this.redis = provider.equals("redis") ? redis : null;
    }

    /** The versions of {@code tags}, in the same order, separated by spaces. */
    @GetMapping("/api/versions")
    String read(@RequestParam("tags") List<String> tags) {
        live.reads(tags);
        var versions = redis == null
            ? tags.stream().map(tag -> local.getOrDefault(tag, 0L)).toList()
            : redis.opsForHash().multiGet(VERSIONS, List.copyOf(tags)).stream().map(value -> value == null ? "0" : value).toList();
        return String.join(" ", versions.stream().map(String::valueOf).toList());
    }

    /** Increments the version of {@code tag} and returns it. */
    @PostMapping("/api/versions")
    String write(@RequestParam("tag") String tag) {
        long version = redis == null ? local.merge(tag, 1L, Long::sum) : redis.opsForHash().increment(VERSIONS, tag, 1);
        live.invalidate(tag);
        return Long.toString(version);
    }

    /** What this node uses, as {@code name=value} lines. {@code gc} collects first, to see what is retained. */
    @GetMapping("/stats")
    String stats(@RequestParam(name = "gc", defaultValue = "false") boolean gc) throws IOException {
        if (gc) System.gc();
        var stats = new TreeMap<String, Long>();
        stats.put("streams", (long) streams.streamCount());
        stats.put("heapBytes", ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed());
        if (ManagementFactory.getOperatingSystemMXBean() instanceof UnixOperatingSystemMXBean os) {
            stats.put("cpuNanos", os.getProcessCpuTime());
            stats.put("fds", os.getOpenFileDescriptorCount());
        }
        var status = Path.of("/proc/self/status");
        if (Files.isReadable(status))
            for (var line : Files.readAllLines(status))
                if (line.startsWith("VmRSS:")) stats.put("rssBytes", Long.parseLong(line.replaceAll("\\D", "")) * 1024);
        var lines = new StringBuilder();
        stats.forEach((name, value) -> lines.append(name).append('=').append(value).append('\n'));
        return lines.toString();
    }
}
