package jenkins.plugins.jclouds.compute;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.common.StandardUsernameCredentials;
import com.cloudbees.plugins.credentials.impl.UsernamePasswordCredentialsImpl;
import hudson.Launcher;
import hudson.model.AbstractBuild;
import hudson.model.BuildListener;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.Label;
import hudson.model.Node;
import hudson.slaves.Cloud;
import hudson.slaves.NodeProvisioner.PlannedNode;
import hudson.slaves.RetentionStrategy;
import hudson.util.OneShotEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import jenkins.model.Jenkins;
import jenkins.plugins.jclouds.internal.CredentialsHelper;
import org.htmlunit.html.HtmlForm;
import org.jclouds.compute.domain.NodeMetadata;
import org.jenkinsci.plugins.cloudstats.ProvisioningActivity;
import org.jenkinsci.plugins.cloudstats.TrackedPlannedNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestBuilder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * JENKINS-49658: Idle agents of one template must not starve builds needing another template.
 *
 * <p>Agents are created from nodes of jclouds' in-memory "stub" compute provider and connected
 * with a local agent process, so they are really online and idle. Their retention strategy is
 * disabled, so only the code under test terminates them.
 */
@WithJenkins
class ReclaimIdleAgentsTest {

    @TempDir
    Path tmp;

    /** @return A new directory for an agent's file system root. */
    private String agentDir() throws IOException {
        return Files.createTempDirectory(tmp, "agent").toString();
    }

    private static final String CLOUD = "stubcloud";

    private final OneShotEvent release = new OneShotEvent();

    @AfterEach
    void releaseProvisioning() {
        release.signal();
    }

    @Test
    void testDisabledByDefault(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 2, false);
        assertThat(c.isReclaimIdleAgents(), equalTo(false));
        addTemplates(c, 0);
        startAgent(j, c, "tpl-a", "a");
        startAgent(j, c, "tpl-a", "a");

