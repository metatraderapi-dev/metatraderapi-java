package net.metatraderapi;

import java.time.Duration;

/** Waits between retries. Replaceable in tests. */
@FunctionalInterface
interface Sleeper {
    void sleep(Duration d) throws InterruptedException;

    Sleeper SYSTEM = d -> Thread.sleep(d.toMillis());
}
