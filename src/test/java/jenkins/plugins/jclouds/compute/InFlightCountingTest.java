package jenkins.plugins.jclouds.compute;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.instanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.common.StandardUsernameCredentials;
import com.cloudbees.plugins.credentials.impl.UsernamePasswordCredentialsImpl;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.Node;
import hudson.model.Result;
import hudson.model.labels.LabelAtom;
import hudson.model.queue.QueueTaskFuture;
import hudson.slaves.Cloud;
import hudson.slaves.ComputerLauncher;
import hudson.slaves.NodeProvisioner.PlannedNode;
import hudson.util.OneShotEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import jenkins.plugins.jclouds.compute.internal.JCloudsNodeMetadata;
import jenkins.plugins.jclouds.compute.internal.RunningNode;
import jenkins.plugins.jclouds.internal.CredentialsHelper;
import org.jclouds.compute.domain.NodeMetadata;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * An instance, which is still being created, must count only once against the instance caps:
 * jclouds lists it as soon as it exists, but only returns it after it is running and its init
 * script has finished.
 *
 * <p>The cloud uses jclouds' in-memory "stub" provider. {@link CreatingTemplate} creates real
 * stub instances, so the test controls, whether a provisioning in flight has its instance yet.
 */
@WithJenkins
class InFlightCountingTest {

    @TempDir
    Path tmp;

    /** @return A new directory for an agent's file system root. */
    private String agentDir() throws IOException {
        return Files.createTempDirectory(tmp, "agent").toString();
    }

    private static final String CLOUD = "stubcloud";

    private final OneShotEvent release = new OneShotEvent();
    private final List<CreatingTemplate> created = new ArrayList<>();

    @AfterEach
    void releaseProvisioning() {
        for (CreatingTemplate t : created) {
            t.createPermits.release(100);
        }
        release.signal();
    }

    @Test
    void testInstanceBeingCreatedCountsOnceAgainstCloudCap(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 2);
        final CreatingTemplate t = template(c, 0, null);
        t.createPermits.release(1);

        assertThat(provision(c, 1), hasSize(1));
        awaitCondition(() -> t.created.get() == 1, "instance created");
        assertThat(c.getRunningNodesCount(), equalTo(1));
        assertThat(c.getOccupancy().total(), equalTo(1));

