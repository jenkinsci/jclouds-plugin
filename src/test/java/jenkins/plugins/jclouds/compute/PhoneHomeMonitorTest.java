package jenkins.plugins.jclouds.compute;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * Waiting for instances to phone home.
 */
class PhoneHomeMonitorTest {

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final PrintStream logger = new PrintStream(out, true, StandardCharsets.UTF_8);

    @Test
    void testPhoneHomeEndsWaiting() throws Exception {
        final PhoneHomeMonitor m = new PhoneHomeMonitor(true, 1);
        final Waiter w = new Waiter(m, "host1");
        awaitWaiting(w);

        assertTrue(m.ring("host1"));

        w.join(10000);
        assertFalse(w.isAlive());
        assertThat(w.error.get(), nullValue());
        assertThat(log(), containsString("Waiting for host1 to phone home."));
        assertThat(log(), containsString("Finished waiting for phone home"));
    }

    @Test
    void testPhoneHomeOfAnotherHostDoesNotEndWaiting() throws Exception {
        final PhoneHomeMonitor m = new PhoneHomeMonitor(true, 1);
        final Waiter w = new Waiter(m, "host1");
        awaitWaiting(w);

        assertFalse(m.ring("host2"));
        w.join(500);
        assertTrue(w.isAlive());

        assertTrue(m.ring("host1"));
        w.join(10000);
        assertFalse(w.isAlive());
        assertThat(w.error.get(), nullValue());
    }

    @Test
    void testRingWithoutHostEndsWaiting() throws Exception {
        final PhoneHomeMonitor m = new PhoneHomeMonitor(true, 1);
        final Waiter w = new Waiter(m, "host1");
        awaitWaiting(w);

        m.ring();

        w.join(10000);
        assertFalse(w.isAlive());
        assertThat(w.error.get(), nullValue());
    }

    @Test
    void testInterruptEndsWaitingWithAnError() throws Exception {
        final PhoneHomeMonitor m = new PhoneHomeMonitor(true, 1);
        final Waiter w = new Waiter(m, "host1");
        awaitWaiting(w);

        m.interrupt();

        w.join(10000);
        assertFalse(w.isAlive());
        assertThat(w.error.get(), instanceOf(InterruptedException.class));
        assertThat(w.error.get().getMessage(), containsString("interrupted"));
    }

    @Test
    void testNoWaitingIfNotActivated() throws Exception {
        final PhoneHomeMonitor m = new PhoneHomeMonitor(false, 1);

        m.waitForPhoneHome("host1", logger);

        assertFalse(log().contains("Waiting for"));
    }

    @Test
    void testNoTimeoutIfNotActivatedWithoutTimeout() throws Exception {
        // Agents without phone home use a timeout of 0. Repeat for a while,
        // so that the clock ticks during some of the calls.
        final PhoneHomeMonitor m = new PhoneHomeMonitor(false, 0);
        final long end = System.currentTimeMillis() + 200;
        while (System.currentTimeMillis() < end) {
            m.waitForPhoneHome("host1", logger);
        }

        assertThat(log(), not(containsString("Waiting for")));
    }

    @Test
    void testWaitingForSeveralHostsEndsWhenAllHavePhonedHome() throws Exception {
        final PhoneHomeMonitor m = new PhoneHomeMonitor(true, 1);
        m.waitForPhoneHomeMultiple(new ArrayList<>(Arrays.asList("host1", "host2")), logger);
        awaitLog("Waiting for host1 and host2 to phone home.");

        assertTrue(m.ring("host1"));
        awaitLog("Waiting for host2 to phone home.");
        assertTrue(m.ring("host2"));

        final Thread joiner = new Thread(() -> {
            try {
                m.join();
            } catch (InterruptedException x) {
                // ends the joiner
            }
        });
        joiner.start();
        joiner.join(10000);
        assertFalse(joiner.isAlive());
        assertThat(log(), containsString("Finished waiting for phone home"));
    }

    @Test
    void testInvalidArgumentsAreRejected() {
        final PhoneHomeMonitor m = new PhoneHomeMonitor(true, 1);
        assertThrows(IllegalArgumentException.class, () -> m.waitForPhoneHome(null, logger));
        assertThrows(IllegalArgumentException.class, () -> m.waitForPhoneHome("", logger));
        assertThrows(IllegalArgumentException.class, () -> m.waitForPhoneHomeMultiple(null, logger));
        assertThrows(IllegalArgumentException.class, () -> m.waitForPhoneHomeMultiple(new ArrayList<>(), logger));
        assertThrows(
                IllegalArgumentException.class,
                () -> m.waitForPhoneHomeMultiple(new ArrayList<>(Arrays.asList("host1", "")), logger));
        assertThrows(
                IllegalArgumentException.class,
                () -> m.waitForPhoneHomeMultiple(new ArrayList<>(Arrays.asList("host1", null)), logger));
    }

    private String log() {
        return out.toString(StandardCharsets.UTF_8);
    }

    private void awaitLog(String text) throws InterruptedException {
        final long end = System.currentTimeMillis() + 10000;
        while (!log().contains(text) && System.currentTimeMillis() < end) {
            Thread.sleep(20);
        }
        assertThat(log(), containsString(text));
    }

    /** Waits until the waiter has started waiting. */
    private void awaitWaiting(Waiter w) throws InterruptedException {
        awaitLog("Waiting for " + w.who + " to phone home.");
    }

    /** Waits for a phone home in its own thread. */
    private final class Waiter extends Thread {
        final String who;
        final AtomicReference<Throwable> error = new AtomicReference<>();
        private final PhoneHomeMonitor m;

        Waiter(PhoneHomeMonitor m, String who) {
            this.m = m;
            this.who = who;
            setDaemon(true);
            start();
        }

        @Override
        public void run() {
            try {
                m.waitForPhoneHome(who, logger);
            } catch (Throwable t) {
                error.set(t);
            }
        }
    }
}
