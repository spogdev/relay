package dev.spog.teamlocator.test;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Which game tests to run, so a run can cover only what changed.
 *
 * <p>Set {@code RELAY_GAMETESTS} to a comma-separated list of test class names, with or without the
 * {@code GameTest} ending ({@code PingWheel,PathFinding}). Unset or empty runs them all.
 */
final class Selected {
    private static final Set<String> NAMES = parse(System.getenv("RELAY_GAMETESTS"));

    private Selected() {
    }

    /** Whether this test is to run, saying so in the log when it is skipped. */
    static boolean run(Class<?> test) {
        String name = test.getSimpleName().toLowerCase(Locale.ROOT);
        boolean run = NAMES.isEmpty() || NAMES.contains(name)
                || NAMES.contains(name.replace("gametest", ""));
        if (!run) {
            System.out.println(test.getSimpleName() + " skipped: not in RELAY_GAMETESTS");
        }
        return run;
    }

    private static Set<String> parse(String value) {
        if (value == null) {
            return Set.of();
        }
        return Arrays.stream(value.split(","))
                .map(s -> s.trim().toLowerCase(Locale.ROOT))
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }
}
