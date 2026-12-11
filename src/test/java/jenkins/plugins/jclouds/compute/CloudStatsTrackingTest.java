package jenkins.plugins.jclouds.compute;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.sameInstance;
import static org.junit.jupiter.api.Assertions.assertThrows;

import hudson.model.Node;
import hudson.model.TaskListener;
import java.io.IOException;
import java.util.List;
import java.util.logging.Level;
import java.util.stream.Collectors;
import org.jclouds.compute.domain.NodeMetadata;
import org.jclouds.compute.domain.NodeMetadataBuilder;
import org.jclouds.domain.LoginCredentials;
import org.jenkinsci.plugins.cloudstats.CloudStatistics;
import org.jenkinsci.plugins.cloudstats.ProvisioningActivity;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.LogRecorder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Verifies that nodes provisioned via {@link JCloudsCloud#doProvisionFromTemplate} (the
 * "Provision via JClouds" button and the jclouds-provision CLI command) are tracked by
 * the cloud-stats plugin.
 */
@WithJenkins
class CloudStatsTrackingTest {

    private static final String CLOUD = "foo";
    private static final String TEMPLATE = "FooTemplate";

    private final LogRecorder logging =
            new LogRecorder().record(CloudStatistics.class, Level.WARNING).capture(100);

    @Test
    void testManualProvisioningIsTracked(JenkinsRule j) throws Exception {
        final JCloudsCloud cloud = createCloud(j);
        final JCloudsSlave node = cloud.doProvisionFromTemplate(new FakeTemplate(false));

        final ProvisioningActivity.Id id = node.getId();
        assertThat(id, notNullValue());
        final ProvisioningActivity activity = CloudStatistics.get().getPotentiallyCompletedActivityFor(id);
        assertThat("activity must be registered with cloud-stats", activity, notNullValue());
        assertThat(activity.getName(), equalTo(node.getDisplayName()));

        // Adding the node makes Jenkins launch it, which triggers cloud-stats' preLaunch hook.
        waitForPhase(activity, ProvisioningActivity.Phase.LAUNCHING);

        // Removing the node makes cloud-stats complete and archive the activity.
        j.jenkins.removeNode(node);
        assertThat(activity.getPhaseExecution(ProvisioningActivity.Phase.COMPLETED), notNullValue());
        assertThat(
                CloudStatistics.get().getNotCompletedActivities().stream()
                        .filter(a -> a.isFor(id))
                        .collect(Collectors.toList()),
                empty());

        assertNoUntrackedWarnings();
    }

    @Test
    void testFailedManualProvisioningIsTracked(JenkinsRule j) throws Exception {
        final JCloudsCloud cloud = createCloud(j);
        final IOException thrown =
                assertThrows(IOException.class, () -> cloud.doProvisionFromTemplate(new FakeTemplate(true)));

        final List<ProvisioningActivity> activities = CloudStatistics.get().getActivities().stream()
                .filter(a -> CLOUD.equals(a.getId().getCloudName())
                        && TEMPLATE.equals(a.getId().getTemplateName()))
                .collect(Collectors.toList());
        assertThat(activities, hasSize(1));
        final ProvisioningActivity activity = activities.get(0);
        assertThat(activity.getStatus(), equalTo(ProvisioningActivity.Status.FAIL));
        assertThat(activity.getPhaseExecution(ProvisioningActivity.Phase.COMPLETED), notNullValue());
        assertThat(j.jenkins.getNodes(), empty());
        assertThat(thrown.getMessage(), equalTo("simulated provisioning failure"));

        assertNoUntrackedWarnings();
    }

    private static JCloudsCloud createCloud(JenkinsRule j) throws Exception {
        TestHelper.createTestCloud(j, CLOUD);
        final JCloudsCloud cloud = JCloudsCloud.getByName(CLOUD);
        assertThat(cloud, sameInstance(j.jenkins.clouds.getByName(CLOUD)));
        return cloud;
    }

    private static void waitForPhase(ProvisioningActivity activity, ProvisioningActivity.Phase phase)
            throws InterruptedException {
        for (int i = 0; i < 100 && activity.getPhaseExecution(phase) == null; i++) {
            Thread.sleep(100);
        }
        assertThat("activity did not reach phase " + phase, activity.getPhaseExecution(phase), notNullValue());
    }

    private void assertNoUntrackedWarnings() {
        assertThat(
                logging.getMessages().stream()
                        .filter(m -> m.startsWith("No activity tracked for"))
                        .collect(Collectors.toList()),
                empty());
    }

    /**
     * A template that does not talk to any cloud provider. The node it returns uses the
     * inbound (JNLP) launcher without phone home, so launching it returns immediately and
     * the node just stays offline.
     */
    private static final class FakeTemplate extends JCloudsSlaveTemplate {

        private final boolean fail;

        FakeTemplate(boolean fail) {
            super(
                    TEMPLATE,
                    "imageId",
                    null,
                    "hardwareId",
                    1,
                    512,
                    "osFamily",
                    "osVersion",
                    "locationId",
                    "jclouds-slave-type1",
                    "Description",
                    null /* initScripId */,
                    1 /* numExecutors */,
                    false /* stopOnTerminate */,
                    "jvmOptions",
                    false /* preExistingJenkinsUser */,
                    null /* fsRoot */,
                    false /* allowSudo */,
                    false /* installPrivateKey */,
                    5 /* overrideRetentionTime */,
                    true /* hasOverrideRetentionTime */,
                    0 /* spoolDelayMs */,
                    false /* assignFloatingIp */,
                    false /* waitPhoneHome */,
                    0 /* waitPhoneHomeTimeout */,
                    null /* keyPairName */,
                    false /* assignPublicIp */,
                    null /* networks */,
                    null /* securityGroups */,
                    null /* credentialsId */,
                    null /* adminCredentialsId */,
                    "NORMAL" /* mode */,
                    false /* useConfigDrive */,
                    false /* preemptible */,
                    null /* configDataIds */,
                    null /* preferredAddress */,
                    true /* useJnlp */,
                    false /* jnlpProvisioning */);
            this.fail = fail;
        }

        @Override
        public JCloudsSlave provisionSlave(TaskListener listener, ProvisioningActivity.Id provisioningId)
                throws IOException {
            if (fail) {
                throw new IOException("simulated provisioning failure");
            }
            final NodeMetadata md = new NodeMetadataBuilder()
                    .id("fake-node-id")
                    .providerId("i-0123456789")
                    .name("fake-node")
                    .status(NodeMetadata.Status.RUNNING)
                    .credentials(LoginCredentials.builder()
                            .user("jenkins")
                            .password("secret")
                            .build())
                    .build();
            try {
                return new JCloudsSlave(
                        provisioningId,
                        CLOUD,
                        "/home/jenkins",
                        md,
                        "jclouds-slave-type1",
                        "Description",
                        "1",
                        false /* stopOnTerminate */,
                        5 /* overrideRetentionTime */,
                        null /* jvmOptions */,
                        false /* waitPhoneHome */,
                        0 /* waitPhoneHomeTimeout */,
                        null /* credentialsId */,
                        Node.Mode.NORMAL,
                        null /* preferredAddress */,
                        true /* useJnlp */,
                        false /* jnlpProvisioning */,
                        null /* jnlpProvisioningNonce */);
            } catch (hudson.model.Descriptor.FormException e) {
                throw new IOException(e);
            }
        }
    }
}
