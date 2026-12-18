package jenkins.plugins.jclouds.compute;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.common.StandardUsernameCredentials;
import com.cloudbees.plugins.credentials.impl.UsernamePasswordCredentialsImpl;
import hudson.model.Node;
import hudson.model.TaskListener;
import hudson.slaves.ComputerLauncher;
import hudson.slaves.RetentionStrategy;
import hudson.slaves.SlaveComputer;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.UnaryOperator;
import jenkins.plugins.jclouds.internal.CredentialsHelper;
import org.jclouds.compute.domain.NodeMetadata;
import org.jenkinsci.plugins.cloudstats.ProvisioningActivity;
import org.jvnet.hudson.test.JenkinsRule;

/**
 * Agents backed by nodes of jclouds' in-memory "stub" compute provider.
 */
final class StubAgents {

    static final String CLOUD = "stubcloud";
    static final String TEMPLATE = "template";

    private StubAgents() {}

    /**
     * Creates a cloud using the stub provider.
     *
     * @param retentionTime The cloud's retention time in minutes.
     * @param errorRetentionTime The cloud's error retention time in minutes.
     */
    static JCloudsCloud createCloud(JenkinsRule j, int retentionTime, int errorRetentionTime) throws Exception {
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
                10,
                retentionTime,
                errorRetentionTime,
                600 * 1000,
                600 * 1000,
                null,
                "pfx",
                true,
                new ArrayList<>());
        j.jenkins.clouds.add(c);
        return c;
    }

    /** Builder for an agent, which is backed by a newly created node of the stub provider. */
    static final class Builder {
        private final JenkinsRule j;
        private final JCloudsCloud cloud;
        private Integer retentionTime;
        private boolean waitPhoneHome;
        private boolean stopOnTerminate;
        private String labels = "";
        private ComputerLauncher launcher;
        private RetentionStrategy<?> retentionStrategy = RetentionStrategy.NOOP;
        private UnaryOperator<NodeMetadata> metadata = UnaryOperator.identity();
        private String preferredAddress;

        Builder(JenkinsRule j, JCloudsCloud cloud) {
            this.j = j;
            this.cloud = cloud;
        }

        /** Overrides the cloud's retention time, in minutes. */
        Builder retentionTime(Integer value) {
            retentionTime = value;
            return this;
        }

        Builder waitPhoneHome() {
            waitPhoneHome = true;
            return this;
        }

        Builder stopOnTerminate() {
            stopOnTerminate = true;
            return this;
        }

        Builder labels(String value) {
            labels = value;
            return this;
        }

        /** By default, the agent is connected through the test harness. */
        Builder launcher(ComputerLauncher value) {
            launcher = value;
            return this;
        }

        Builder retentionStrategy(RetentionStrategy<?> value) {
            retentionStrategy = value;
            return this;
        }

        /** Changes the metadata of the created node, as known to the agent. */
        Builder metadata(UnaryOperator<NodeMetadata> value) {
            metadata = value;
            return this;
        }

        Builder preferredAddress(String value) {
            preferredAddress = value;
            return this;
        }

        /** Creates the node and adds the agent to Jenkins, without waiting for it to connect. */
        JCloudsSlave add() throws Exception {
            final NodeMetadata md = metadata.apply(cloud.getCompute()
                    .createNodesInGroup(cloud.prependGroupPrefix(TEMPLATE), 1)
                    .iterator()
                    .next());
            final JCloudsSlave agent = new JCloudsSlave(
                    new ProvisioningActivity.Id(CLOUD, TEMPLATE),
                    CLOUD,
                    Files.createTempDirectory(j.jenkins.getRootDir().toPath(), "agent")
                            .toString(),
                    md,
                    labels,
                    "Description",
                    "1",
                    stopOnTerminate,
                    retentionTime,
                    null /* jvmOptions */,
                    waitPhoneHome,
                    1 /* waitPhoneHomeTimeout */,
                    null /* credentialsId */,
                    Node.Mode.NORMAL,
                    preferredAddress,
                    false /* useJnlp */,
                    false /* jnlpProvisioning */,
                    null /* jnlpProvisioningNonce */);
            agent.setLauncher(null == launcher ? j.createComputerLauncher(null) : launcher);
            agent.setRetentionStrategy(retentionStrategy);
            j.jenkins.addNode(agent);
            return agent;
        }

        /** Creates the node, adds the agent to Jenkins and waits for it to connect. */
        JCloudsSlave online() throws Exception {
            final JCloudsSlave agent = add();
            j.waitOnline(agent);
            return agent;
        }
    }

    static Builder agent(JenkinsRule j, JCloudsCloud cloud) {
        return new Builder(j, cloud);
    }

    /** The agent's node in the stub provider, or {@code null} if it does not exist. */
    static NodeMetadata.Status status(JCloudsCloud c, JCloudsSlave agent) {
        final NodeMetadata md = c.getCompute().getNodeMetadata(agent.getNodeId());
        return null == md ? null : md.getStatus();
    }

    /** The agent as currently registered in Jenkins, or {@code null}. */
    static JCloudsSlave registered(JenkinsRule j, JCloudsSlave agent) {
        return (JCloudsSlave) j.jenkins.getNode(agent.getNodeName());
    }

    static JCloudsComputer computer(JCloudsSlave agent) {
        return (JCloudsComputer) agent.toComputer();
    }

    static void awaitCondition(BooleanSupplier condition, String what) throws InterruptedException {
        final long end = System.currentTimeMillis() + 60000;
        while (!condition.getAsBoolean() && System.currentTimeMillis() < end) {
            Thread.sleep(100);
        }
        assertTrue(condition.getAsBoolean(), "Timeout waiting for: " + what);
    }

    /** A launcher, which always fails, like one that cannot reach its instance. */
    static final class FailingLauncher extends ComputerLauncher {
        @Override
        public void launch(SlaveComputer computer, TaskListener listener) throws IOException {
            throw new IOException("Launch fails in this test");
        }
    }
}
