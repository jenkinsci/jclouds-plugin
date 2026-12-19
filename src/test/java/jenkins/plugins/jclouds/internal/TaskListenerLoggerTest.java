package jenkins.plugins.jclouds.internal;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.emptyString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.util.StreamTaskListener;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/**
 * {@link TaskListenerLogger} writes the messages of jclouds to the log of a build.
 */
class TaskListenerLoggerTest {

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final TaskListenerLogger logger =
            new TaskListenerLogger(new StreamTaskListener(out, StandardCharsets.UTF_8));

    @Test
    void testMessagesAreFormatted() {
        logger.info("launched %d node%s", 2, "s");
        logger.warn("%s is slow", "provider");
        logger.error("%s failed", "launch");

        final String log = log();
        assertThat(log, containsString("launched 2 nodes"));
        assertThat(log, containsString("provider is slow"));
        assertThat(log, containsString("launch failed"));
    }

    @Test
    void testExceptionsAreLoggedThemselvesNotOnlyTheirCause() {
        logger.warn(new IOException("disk full"), "Could not create %s", "node");
        logger.error(new IllegalStateException("no address"), "Could not connect");

        final String log = log();
        assertThat(log, containsString("Could not create node: java.io.IOException: disk full"));
        assertThat(log, containsString("Could not connect: java.lang.IllegalStateException: no address"));
        assertThat(log, not(containsString("null")));
    }

    @Test
    void testDebugAndTraceAreNotLogged() {
        logger.debug("debug %s", "message");
        logger.trace("trace %s", "message");

        assertThat(log(), emptyString());
        assertFalse(logger.isDebugEnabled());
        assertFalse(logger.isTraceEnabled());
        assertTrue(logger.isInfoEnabled());
        assertTrue(logger.isWarnEnabled());
        assertTrue(logger.isErrorEnabled());
        assertThat(logger.getCategory(), equalTo(null));
    }

    private String log() {
        return out.toString(StandardCharsets.UTF_8);
    }
}
