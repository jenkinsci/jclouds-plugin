package jenkins.plugins.jclouds.compute;

import static com.google.common.collect.Iterables.getOnlyElement;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.anyOf;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.common.StandardUsernameCredentials;
import com.cloudbees.plugins.credentials.impl.UsernamePasswordCredentialsImpl;
import hudson.Launcher;
import hudson.model.AbstractBuild;
import hudson.model.BuildListener;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.ParametersAction;
import hudson.model.ParametersDefinitionProperty;
import hudson.model.Result;
import hudson.model.StringParameterDefinition;
import hudson.model.StringParameterValue;
import hudson.model.queue.QueueTaskFuture;
import hudson.slaves.Cloud;
import hudson.slaves.NodeProvisioner.PlannedNode;
import hudson.util.OneShotEvent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import jenkins.plugins.jclouds.compute.internal.JCloudsNodeMetadata;
import jenkins.plugins.jclouds.compute.internal.RunningNode;
import jenkins.plugins.jclouds.internal.CredentialsHelper;
import org.jclouds.compute.RunNodesException;
import org.jclouds.compute.domain.ComputeMetadata;
import org.jclouds.compute.domain.NodeMetadata;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestBuilder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Supplemental instances, which {@link JCloudsBuildWrapper} starts for a build and terminates
 * afterwards. The cloud uses jclouds' in-memory "stub" provider.
 */
@WithJenkins
class JCloudsBuildWrapperTest {

    /** Unique per test class run, because the cleanup registry is static for the whole JVM. */
    private static final String CLOUD = "wrappercloud-" + UUID.randomUUID();

    @Test
    void testInstancesRunDuringTheBuildAndAreDestroyedAfterwards(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 10);
        c.addTemplate(new SupplementalTemplate("tpl", false));
        final Map<String, String> env = new ConcurrentHashMap<>();
        final FreeStyleProject p = project(j, env, new InstancesToRun(CLOUD, "tpl", null, 2, false));
        final List<String> addresses = recordAddresses(p, c);

        final FreeStyleBuild b = j.buildAndAssertSuccess(p);