        // The instance being created must not use up the second slot.
        assertThat(provision(c, 1), hasSize(1));
        assertThat(provision(c, 1), hasSize(0));
    }

    @Test
    void testInstanceBeingCreatedCountsOnceAgainstTemplateCap(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 10);
        final CreatingTemplate t = template(c, 2, null);
        t.createPermits.release(1);

        assertThat(provision(c, 1), hasSize(1));
        awaitCondition(() -> t.created.get() == 1, "instance created");
        assertThat(c.getOccupancy().of("tpl-a"), equalTo(1));
        assertThat(c.checkCapacity(t), equalTo(JCloudsCloud.Capacity.OK));

        assertThat(provision(c, 1), hasSize(1));
        assertThat(c.checkCapacity(t), equalTo(JCloudsCloud.Capacity.TEMPLATE_CAP_REACHED));
    }

    @Test
    void testProvisioningWithoutInstanceIsCounted(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 2);
        template(c, 0, null);

        assertThat(provision(c, 5), hasSize(2));
        assertThat(c.getOccupancy().total(), equalTo(2));
        assertThat(provision(c, 1), hasSize(0));
    }

    @Test
    void testExistingInstancesDoNotHideProvisionings(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 2);
        final CreatingTemplate t = template(c, 0, null);
        startNodes(c, "tpl-a", 1); // an instance without agent, which existed before

        assertThat(provision(c, 5), hasSize(1));
        assertThat(c.getOccupancy().total(), equalTo(2));

        t.createPermits.release(1);
        awaitCondition(() -> t.created.get() == 1, "instance created");
        assertThat(c.getOccupancy().total(), equalTo(2));
        assertThat(provision(c, 1), hasSize(0));
    }

    @Test
    void testSupplementalNodesDoNotHideProvisionings(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 3);
        template(c, 0, null);
        final FreeStyleBuild build = j.buildAndAssertSuccess(j.createFreeStyleProject());

        assertThat(provision(c, 1), hasSize(1));
        // While the provisioning is in flight, a build starts a supplemental node in the same group.
        final List<RunningNode> supplementals = new ArrayList<>();
        for (NodeMetadata md : startNodes(c, "tpl-a", 1)) {
            supplementals.add(new RunningNode(CLOUD, "tpl-a", false, JCloudsNodeMetadata.fromNodeMetadata(md, "")));
        }
        JCloudsCloud.registerSupplementalCleanup(build, supplementals);
        try {
            assertThat(JCloudsCloud.getSupplementalInstanceIds(CLOUD), hasSize(1));
            // Not mistaken for the provisioning's instance: both count against the cloud's cap,
            // only the provisioning against the template's cap.
            assertThat(c.getOccupancy().total(), equalTo(2));
            assertThat(c.getOccupancy().of("tpl-a"), equalTo(1));
        } finally {
            JCloudsCloud.unregisterSupplementalCleanup(build);
        }
    }

    @Test
    void testSupplementalNodesBeingCreatedAreCounted(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 3);
        final CreatingTemplate t = template(c, 0, null);

        final QueueTaskFuture<FreeStyleBuild> f = supplementalBuild(j, 1).scheduleBuild2(0);
        // Counted before its instance exists ...
        awaitCondition(() -> c.getOccupancy().total() == 1, "supplemental node in flight");
        // ... and only once after it exists.
        t.createPermits.release(1);
        awaitCondition(() -> t.created.get() == 1, "instance created");
        assertThat(c.getOccupancy().total(), equalTo(1));
        assertThat(provision(c, 5), hasSize(2));

        release.signal();
        j.assertBuildStatusSuccess(f.get(60, TimeUnit.SECONDS));
        assertThat(JCloudsCloud.getSupplementalInstanceIds(CLOUD), hasSize(0));
    }

    @Test
    void testRegisteredSupplementalNodesDoNotCountAgainstTemplateCap(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 10);
        final CreatingTemplate t = template(c, 1, null);
        final FreeStyleBuild build = j.buildAndAssertSuccess(j.createFreeStyleProject());
        final List<RunningNode> supplementals = new ArrayList<>();
        for (NodeMetadata md : startNodes(c, "tpl-a", 2)) {
            supplementals.add(new RunningNode(CLOUD, "tpl-a", false, JCloudsNodeMetadata.fromNodeMetadata(md, "")));
        }
        JCloudsCloud.registerSupplementalCleanup(build, supplementals);
        try {
            assertThat(c.getOccupancy().total(), equalTo(2));
            assertThat(c.getOccupancy().of("tpl-a"), equalTo(0));
            assertThat(c.checkCapacity(t), equalTo(JCloudsCloud.Capacity.OK));
            assertThat(provision(c, 5), hasSize(1));
        } finally {
            JCloudsCloud.unregisterSupplementalCleanup(build);
        }
    }

    @Test
    void testSupplementalNodesInFlightDoNotCountAgainstTemplateCap(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 10);
        final CreatingTemplate t = template(c, 1, null);

        final QueueTaskFuture<FreeStyleBuild> f = supplementalBuild(j, 1).scheduleBuild2(0);
        awaitCondition(() -> c.getOccupancy().total() == 1, "supplemental node in flight");
        assertThat(c.getOccupancy().of("tpl-a"), equalTo(0));
        t.createPermits.release(1);
        awaitCondition(() -> t.created.get() == 1, "instance created");
        assertThat(c.getOccupancy().of("tpl-a"), equalTo(0));

        assertThat(provision(c, 5), hasSize(1));
        assertThat(c.getOccupancy().total(), equalTo(2));
        assertThat(c.getOccupancy().of("tpl-a"), equalTo(1));

        // Let the build finish, so that it does not write to its directory while Jenkins shuts down.
        release.signal();
        j.assertBuildStatusSuccess(f.get(60, TimeUnit.SECONDS));
    }

    @Test
    void testBuildWrapperRespectsProvisioningsInFlight(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 2);
        template(c, 0, null);
        assertThat(provision(c, 5), hasSize(2));

        final FreeStyleBuild b = j.assertBuildStatus(
                Result.FAILURE, supplementalBuild(j, 1).scheduleBuild2(0).get(60, TimeUnit.SECONDS));
        j.assertLogContains("Instance cap for cloud " + CLOUD + " reached.", b);
    }

    @Test
    void testBuildWrapperMayFillTheCap(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 1);
        final CreatingTemplate t = template(c, 0, null);
        t.createPermits.release(1);
        release.signal();

        j.assertBuildStatusSuccess(supplementalBuild(j, 1).scheduleBuild2(0).get(60, TimeUnit.SECONDS));
        assertThat(t.created.get(), equalTo(1));
    }

    @Test
    void testSeveralProvisioningsInFlight(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 3);
        final CreatingTemplate t = template(c, 0, null);

        // The first provisioning has its instance, the second one not yet.
        t.createPermits.release(1);
        assertThat(provision(c, 1), hasSize(1));
        awaitCondition(() -> t.created.get() == 1, "first instance created");
        assertThat(provision(c, 1), hasSize(1));
        assertThat(c.getOccupancy().total(), equalTo(2));

        assertThat(provision(c, 5), hasSize(1));
        assertThat(c.getOccupancy().total(), equalTo(3));

        // The other instances appear, but nothing is counted twice.
        t.createPermits.release(2);
        awaitCondition(() -> t.created.get() == 3, "all instances created");
        assertThat(c.getRunningNodesCount(), equalTo(3));
        assertThat(c.getOccupancy().total(), equalTo(3));
    }

    @Test
    void testFailedProvisioningIsNoLongerInFlight(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 2);
        final CreatingTemplate t = template(c, 0, null);
        t.createPermits.release(1);

        final Collection<PlannedNode> planned = provision(c, 1);
        awaitCondition(() -> t.created.get() == 1, "instance created");
        release.signal();
        for (PlannedNode p : planned) {
            final ExecutionException e =
                    assertThrows(ExecutionException.class, () -> p.future.get(60, TimeUnit.SECONDS));
            assertThat(e.getCause(), instanceOf(java.io.IOException.class));
        }
        // The instance is left behind, but the provisioning is not counted anymore.
        assertThat(c.getRunningNodesCount(), equalTo(1));
        assertThat(c.getOccupancy().total(), equalTo(1));
    }

    @Test
    void testAddedAgentCountsOnce(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 2);
        final CreatingTemplate t = template(c, 0, j.createComputerLauncher(null), agentDir());
        t.createPermits.release(1);
        release.signal();

        for (PlannedNode p : provision(c, 1)) {
            final Node n = p.future.get(60, TimeUnit.SECONDS);
            assertThat(n, instanceOf(JCloudsSlave.class));
        }
        assertThat(c.getRunningNodesCount(), equalTo(1));
        assertThat(c.getOccupancy().total(), equalTo(1));
        assertThat(provision(c, 1), hasSize(1));
    }

    @Test
    void testManualProvisioningIsCounted(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 1);
        final CreatingTemplate t = template(c, 0, null);

        // Manual and CLI provisioning use doProvisionFromTemplate().
        final Thread manual = new Thread(() -> {
            try {
                c.doProvisionFromTemplate(t);
            } catch (java.io.IOException expected) {
                // simulated failure
            }
        });
        manual.start();
        awaitCondition(() -> c.getOccupancy().total() == 1, "manual provisioning in flight");
        assertThat(c.checkCapacity(t), equalTo(JCloudsCloud.Capacity.CLOUD_CAP_REACHED));
        assertThat(provision(c, 1), hasSize(0));

        // Its instance appears and is counted once.
        t.createPermits.release(1);
        awaitCondition(() -> t.created.get() == 1, "instance created");
        assertThat(c.getOccupancy().total(), equalTo(1));

        release.signal();
        manual.join(60000);
        assertThat(c.getOccupancy().total(), equalTo(1)); // the instance left behind
    }

    /** A job, which starts supplemental nodes of tpl-a. */
    private static FreeStyleProject supplementalBuild(JenkinsRule j, int count) throws Exception {
        final FreeStyleProject p = j.createFreeStyleProject();
        p.getBuildWrappersList()
                .add(new JCloudsBuildWrapper(List.of(new InstancesToRun(CLOUD, "tpl-a", null, count, false))));
        return p;
    }

    private CreatingTemplate template(JCloudsCloud c, int cap, ComputerLauncher launcher) {
        return template(c, cap, launcher, null);
    }

    private CreatingTemplate template(JCloudsCloud c, int cap, ComputerLauncher launcher, String fsRoot) {
        final CreatingTemplate t = new CreatingTemplate("tpl-a", "a", release, launcher, fsRoot);
        t.setInstanceCap(cap);
        c.addTemplate(t);
        created.add(t);
        return t;
    }

    private static Collection<PlannedNode> provision(JCloudsCloud c, int workload) {
        return c.provision(new Cloud.CloudState(new LabelAtom("a"), 0), workload);
    }

    private static void awaitCondition(BooleanSupplier condition, String what) throws InterruptedException {
        final long end = System.currentTimeMillis() + 60000;
        while (!condition.getAsBoolean() && System.currentTimeMillis() < end) {
            Thread.sleep(100);
        }
        assertTrue(condition.getAsBoolean(), "Timeout waiting for: " + what);
    }

    private static JCloudsCloud createCloud(JenkinsRule j, int instanceCap) throws Exception {
        // The stub provider keeps its nodes per identity for the whole JVM, so use a fresh one.
        final StandardUsernameCredentials suc = new UsernamePasswordCredentialsImpl(
                CredentialsScope.SYSTEM, null, "stub", "identity-" + UUID.randomUUID(), "credential");
        final String cid = CredentialsHelper.storeCredentials(suc);
        final JCloudsCloud c = new JCloudsCloud(
                CLOUD,
                "stub",
                cid,
                null,
                null,
                instanceCap,
                CloudInstanceDefaults.DEFAULT_INSTANCE_RETENTION_TIME_IN_MINUTES,
                CloudInstanceDefaults.DEFAULT_ERROR_RETENTION_TIME_IN_MINUTES,
                600 * 1000,
                600 * 1000,
                null,
                "pfx",
                true,
                new ArrayList<>());
        j.jenkins.clouds.add(c);
        return c;
    }

    private static Set<? extends NodeMetadata> startNodes(JCloudsCloud c, String templateName, int count)
            throws Exception {
        return c.getCompute().createNodesInGroup(c.prependGroupPrefix(templateName), count);
    }
}
