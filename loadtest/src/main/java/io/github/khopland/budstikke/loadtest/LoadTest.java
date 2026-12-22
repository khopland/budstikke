package io.github.khopland.budstikke.loadtest;

import java.util.Arrays;
import org.springframework.boot.SpringApplication;

/** One jar, two roles: {@code client} drives the load, anything else starts an application node. */
public final class LoadTest {
    private LoadTest() {}

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("client")) {
            var options = Options.parse(Arrays.copyOfRange(args, 1, args.length));
            System.exit(new LoadClient(options).run() ? 0 : 1);
        }
        SpringApplication.run(LoadServer.class, args);
    }
}
