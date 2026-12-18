package jenkins.plugins.jclouds.compute;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.common.StandardUsernameCredentials;
import com.cloudbees.plugins.credentials.impl.UsernamePasswordCredentialsImpl;
import hudson.model.FreeStyleProject;
import hudson.model.Queue;
import hudson.model.queue.CauseOfBlockage;
import hudson.model.queue.QueueSorter;
import hudson.slaves.Cloud;
import hudson.slaves.CloudProvisioningListener;
import hudson.util.OneShotEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import jenkins.model.Jenkins;
import jenkins.plugins.jclouds.internal.CredentialsHelper;
import org.htmlunit.html.HtmlForm;
import org.jenkinsci.plugins.cloudstats.CloudStatistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * With "Provision agents without delay", a jclouds cloud provisions an agent for every waiting build at once.
 * Jenkins' standard strategy would not provision anything within these tests: Its periodic rounds start
 * only after an initial delay of about 100 seconds and it requests further agents only gradually.
 *
 * <p>The templates create no instances, so their provisionings stay in flight until the test ends.
 */
@WithJenkins
class NoDelayProvisioningTest {

    /** How long to watch for further provisioning, which must not happen. */
    private static final long SETTLE_MILLIS = 3000;

    private final OneShotEvent release = new OneShotEvent();
    private final List<CreatingTemplate> created = new ArrayList<>();

    @AfterEach
    void releaseProvisioning() {
        final Jenkins jenkins = Jenkins.getInstanceOrNull();
        if (null != jenkins) {
            jenkins.getQueue().clear();
        }
        for (CreatingTemplate t : created) {
            t.createPermits.release(100);
        }
        release.signal();
    }

    @Test
    void testDisabledByDefault(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, "cloud-a", 10, false);
        assertThat(c.isNoDelayProvisioning(), equalTo(false));
        queueBuilds(j, 3);

