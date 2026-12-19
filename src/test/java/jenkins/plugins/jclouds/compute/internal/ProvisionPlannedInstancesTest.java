package jenkins.plugins.jclouds.compute.internal;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.base.Function;
import com.google.common.base.Supplier;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.Iterables;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.common.util.concurrent.MoreExecutors;
import hudson.util.StreamTaskListener;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import jenkins.plugins.jclouds.internal.TaskListenerLogger;
import org.jclouds.compute.domain.NodeMetadata;
import org.jclouds.compute.domain.NodeMetadataBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * {@link ProvisionPlannedInstancesAndDestroyAllOnError} launches the supplemental nodes of a build.
 */
class ProvisionPlannedInstancesTest {

    private final ListeningExecutorService executor = MoreExecutors.listeningDecorator(Executors.newCachedThreadPool());
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final TaskListenerLogger logger =
            new TaskListenerLogger(new StreamTaskListener(out, StandardCharsets.UTF_8));
    private final List<RunningNode> terminated = new CopyOnWriteArrayList<>();
    private final Function<Iterable<RunningNode>, Void> terminate = nodes -> {
        Iterables.addAll(terminated, nodes);
        return null;
    };
    private final ProvisionPlannedInstancesAndDestroyAllOnError provisioner =
            new ProvisionPlannedInstancesAndDestroyAllOnError(executor, logger, terminate);

    @AfterEach
    void shutdown() {
        executor.shutdownNow();
    }

    @Test
    void testAllNodesAreLaunched() {
        final AtomicInteger n = new AtomicInteger();

        final Iterable<RunningNode> nodes =
                provisioner.apply(List.of(new NodePlan("cloud", "tpl", 2, false, () -> node(n.incrementAndGet()))));

        assertThat(Iterables.size(nodes), equalTo(2));
        assertThat(log(), containsString("Launching 2 supplemental nodes from template tpl in cloud cloud"));
        assertThat(log(), containsString("launched 2 supplemental nodes"));
        assertThat(terminated, empty());
    }

    @Test
    void testExceptionsAreRetriedAndLoggedWithTheirMessage() {
        final AtomicInteger attempts = new AtomicInteger();
        final Supplier<JCloudsNodeMetadata> failing = () -> {
            attempts.incrementAndGet();
            throw new IllegalStateException("disk 100% full");
        };

        final IllegalStateException x = assertThrows(
                IllegalStateException.class,
                () -> provisioner.apply(List.of(new NodePlan("cloud", "tpl", 1, false, failing))));

        assertThat(x.getMessage(), equalTo("One or more nodes failed to launch."));
        assertThat(attempts.get(), equalTo(5));
        assertThat(log(), containsString("Exception creating a node: disk 100% full"));
    }

    @Test
    void testErrorsNameTheTemplateAndTheCloud() {
        final Supplier<JCloudsNodeMetadata> failing = () -> {
            throw new LinkageError("broken provider");
        };

        assertThrows(
                IllegalStateException.class,
                () -> provisioner.apply(List.of(new NodePlan("cloud", "tpl", 2, false, failing))));

        assertThat(
                log(),
                containsString("Error launching supplemental node #1 of 2 from template tpl in cloud cloud: "
                        + "java.lang.LinkageError: broken provider"));
        assertThat(log(), not(containsString("node #0")));
    }

    @Test
    void testLaunchedNodesAreTerminatedWhenAnotherOneFails() {
        final IllegalStateException x = assertThrows(
                IllegalStateException.class,
                () -> provisioner.apply(List.of(
                        new NodePlan("cloud", "good", 1, false, () -> node(1)),
                        new NodePlan("cloud", "bad", 1, false, () -> null))));

        assertThat(x.getMessage(), equalTo("One or more nodes failed to launch."));
        assertThat(terminated, hasSize(1));
        assertThat(terminated.get(0).getTemplateName(), equalTo("good"));
    }

    @Test
    void testAnInterruptIsKeptForTheCaller() throws Exception {
        final CountDownLatch launching = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final Supplier<JCloudsNodeMetadata> slow = () -> {
            launching.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return node(1);
        };
        final AtomicReference<Iterable<RunningNode>> result = new AtomicReference<>();
        final AtomicBoolean interrupted = new AtomicBoolean();
        final Thread t = new Thread(() -> {
            result.set(provisioner.apply(List.of(new NodePlan("cloud", "tpl", 1, false, slow))));
            interrupted.set(Thread.currentThread().isInterrupted());
        });
        t.start();
        assertTrue(launching.await(10, TimeUnit.SECONDS));

        t.interrupt();
        Thread.sleep(600);
        release.countDown();
        t.join(10000);

        // The launched node is returned, so that the caller can terminate it.
        assertThat(ImmutableList.copyOf(result.get()), hasSize(1));
        assertTrue(interrupted.get(), "the interrupt got lost");
        assertThat(log(), containsString("Interrupted while waiting for the supplemental nodes to launch"));
    }

    private static JCloudsNodeMetadata node(int i) {
        final NodeMetadata md = new NodeMetadataBuilder()
                .id("node-" + i)
                .name("node-" + i)
                .status(NodeMetadata.Status.RUNNING)
                .build();
        return JCloudsNodeMetadata.fromNodeMetadata(md, "");
    }

    private String log() {
        return out.toString(StandardCharsets.UTF_8);
    }
}
