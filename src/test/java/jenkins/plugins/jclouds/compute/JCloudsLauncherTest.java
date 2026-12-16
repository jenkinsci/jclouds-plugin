package jenkins.plugins.jclouds.compute;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.sameInstance;

import hudson.model.Node;
import hudson.model.TaskListener;
import hudson.plugins.sshslaves.SSHLauncher;
import hudson.slaves.SlaveComputer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.jclouds.compute.domain.NodeMetadata;
import org.jclouds.compute.domain.NodeMetadataBuilder;
import org.jclouds.domain.LoginCredentials;
import org.jenkinsci.plugins.cloudstats.ProvisioningActivity;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * JENKINS-65994: The SSH connection opened by the nested {@link SSHLauncher} must be closed
 * when the agent disconnects, otherwise it stays open forever after the node is destroyed.
 */
@WithJenkins
class JCloudsLauncherTest {

    private static final String CLOUD = "foo";
    private static final String ADDRESS = "192.0.2.10";

    @Test
    void testDisconnectIsDelegatedToSSHLauncher(JenkinsRule j) throws Exception {
        final SlaveComputer computer = createComputer(j);
        final RecordingJCloudsLauncher launcher = new RecordingJCloudsLauncher();

        launcher.launch(computer, TaskListener.NULL);
        assertThat(launcher.created, hasSize(1));
        final RecordingSSHLauncher ssh = launcher.created.get(0);
        assertThat(ssh.getHost(), equalTo(ADDRESS));
        assertThat(ssh.calls, contains("launch"));

        launcher.beforeDisconnect(computer, TaskListener.NULL);
        launcher.afterDisconnect(computer, TaskListener.NULL);
        assertThat(ssh.calls, contains("launch", "beforeDisconnect", "afterDisconnect"));
        assertThat(ssh.computers, everyItem(sameInstance(computer)));

        // The connection is closed only once, even if Jenkins disconnects again.
        launcher.afterDisconnect(computer, TaskListener.NULL);
        assertThat(ssh.calls, contains("launch", "beforeDisconnect", "afterDisconnect"));
    }

    @Test
    void testRelaunchClosesPreviousConnection(JenkinsRule j) throws Exception {
        final SlaveComputer computer = createComputer(j);
        final RecordingJCloudsLauncher launcher = new RecordingJCloudsLauncher();

        launcher.launch(computer, TaskListener.NULL);
        launcher.launch(computer, TaskListener.NULL);
        assertThat(launcher.created, hasSize(2));
        assertThat(launcher.created.get(0).calls, contains("launch", "afterDisconnect"));
        assertThat(launcher.created.get(1).calls, contains("launch"));

        launcher.afterDisconnect(computer, TaskListener.NULL);
        assertThat(launcher.created.get(1).calls, contains("launch", "afterDisconnect"));
    }

    @Test
    void testDisconnectWithoutLaunchDoesNothing() {
        final RecordingJCloudsLauncher launcher = new RecordingJCloudsLauncher();
        launcher.beforeDisconnect(null, TaskListener.NULL);
        launcher.afterDisconnect(null, TaskListener.NULL);
        assertThat(launcher.created, empty());
    }

    /**
     * Adds a node to Jenkins and returns its computer. The node itself uses the inbound (JNLP)
     * launcher without phone home, so the automatic launch by Jenkins does nothing.
     */
    private static SlaveComputer createComputer(JenkinsRule j) throws Exception {
        TestHelper.createTestCloud(j, CLOUD);
        final NodeMetadata md = new NodeMetadataBuilder()
                .id("fake-node-id")
                .providerId("i-0123456789")
                .name("fake-node")
                .status(NodeMetadata.Status.RUNNING)
                .publicAddresses(Collections.singleton(ADDRESS))
                .credentials(LoginCredentials.builder()
                        .user("jenkins")
                        .password("secret")
                        .build())
                .build();
        final JCloudsSlave node = new JCloudsSlave(
                new ProvisioningActivity.Id(CLOUD, "FooTemplate"),
                CLOUD,
                "/home/jenkins",
                md,
                "",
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
        j.jenkins.addNode(node);
        assertThat(node.toComputer(), instanceOf(SlaveComputer.class));
        return (SlaveComputer) node.toComputer();
    }

    private static final class RecordingJCloudsLauncher extends JCloudsLauncher {
        final List<RecordingSSHLauncher> created = new ArrayList<>();

        @Override
        protected SSHLauncher createSSHLauncher(String address, String credentialsId, String jvmOptions) {
            RecordingSSHLauncher l = new RecordingSSHLauncher(address, credentialsId);
            created.add(l);
            return l;
        }
    }

    /** Records lifecycle calls instead of opening a real SSH connection. */
    private static final class RecordingSSHLauncher extends SSHLauncher {
        final List<String> calls = new ArrayList<>();
        final List<SlaveComputer> computers = new ArrayList<>();

        RecordingSSHLauncher(String host, String credentialsId) {
            super(host, 22, credentialsId);
        }

        @Override
        public void launch(SlaveComputer computer, TaskListener listener) {
            calls.add("launch");
            computers.add(computer);
        }

        @Override
        public void beforeDisconnect(SlaveComputer computer, TaskListener listener) {
            calls.add("beforeDisconnect");
            computers.add(computer);
        }

        @Override
        public void afterDisconnect(SlaveComputer computer, TaskListener listener) {
            calls.add("afterDisconnect");
            computers.add(computer);
        }
    }
}