        assertThat(provision(c, "b", 1), hasSize(0));
        assertThat(agents(j, "tpl-a"), hasSize(2));
        assertThat(pendingDelete(j), equalTo(0));
    }

    @Test
    void testIdleAgentOfOtherTemplateIsTerminated(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 2, true);
        addTemplates(c, 0);
        startAgent(j, c, "tpl-a", "a");
        startAgent(j, c, "tpl-a", "a");
        final FreeStyleProject waiting = queueBuild(j, "b");

        // First round: the cap is reached, so an idle agent of tpl-a is terminated.
        assertThat(provision(c, "b", 1), hasSize(0));
        awaitCondition(() -> agents(j, "tpl-a").size() == 1, "one agent of tpl-a terminated");
        assertThat(c.getRunningNodesCount(), equalTo(1));

        assertThat(c.getReservedSlots(label("b")), equalTo(1));

        // Next round: the freed capacity is used for tpl-b.
        assertThat(templatesOf(provision(c, "b", 1)), equalTo(List.of("tpl-b")));
        assertThat(c.getReservedSlots(label("b")), equalTo(0));
        j.jenkins.getQueue().cancel(waiting);
    }

    @Test
    void testOnlyAsManyAgentsAsNeededAreTerminated(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 3, true);
        addTemplates(c, 0);
        for (int i = 0; i < 3; i++) {
            startAgent(j, c, "tpl-a", "a");
        }
        queueBuild(j, "b");

        provision(c, "b", 1);
        // Further provisioning rounds while the agent is terminated, must not terminate another one.
        provision(c, "b", 1);
        provision(c, "b", 1);
        awaitCondition(() -> agents(j, "tpl-a").size() <= 2, "one agent of tpl-a terminated");
        assertThat(agents(j, "tpl-a").stream().filter(a -> !a.isPendingDelete()).count(), equalTo(2L));
    }

    @Test
    void testWorkloadOfSeveralAgents(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 3, true);
        addTemplates(c, 0);
        for (int i = 0; i < 3; i++) {
            startAgent(j, c, "tpl-a", "a");
        }

        // tpl-b has one executor, so two agents are needed for a workload of 2.
        provision(c, "b", 2);
        assertThat(pendingDelete(j) + (3 - agents(j, "tpl-a").size()), equalTo(2));
    }

    @Test
    void testAgentsMatchingTheLabelAreKept(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 1, true);
        c.addTemplate(new BlockingTemplate("tpl-a", "a common", release));
        c.addTemplate(new BlockingTemplate("tpl-b", "b common", release));
        startAgent(j, c, "tpl-a", "a common");

        assertThat(provision(c, "common", 1), hasSize(0));
        assertThat(pendingDelete(j), equalTo(0));
    }

    @Test
    void testBusyAgentsAreKept(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 1, true);
        addTemplates(c, 0);
        final JCloudsSlave agent = startAgent(j, c, "tpl-a", "a");

        final OneShotEvent started = new OneShotEvent();
        final OneShotEvent finish = new OneShotEvent();
        final FreeStyleProject p = j.createFreeStyleProject();
        p.setAssignedNode(agent);
        p.getBuildersList().add(new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                    throws InterruptedException {
                started.signal();
                finish.block();
                return true;
            }
        });
        final FreeStyleBuild b = p.scheduleBuild2(0).waitForStart();
        started.block(60000);
        try {
            assertThat(provision(c, "b", 1), hasSize(0));
            assertThat(pendingDelete(j), equalTo(0));
        } finally {
            finish.signal();
        }
        j.assertBuildStatusSuccess(j.waitForCompletion(b));
    }

    @Test
    void testNothingIsTerminatedIfTheWantedTemplateIsAtItsCap(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 2, true);
        addTemplates(c, 1);
        startAgent(j, c, "tpl-a", "a");
        startNodes(c, "tpl-b", 1);

        assertThat(provision(c, "b", 1), hasSize(0));
        assertThat(pendingDelete(j), equalTo(0));
    }

    @Test
    void testAgentsKeptForeverAreKept(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 2, true, -1);
        addTemplates(c, 0);
        // Kept forever by the template's override and by the cloud's retention time.
        startAgent(j, c, "tpl-a", "a", -1);
        startAgent(j, c, "tpl-a", "a", null);

        assertThat(provision(c, "b", 1), hasSize(0));
        assertThat(pendingDelete(j), equalTo(0));
        assertThat(agents(j, "tpl-a"), hasSize(2));
    }

    @Test
    void testFreedCapacityIsReservedForTheLabel(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 2, true);
        addTemplates(c, 0);
        c.addTemplate(new BlockingTemplate("tpl-c", "c", release));
        startAgent(j, c, "tpl-a", "a");
        startNodes(c, "tpl-a", 1); // running, but no idle agent that could be terminated
        queueBuild(j, "b");
        queueBuild(j, "c");

        assertThat(provision(c, "b", 1), hasSize(0));
        awaitCondition(() -> c.getReservedSlots(label("b")) == 1, "capacity freed for label b");

        // Other labels and builds without a label must not take the freed capacity.
        assertThat(provision(c, "c", 1), hasSize(0));
        assertThat(c.provision(new Cloud.CloudState(null, 0), 1), hasSize(0));
        assertThat(c.checkCapacity(c.getTemplate("tpl-c")), equalTo(JCloudsCloud.Capacity.CLOUD_CAP_REACHED));

        assertThat(templatesOf(provision(c, "b", 1)), equalTo(List.of("tpl-b")));
        assertThat(c.getReservedSlots(label("b")), equalTo(0));
    }

    @Test
    void testReservationEndsWhenNoBuildIsWaiting(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 2, true);
        addTemplates(c, 0);
        c.addTemplate(new BlockingTemplate("tpl-c", "c", release));
        startAgent(j, c, "tpl-a", "a");
        startNodes(c, "tpl-a", 1);
        final FreeStyleProject waiting = queueBuild(j, "b");

        assertThat(provision(c, "b", 1), hasSize(0));
        awaitCondition(() -> c.getReservedSlots(label("b")) == 1, "capacity freed for label b");

        // The build for label b is cancelled, so label c may use the freed capacity.
        j.jenkins.getQueue().cancel(waiting);
        awaitCondition(
                () -> j.jenkins.getQueue().countBuildableItemsFor(label("b")) == 0, "build for label b cancelled");
        assertThat(templatesOf(provision(c, "c", 1)), equalTo(List.of("tpl-c")));
        assertThat(c.getReservedSlots(label("b")), equalTo(0));
    }

    @Test
    void testReservationExpires(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 2, true);
        addTemplates(c, 0);
        startAgent(j, c, "tpl-a", "a");
        startNodes(c, "tpl-a", 1);
        queueBuild(j, "b");

        assertThat(provision(c, "b", 1), hasSize(0));
        awaitCondition(() -> c.getReservedSlots(label("b")) == 1, "capacity freed for label b");

        c.purgeReservations(System.currentTimeMillis() + JCloudsCloud.RESERVATION_TIMEOUT - 60000);
        assertThat(c.getReservedSlots(label("b")), equalTo(1));
        c.purgeReservations(System.currentTimeMillis() + JCloudsCloud.RESERVATION_TIMEOUT + 60000);
        assertThat(c.getReservedSlots(label("b")), equalTo(0));
    }

    @Test
    void testOtherLabelCanReclaimForItself(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 2, true);
        addTemplates(c, 0);
        c.addTemplate(new BlockingTemplate("tpl-c", "c", release));
        startAgent(j, c, "tpl-a", "a");
        startAgent(j, c, "tpl-a", "a");
        queueBuild(j, "b");
        queueBuild(j, "c");

        provision(c, "b", 1);
        provision(c, "c", 1);
        awaitCondition(() -> agents(j, "tpl-a").isEmpty(), "both agents of tpl-a terminated");
        awaitCondition(
                () -> c.getReservedSlots(label("b")) == 1 && c.getReservedSlots(label("c")) == 1,
                "capacity freed for labels b and c");

        assertThat(templatesOf(provision(c, "c", 1)), equalTo(List.of("tpl-c")));
        assertThat(templatesOf(provision(c, "b", 1)), equalTo(List.of("tpl-b")));
    }

    @Test
    void testNothingIsTerminatedWithoutLabel(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 1, true);
        addTemplates(c, 0);
        startAgent(j, c, "tpl-a", "a");

        assertThat(c.reclaimIdleAgents(null, 1), equalTo(0));
        assertThat(pendingDelete(j), equalTo(0));
    }

    @Test
    void testReclaimWithoutDelay(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 1, true);
        addTemplates(c, 0);
        startAgent(j, c, "tpl-a", "a");
        c.setNoDelayProvisioning(true);
        final FreeStyleProject waiting = queueBuild(j, "b");

        // Without any periodic provisioning round: the idle agent is terminated and its capacity used at once.
        awaitCondition(
                () -> agents(j, "tpl-a").isEmpty() && c.getOccupancy().of("tpl-b") == 1,
                "agent of tpl-a replaced by one of tpl-b");
        // Repeated provisioning rounds terminate nothing else and plan no further agent.
        Thread.sleep(3000);
        assertThat(c.getOccupancy().total(), equalTo(1));
        assertThat(c.getReservedSlots(label("b")), equalTo(0));
        j.jenkins.getQueue().cancel(waiting);
    }

    @Test
    void testConfigRoundtrip(JenkinsRule j) throws Exception {
        TestHelper.createTestCloudWithTemplate(j, "foo");
        JCloudsCloud.getByName("foo").setReclaimIdleAgents(true);

        j.submit(j.createWebClient().goTo("manage/cloud/foo/configure").getFormByName("config"));
        assertThat(JCloudsCloud.getByName("foo").isReclaimIdleAgents(), equalTo(true));

        final HtmlForm f =
                j.createWebClient().goTo("manage/cloud/foo/configure").getFormByName("config");
        f.getInputByName("_.reclaimIdleAgents").setChecked(false);
        j.submit(f);
        assertThat(JCloudsCloud.getByName("foo").isReclaimIdleAgents(), equalTo(false));
    }

    private void addTemplates(JCloudsCloud c, int capOfB) {
        c.addTemplate(new BlockingTemplate("tpl-a", "a", release));
        final BlockingTemplate b = new BlockingTemplate("tpl-b", "b", release);
        b.setInstanceCap(capOfB);
        c.addTemplate(b);
    }

    private static Collection<PlannedNode> provision(JCloudsCloud c, String label, int workload) {
        return c.provision(new Cloud.CloudState(label(label), 0), workload);
    }

    /** The label as used by the queue, which compares labels by identity. */
    private static Label label(String expression) {
        return Jenkins.get().getLabel(expression);
    }

    /** Queues a build, which waits for an agent with the label. */
    private static FreeStyleProject queueBuild(JenkinsRule j, String label) throws Exception {
        final FreeStyleProject p = j.createFreeStyleProject();
        p.setAssignedLabel(label(label));
        p.scheduleBuild2(0);
        awaitCondition(
                () -> j.jenkins.getQueue().countBuildableItemsFor(label(label)) > 0,
                "build waiting for label " + label);
        return p;
    }

    private static List<String> templatesOf(Collection<PlannedNode> planned) {
        final List<String> ret = new ArrayList<>();
        for (PlannedNode p : planned) {
            ret.add(((TrackedPlannedNode) p).getId().getTemplateName());
        }
        return ret;
    }

    private static List<JCloudsSlave> agents(JenkinsRule j, String templateName) {
        return j.jenkins.getNodes().stream()
                .filter(n -> n instanceof JCloudsSlave)
                .map(n -> (JCloudsSlave) n)
                .filter(n -> n.getNodeName().contains(templateName))
                .collect(Collectors.toList());
    }

    private static int pendingDelete(JenkinsRule j) {
        int ret = 0;
        for (Node n : j.jenkins.getNodes()) {
            if (n instanceof JCloudsSlave && ((JCloudsSlave) n).isPendingDelete()) {
                ret++;
            }
        }
        return ret;
    }

    private static void awaitCondition(BooleanSupplier condition, String what) throws InterruptedException {
        final long end = System.currentTimeMillis() + 60000;
        while (!condition.getAsBoolean() && System.currentTimeMillis() < end) {
            Thread.sleep(100);
        }
        assertTrue(condition.getAsBoolean(), "Timeout waiting for: " + what);
    }

    private static JCloudsCloud createCloud(JenkinsRule j, int instanceCap, boolean reclaim) throws Exception {
        return createCloud(j, instanceCap, reclaim, CloudInstanceDefaults.DEFAULT_INSTANCE_RETENTION_TIME_IN_MINUTES);
    }

    private static JCloudsCloud createCloud(JenkinsRule j, int instanceCap, boolean reclaim, int retentionTime)
            throws Exception {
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
                retentionTime,
                CloudInstanceDefaults.DEFAULT_ERROR_RETENTION_TIME_IN_MINUTES,
                600 * 1000,
                600 * 1000,
                null,
                "pfx",
                true,
                new ArrayList<>());
        c.setReclaimIdleAgents(reclaim);
        j.jenkins.clouds.add(c);
        return c;
    }

    private static List<? extends NodeMetadata> startNodes(JCloudsCloud c, String templateName, int count)
            throws Exception {
        return new ArrayList<>(c.getCompute().createNodesInGroup(c.prependGroupPrefix(templateName), count));
    }

    /** Creates a node in the stub provider and an online agent for it in Jenkins. */
    private JCloudsSlave startAgent(JenkinsRule j, JCloudsCloud c, String templateName, String labels)
            throws Exception {
        return startAgent(j, c, templateName, labels, 5);
    }

    private JCloudsSlave startAgent(
            JenkinsRule j, JCloudsCloud c, String templateName, String labels, Integer retentionTime) throws Exception {
        final NodeMetadata md = startNodes(c, templateName, 1).get(0);
        final JCloudsSlave agent = new JCloudsSlave(
                new ProvisioningActivity.Id(CLOUD, templateName),
                CLOUD,
                agentDir(),
                md,
                labels,
                "Description",
                "1",
                false /* stopOnTerminate */,
                retentionTime /* overrideRetentionTime */,
                null /* jvmOptions */,
                false /* waitPhoneHome */,
                0 /* waitPhoneHomeTimeout */,
                null /* credentialsId */,
                Node.Mode.NORMAL,
                null /* preferredAddress */,
                false /* useJnlp */,
                false /* jnlpProvisioning */,
                null /* jnlpProvisioningNonce */);
        agent.setLauncher(j.createComputerLauncher(null));
        agent.setRetentionStrategy(RetentionStrategy.NOOP);
        j.jenkins.addNode(agent);
        j.waitOnline(agent);
        return agent;
    }
}