        assertThat(addresses, hasSize(2));
        assertThat(List.of(env.get("JCLOUDS_IPS").split(",")), containsInAnyOrder(addresses.toArray()));
        assertThat(running(c), empty());
        assertThat(JCloudsCloud.getSupplementalInstanceIds(CLOUD), empty());
        j.assertLogContains("Terminating supplemental nodes", b);
    }

    @Test
    void testInstancesToSuspendAreSuspendedAfterTheBuild(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 10);
        c.addTemplate(new SupplementalTemplate("tpl", false));

        j.buildAndAssertSuccess(project(j, null, new InstancesToRun(CLOUD, "tpl", null, 1, true)));

        assertThat(statuses(c), equalTo(List.of(NodeMetadata.Status.SUSPENDED)));
    }

    @Test
    void testEnvironmentVariableCanBeRenamed(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 10);
        c.addTemplate(new SupplementalTemplate("tpl", false));
        final Map<String, String> env = new ConcurrentHashMap<>();
        final FreeStyleProject p = project(j, env, new InstancesToRun(CLOUD, "tpl", null, 1, false));
        final JCloudsBuildWrapper w = p.getBuildWrappersList().get(JCloudsBuildWrapper.class);
        w.setEnvVarName("MY_IPS");
        w.setIndexName("MY_INDEX");
        w.setPublishMeta("BUILD_ID");
        // The stub provider removes terminated instances soon, so the address is recorded during the build.
        final List<String> addresses = recordAddresses(p, c);

        j.buildAndAssertSuccess(p);

        assertThat(env.get("MY_IPS"), equalTo(getOnlyElement(addresses)));
        assertFalse(env.containsKey("JCLOUDS_IPS"));
    }

    @Test
    void testTemplateNameMayUseBuildParameters(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 10);
        final SupplementalTemplate t = new SupplementalTemplate("tpl-b", false);
        c.addTemplate(t);
        final FreeStyleProject p = project(j, null, new InstancesToRun(CLOUD, null, "tpl-${FLAVOR}", 1, false));
        p.addProperty(new ParametersDefinitionProperty(new StringParameterDefinition("FLAVOR", "a")));

        j.assertBuildStatusSuccess(p.scheduleBuild2(0, new ParametersAction(new StringParameterValue("FLAVOR", "b"))));

        assertThat(running(c), empty());
        assertThat(t.created.get(), equalTo(1));
    }

    @Test
    void testUnknownCloudFailsTheBuild(JenkinsRule j) throws Exception {
        createCloud(j, 10).addTemplate(new SupplementalTemplate("tpl", false));
        final FreeStyleProject p = project(j, null, new InstancesToRun("nosuchcloud", "tpl", null, 1, false));

        j.assertLogContains("A cloud named nosuchcloud does not exist.", j.buildAndAssertStatus(Result.FAILURE, p));
    }

    @Test
    void testOtherCloudsFailTheBuild(JenkinsRule j) throws Exception {
        createCloud(j, 10).addTemplate(new SupplementalTemplate("tpl", false));
        j.jenkins.clouds.add(new OtherCloud("other"));
        final FreeStyleProject p = project(j, null, new InstancesToRun("other", "tpl", null, 1, false));

        j.assertLogContains(
                "The cloud named other is not controlled by jclouds.", j.buildAndAssertStatus(Result.FAILURE, p));
    }

    @Test
    void testUnknownTemplateFailsTheBuild(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 10);
        c.addTemplate(new SupplementalTemplate("tpl", false));
        final FreeStyleProject p = project(j, null, new InstancesToRun(CLOUD, "nosuchtpl", null, 1, false));

        j.assertLogContains(
                "The cloud named " + CLOUD + " does not provide a template named nosuchtpl.",
                j.buildAndAssertStatus(Result.FAILURE, p));
        assertThat(running(c), empty());
    }

    @Test
    void testInstancesOfSeveralEntriesCountTogetherAgainstTheCap(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 2);
        c.addTemplate(new SupplementalTemplate("tpl", false));
        final FreeStyleProject p = project(
                j,
                null,
                new InstancesToRun(CLOUD, "tpl", null, 1, false),
                new InstancesToRun(CLOUD, "tpl", null, 2, false));

        j.assertLogContains("Instance cap for cloud " + CLOUD + " reached.", j.buildAndAssertStatus(Result.FAILURE, p));
        assertThat(running(c), empty());
    }

    @Test
    void testBuildWaitsUntilTheInstancesHavePhonedHome(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 10);
        c.addTemplate(new SupplementalTemplate("tpl", true));
        final OneShotEvent ran = new OneShotEvent();
        final FreeStyleProject p = project(j, null, new InstancesToRun(CLOUD, "tpl", null, 2, false));
        p.getBuildersList().add(new Signal(ran));

        final QueueTaskFuture<FreeStyleBuild> f = p.scheduleBuild2(0);
        final FreeStyleBuild b = f.waitForStart();
        awaitCondition(() -> names(c).size() == 2 && log(b).contains("to phone home."), "waiting for phone home");
        final List<String> names = names(c);
        assertTrue(c.phoneHomeNotify(names.get(0)));
        Thread.sleep(500);
        assertFalse(ran.isSignaled(), "build continued before all instances phoned home");
        assertTrue(c.phoneHomeNotify(names.get(1)));

        j.assertBuildStatusSuccess(f.get(60, TimeUnit.SECONDS));
        assertTrue(ran.isSignaled());
        j.assertLogContains("Finished waiting for phone home", b);
        assertFalse(c.phoneHomeNotify(names.get(0)), "the monitor is still registered");
        assertThat(running(c), empty());
    }

    @Test
    void testAbortWhileWaitingForPhoneHomeTerminatesTheInstances(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 10);
        c.addTemplate(new SupplementalTemplate("tpl", true));
        final FreeStyleProject p = project(j, null, new InstancesToRun(CLOUD, "tpl", null, 1, false));

        final QueueTaskFuture<FreeStyleBuild> f = p.scheduleBuild2(0);
        final FreeStyleBuild b = f.waitForStart();
        awaitCondition(() -> log(b).contains("to phone home."), "waiting for phone home");
        b.getExecutor().interrupt();

        j.assertBuildStatus(Result.ABORTED, f.get(60, TimeUnit.SECONDS));
        j.assertLogContains("Wait for phone-home aborted", b);
        assertThat(running(c), empty());
        assertThat(JCloudsCloud.getSupplementalInstanceIds(CLOUD), empty());
        assertFalse(c.phoneHomeNotify(getOnlyElement(names(c))), "the monitor is still registered");
    }

    @Test
    void testCleanupSuspendsInstancesOfAbortedBuilds(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 10);
        final FreeStyleProject ap = j.createFreeStyleProject();
        ap.getBuildersList().add(new Abort());
        final FreeStyleBuild aborted = j.buildAndAssertStatus(Result.ABORTED, ap);
        final FreeStyleBuild finished = j.buildAndAssertSuccess(j.createFreeStyleProject());
        JCloudsCloud.registerSupplementalCleanup(
                aborted, List.of(runningNode(c, "a", true), runningNode(c, "b", false)));
        JCloudsCloud.registerSupplementalCleanup(finished, List.of(runningNode(c, "c", false)));
        try {
            JCloudsCloud.cleanupSupplementalNodes();

            assertThat(status(c, "a"), equalTo(NodeMetadata.Status.SUSPENDED));
            assertThat(status(c, "b"), anyOf(equalTo(NodeMetadata.Status.TERMINATED), nullValue()));
            assertThat(status(c, "c"), equalTo(NodeMetadata.Status.RUNNING));
            assertThat(JCloudsCloud.getSupplementalInstanceIds(CLOUD), hasSize(1));
        } finally {
            JCloudsCloud.unregisterSupplementalCleanup(finished);
        }
    }

    @Test
    void testVanishedSupplementalInstanceDoesNotBreakTheCapacityCheck(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 10);
        c.addTemplate(new SupplementalTemplate("tpl", false));
        final FreeStyleBuild other = j.buildAndAssertSuccess(j.createFreeStyleProject());
        final RunningNode gone = runningNode(c, "gone", false);
        JCloudsCloud.registerSupplementalCleanup(other, List.of(gone));
        try {
            // The instance is deleted outside of Jenkins while its build still runs.
            c.getCompute().destroyNode(gone.getNodeId());
            awaitCondition(() -> null == c.getCompute().getNodeMetadata(gone.getNodeId()), "instance gone");

            assertThat(c.getOccupancy().total(), equalTo(0));
            j.buildAndAssertSuccess(project(j, null, new InstancesToRun(CLOUD, "tpl", null, 1, false)));
        } finally {
            JCloudsCloud.unregisterSupplementalCleanup(other);
        }
    }

    @Test
    void testWrapperIsOfferedOnlyWithTemplates(JenkinsRule j) throws Exception {
        final JCloudsBuildWrapper.DescriptorImpl d =
                j.jenkins.getDescriptorByType(JCloudsBuildWrapper.DescriptorImpl.class);
        final FreeStyleProject p = j.createFreeStyleProject();
        final JCloudsCloud c = createCloud(j, 10);
        assertFalse(d.isApplicable(p));

        c.addTemplate(new SupplementalTemplate("tpl", false));
        assertTrue(d.isApplicable(p));
    }

    /** A template whose instances are created directly, without an init script. */
    private static final class SupplementalTemplate extends JCloudsSlaveTemplate {

        /** Number of instances created so far. */
        final transient AtomicInteger created = new AtomicInteger();

        SupplementalTemplate(String name, boolean waitPhoneHome) {
            super(
                    name,
                    "imageId",
                    null,
                    "hardwareId",
                    1,
                    512,
                    "osFamily",
                    "osVersion",
                    "locationId",
                    "a",
                    "Description",
                    null /* initScriptId */,
                    1 /* numExecutors */,
                    false /* stopOnTerminate */,
                    null /* jvmOptions */,
                    false /* preExistingJenkinsUser */,
                    null /* fsRoot */,
                    false /* allowSudo */,
                    false /* installPrivateKey */,
                    null /* overrideRetentionTime */,
                    false /* hasOverrideRetentionTime */,
                    0 /* spoolDelayMs */,
                    false /* assignFloatingIp */,
                    waitPhoneHome,
                    1 /* waitPhoneHomeTimeout */,
                    null /* keyPairName */,
                    false /* assignPublicIp */,
                    null /* networks */,
                    null /* securityGroups */,
                    null /* credentialsId */,
                    null /* adminCredentialsId */,
                    "NORMAL",
                    false /* useConfigDrive */,
                    false /* isPreemptible */,
                    null /* userDataEntries */,
                    null /* preferredAddress */,
                    false /* useJnlp */,
                    false /* jnlpProvision */);
        }

        @Override
        public JCloudsNodeMetadata get() {
            created.incrementAndGet();
            try {
                final NodeMetadata md = getOnlyElement(
                        getCloud().getCompute().createNodesInGroup(getCloud().prependGroupPrefix(name), 1));
                return JCloudsNodeMetadata.fromNodeMetadata(md, "");
            } catch (RunNodesException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /** A cloud, which is not a jclouds cloud. */
    private static final class OtherCloud extends Cloud {
        OtherCloud(String name) {
            super(name);
        }

        @Override
        public Collection<PlannedNode> provision(CloudState state, int excessWorkload) {
            return List.of();
        }

        @Override
        public boolean canProvision(CloudState state) {
            return false;
        }
    }

    /** Signals, when the build steps run. */
    private static final class Signal extends TestBuilder {
        private final transient OneShotEvent event;

        Signal(OneShotEvent event) {
            this.event = event;
        }

        @Override
        public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener) {
            event.signal();
            return true;
        }
    }

    /** Aborts the build. */
    private static final class Abort extends TestBuilder {
        @Override
        public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                throws InterruptedException {
            throw new InterruptedException();
        }
    }

    /** Records the build's environment. */
    private static final class RecordEnv extends TestBuilder {
        private final transient Map<String, String> env;

        RecordEnv(Map<String, String> env) {
            this.env = env;
        }

        @Override
        public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                throws java.io.IOException, InterruptedException {
            env.putAll(build.getEnvironment(listener));
            return true;
        }
    }

    private static FreeStyleProject project(JenkinsRule j, Map<String, String> env, InstancesToRun... instances)
            throws Exception {
        final FreeStyleProject p = j.createFreeStyleProject();
        p.getBuildWrappersList().add(new JCloudsBuildWrapper(List.of(instances)));
        if (null != env) {
            p.getBuildersList().add(new RecordEnv(env));
        }
        return p;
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

    /** Starts an instance in the stub provider and wraps it like the build wrapper does. */
    private static RunningNode runningNode(JCloudsCloud c, String group, boolean suspend) throws Exception {
        final NodeMetadata md = getOnlyElement(c.getCompute().createNodesInGroup(c.prependGroupPrefix(group), 1));
        return new RunningNode(CLOUD, group, suspend, JCloudsNodeMetadata.fromNodeMetadata(md, ""));
    }

    private static List<NodeMetadata> nodes(JCloudsCloud c) {
        return c.getCompute().listNodesDetailsMatching(n -> true).stream()
                .map(n -> (NodeMetadata) n)
                .sorted((a, b) -> a.getId().compareTo(b.getId()))
                .collect(Collectors.toList());
    }

    private static List<NodeMetadata.Status> statuses(JCloudsCloud c) {
        return nodes(c).stream().map(NodeMetadata::getStatus).collect(Collectors.toList());
    }

    private static List<String> running(JCloudsCloud c) {
        return nodes(c).stream()
                .filter(n -> n.getStatus() == NodeMetadata.Status.RUNNING)
                .map(ComputeMetadata::getId)
                .collect(Collectors.toList());
    }

    private static List<String> names(JCloudsCloud c) {
        return nodes(c).stream().map(NodeMetadata::getName).collect(Collectors.toList());
    }

    /** Records the addresses of the cloud's instances while the build runs. */
    private static List<String> recordAddresses(FreeStyleProject p, JCloudsCloud c) {
        final List<String> addresses = new CopyOnWriteArrayList<>();
        p.getBuildersList().add(new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener) {
                addresses.addAll(addresses(c));
                return true;
            }
        });
        return addresses;
    }

    private static List<String> addresses(JCloudsCloud c) {
        return nodes(c).stream()
                .map(n -> getOnlyElement(n.getPublicAddresses()))
                .collect(Collectors.toList());
    }

    private static NodeMetadata.Status status(JCloudsCloud c, String group) {
        return nodes(c).stream()
                .filter(n -> c.prependGroupPrefix(group).equals(n.getGroup()))
                .map(NodeMetadata::getStatus)
                .findFirst()
                .orElse(null);
    }

    private static String log(FreeStyleBuild b) {
        try {
            return JenkinsRule.getLog(b);
        } catch (java.io.IOException e) {
            return "";
        }
    }

    private static void awaitCondition(BooleanSupplier condition, String what) throws InterruptedException {
        final long end = System.currentTimeMillis() + 60000;
        while (!condition.getAsBoolean() && System.currentTimeMillis() < end) {
            Thread.sleep(100);
        }
        assertTrue(condition.getAsBoolean(), "Timeout waiting for: " + what);
    }
}