        Thread.sleep(SETTLE_MILLIS);
        assertThat(c.getOccupancy().total(), equalTo(0));
    }

    @Test
    void testProvisionsForAllWaitingBuildsAtOnce(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, "cloud-a", 10, true);
        queueBuilds(j, 3);

        awaitCondition(() -> c.getOccupancy().total() == 3, "three agents in flight");
        // Agents in flight count as capacity, so no further agents are requested.
        Thread.sleep(SETTLE_MILLIS);
        assertThat(c.getOccupancy().total(), equalTo(3));
    }

    @Test
    void testInstanceCapIsRespected(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, "cloud-a", 2, true);
        queueBuilds(j, 3);

        awaitCondition(() -> c.getOccupancy().total() == 2, "two agents in flight");
        Thread.sleep(SETTLE_MILLIS);
        assertThat(c.getOccupancy().total(), equalTo(2));
    }

    @Test
    void testCloudsAreConsultedInConfiguredOrder(JenkinsRule j) throws Exception {
        final JCloudsCloud first = createCloud(j, "cloud-a", 10, true);
        final JCloudsCloud second = createCloud(j, "cloud-b", 10, true);
        queueBuilds(j, 3);

        awaitCondition(() -> first.getOccupancy().total() == 3, "three agents in flight");
        Thread.sleep(SETTLE_MILLIS);
        assertThat(second.getOccupancy().total(), equalTo(0));
    }

    @Test
    void testNextCloudCoversRemainingDemand(JenkinsRule j) throws Exception {
        final JCloudsCloud first = createCloud(j, "cloud-a", 1, true);
        final JCloudsCloud second = createCloud(j, "cloud-b", 10, true);
        queueBuilds(j, 3);

        awaitCondition(
                () -> first.getOccupancy().total() == 1 && second.getOccupancy().total() == 2,
                "one agent in the first and two in the second cloud");
        Thread.sleep(SETTLE_MILLIS);
        assertThat(first.getOccupancy().total() + second.getOccupancy().total(), equalTo(3));
    }

    @Test
    void testCloudsWithoutTheOptionAreSkipped(JenkinsRule j) throws Exception {
        final JCloudsCloud first = createCloud(j, "cloud-a", 10, false);
        final JCloudsCloud second = createCloud(j, "cloud-b", 10, true);
        queueBuilds(j, 3);

        awaitCondition(() -> second.getOccupancy().total() == 3, "three agents in flight");
        Thread.sleep(SETTLE_MILLIS);
        assertThat(first.getOccupancy().total(), equalTo(0));
    }

    @Test
    void testBuildIsSeenWhileTheQueueIsStillUpdating(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, "cloud-a", 10, true);
        // The queue sorts its buildable items after notifying listeners about new ones, but before
        // the waiting builds become visible to provisioning. Delay that once.
        final AtomicBoolean delayed = new AtomicBoolean();
        j.jenkins.getQueue().setSorter(new QueueSorter() {
            @Override
            public void sortBuildableItems(List<Queue.BuildableItem> items) {
                if (!items.isEmpty() && delayed.compareAndSet(false, true)) {
                    try {
                        Thread.sleep(2000);
                    } catch (InterruptedException x) {
                        Thread.currentThread().interrupt();
                    }
                }
            }
        });
        queueBuilds(j, 1);

        awaitCondition(() -> c.getOccupancy().total() == 1, "one agent in flight");
        assertTrue(delayed.get());
    }

    @Test
    void testListenerVetoIsRespected(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, "cloud-a", 10, true);
        queueBuilds(j, 3);

        Thread.sleep(SETTLE_MILLIS);
        assertThat(c.getOccupancy().total(), equalTo(0));
    }

    @TestExtension("testListenerVetoIsRespected")
    public static class Veto extends CloudProvisioningListener {
        @Override
        public CauseOfBlockage canProvision(Cloud cloud, Cloud.CloudState state, int numExecutors) {
            return new CauseOfBlockage() {
                @Override
                public String getShortDescription() {
                    return "vetoed by test";
                }
            };
        }
    }

    @Test
    void testProvisioningIsRecordedInCloudStatistics(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, "cloud-a", 10, true);
        queueBuilds(j, 2);

        awaitCondition(() -> c.getOccupancy().total() == 2, "two agents in flight");
        awaitCondition(
                () -> CloudStatistics.get().getActivities().stream()
                                .filter(a -> "cloud-a".equals(a.getId().getCloudName()))
                                .count()
                        == 2,
                "two provisioning activities");
    }

    @Test
    void testConfigRoundtrip(JenkinsRule j) throws Exception {
        TestHelper.createTestCloudWithTemplate(j, "foo");
        JCloudsCloud.getByName("foo").setNoDelayProvisioning(true);

        j.submit(j.createWebClient().goTo("manage/cloud/foo/configure").getFormByName("config"));
        assertThat(JCloudsCloud.getByName("foo").isNoDelayProvisioning(), equalTo(true));

        final HtmlForm f =
                j.createWebClient().goTo("manage/cloud/foo/configure").getFormByName("config");
        f.getInputByName("_.noDelayProvisioning").setChecked(false);
        j.submit(f);
        assertThat(JCloudsCloud.getByName("foo").isNoDelayProvisioning(), equalTo(false));
    }

    /** Queues builds in separate jobs, so the queue does not merge them. */
    private static void queueBuilds(JenkinsRule j, int count) throws Exception {
        for (int i = 0; i < count; i++) {
            final FreeStyleProject p = j.createFreeStyleProject();
            p.setAssignedLabel(j.jenkins.getLabel("a"));
            p.scheduleBuild2(0);
        }
    }

    private static void awaitCondition(BooleanSupplier condition, String what) throws InterruptedException {
        final long end = System.currentTimeMillis() + 60000;
        while (!condition.getAsBoolean() && System.currentTimeMillis() < end) {
            Thread.sleep(100);
        }
        assertTrue(condition.getAsBoolean(), "Timeout waiting for: " + what);
    }

    private JCloudsCloud createCloud(JenkinsRule j, String name, int instanceCap, boolean noDelay) throws Exception {
        // The stub provider keeps its nodes per identity for the whole JVM, so use a fresh one.
        final StandardUsernameCredentials suc = new UsernamePasswordCredentialsImpl(
                CredentialsScope.SYSTEM, null, "stub", "identity-" + UUID.randomUUID(), "credential");
        final String cid = CredentialsHelper.storeCredentials(suc);
        final JCloudsCloud c = new JCloudsCloud(
                name,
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
        c.setNoDelayProvisioning(noDelay);
        final CreatingTemplate t = new CreatingTemplate("tpl-a", "a", release, null, null);
        c.addTemplate(t);
        created.add(t);
        j.jenkins.clouds.add(c);
        return c;
    }
}
