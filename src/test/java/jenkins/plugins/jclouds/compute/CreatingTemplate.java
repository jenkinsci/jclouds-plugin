package jenkins.plugins.jclouds.compute;

import static com.google.common.collect.Iterables.getOnlyElement;

import hudson.model.Descriptor;
import hudson.model.Node;
import hudson.model.TaskListener;
import hudson.slaves.ComputerLauncher;
import hudson.slaves.RetentionStrategy;
import hudson.util.OneShotEvent;
import java.io.IOException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;
import jenkins.plugins.jclouds.compute.internal.JCloudsNodeMetadata;
import org.jclouds.compute.RunNodesException;
import org.jclouds.compute.domain.NodeMetadata;
import org.jenkinsci.plugins.cloudstats.ProvisioningActivity;

/**
 * A template, which really creates an instance in jclouds' "stub" provider, like a real provisioning.
 * It simulates the phases of {@code createNodesInGroup()}: A provisioning waits for a permit before it
 * creates its instance (the instance does not exist yet), then it waits until released (the instance
 * exists, but jclouds has not returned it yet, for example while an init script runs).
 * Finally, it either fails or returns an agent, which connects with the given launcher.
 */
final class CreatingTemplate extends JCloudsSlaveTemplate {

    /** One permit per instance to be created. */
    final transient Semaphore createPermits = new Semaphore(0);
    /** Number of instances created so far. */
    final transient AtomicInteger created = new AtomicInteger();

    private final transient OneShotEvent release;
    private final transient ComputerLauncher launcher;
    private final transient String fsRoot;

    /**
     * @param name The template name.
     * @param labels The labels.
     * @param release Releases provisionings, after their instance has been created.
     * @param launcher If not {@code null}, provisioning returns an agent using this launcher.
     *                 Otherwise, provisioning fails after creating the instance.
     * @param fsRoot The agent's root directory.
     */
    CreatingTemplate(String name, String labels, OneShotEvent release, ComputerLauncher launcher, String fsRoot) {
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
                labels,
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
                false /* useJnlp */,
                false /* jnlpProvisioning */);
        this.release = release;
        this.launcher = launcher;
        this.fsRoot = fsRoot;
    }

    /**
     * Creates an instance like {@code createNodesInGroup()}: Waits for a permit, creates the instance,
     * then waits until released. Also used by the build wrapper for supplemental nodes.
     */
    @Override
    public JCloudsNodeMetadata get() {
        try {
            createPermits.acquire();
            final NodeMetadata md = getOnlyElement(
                    getCloud().getCompute().createNodesInGroup(getCloud().prependGroupPrefix(name), 1));
            created.incrementAndGet();
            release.block();
            return JCloudsNodeMetadata.fromNodeMetadata(md, "");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (RunNodesException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public JCloudsSlave provisionSlave(TaskListener listener, ProvisioningActivity.Id provisioningId)
            throws IOException {
        final JCloudsNodeMetadata md = get();
        if (null == launcher) {
            throw new IOException("simulated provisioning failure after creating the instance");
        }
        try {
            final JCloudsSlave agent = new JCloudsSlave(
                    provisioningId,
                    getCloud().name,
                    fsRoot,
                    md,
                    labelString,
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
                    false /* useJnlp */,
                    false /* jnlpProvisioning */,
                    null /* jnlpProvisioningNonce */);
            agent.setLauncher(launcher);
            agent.setRetentionStrategy(RetentionStrategy.NOOP);
            return agent;
        } catch (Descriptor.FormException e) {
            throw new IOException(e);
        }
    }
}
