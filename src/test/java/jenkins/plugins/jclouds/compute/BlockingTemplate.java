package jenkins.plugins.jclouds.compute;

import hudson.model.TaskListener;
import hudson.util.OneShotEvent;
import java.io.IOException;
import org.jenkinsci.plugins.cloudstats.ProvisioningActivity;

/**
 * A template that does not provision anything. Provisioning in the background waits until the test ends
 * and then fails. Provisioning on the test's own thread (CLI, manual provisioning) fails immediately,
 * so a test does not hang if a cap is not enforced.
 */
final class BlockingTemplate extends JCloudsSlaveTemplate {

    private final transient OneShotEvent release;
    private final transient Thread testThread = Thread.currentThread();

    BlockingTemplate(String name, String labels, OneShotEvent release) {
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
    }

    @Override
    public JCloudsSlave provisionSlave(TaskListener listener, ProvisioningActivity.Id provisioningId)
            throws IOException {
        if (Thread.currentThread() == testThread) {
            throw new IOException("simulated provisioning failure (synchronous)");
        }
        try {
            release.block();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        throw new IOException("simulated provisioning failure");
    }
}
