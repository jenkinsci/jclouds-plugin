package jenkins.plugins.jclouds.compute;

import static hudson.cli.CLICommandInvoker.Matcher.failedWith;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;

import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.common.StandardUsernameCredentials;
import com.cloudbees.plugins.credentials.impl.UsernamePasswordCredentialsImpl;
import hudson.cli.CLICommandInvoker;
import hudson.model.TaskListener;
import hudson.model.labels.LabelAtom;
import hudson.slaves.Cloud;
import hudson.slaves.NodeProvisioner.PlannedNode;
import hudson.util.OneShotEvent;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import jenkins.plugins.jclouds.internal.CredentialsHelper;
import org.htmlunit.html.HtmlForm;
import org.htmlunit.html.HtmlPage;
import org.jenkinsci.plugins.cloudstats.ProvisioningActivity;
import org.jenkinsci.plugins.cloudstats.TrackedPlannedNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * JENKINS-44615: Instance cap per template.
 *
 * <p>The cloud uses jclouds' in-memory "stub" compute provider, so running nodes can be created
 * per template group. The test templates block in {@link JCloudsSlaveTemplate#provisionSlave}
 * until the test ends, so planned nodes stay pending while the test checks the counts.
 */
@WithJenkins
class TemplateInstanceCapTest {

    private static final String CLOUD = "stubcloud";

    private final OneShotEvent release = new OneShotEvent();

    @AfterEach
    void releaseProvisioning() {
        release.signal();
    }

    @Test
    void testRunningNodesAreCountedPerTemplate(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 10);
        c.addTemplate(template("tpl-a", "a", 0));
        c.addTemplate(template("tpl-b", "b", 0));
        startNodes(c, "tpl-a", 2);
        startNodes(c, "tpl-b", 1);
        startNodes(c, "unknown", 1); // not from a template of this cloud

        final Map<String, Integer> running = c.getRunningNodesCountByTemplate();
        assertThat(running.get("tpl-a"), equalTo(2));
        assertThat(running.get("tpl-b"), equalTo(1));
        assertThat(running, not(hasKey("unknown")));
        assertThat(c.getRunningNodesCount(), equalTo(3));
    }

    @Test
    void testTemplateCapLimitsProvisioning(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 10);
        c.addTemplate(template("tpl-a", "a", 3));
        startNodes(c, "tpl-a", 1);

        assertThat(templatesOf(provision(c, "a", 5)), equalTo(List.of("tpl-a", "tpl-a")));
        // The planned nodes are pending now, so nothing more fits.
        assertThat(provision(c, "a", 5), hasSize(0));
    }

    @Test
    void testFallsBackToNextMatchingTemplate(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 10);
        c.addTemplate(template("tpl-a", "a common", 1));
        c.addTemplate(template("tpl-b", "b common", 0));
        startNodes(c, "tpl-a", 1);

        final Collection<PlannedNode> planned = provision(c, "common", 3);
        assertThat(templatesOf(planned), equalTo(List.of("tpl-b", "tpl-b", "tpl-b")));
    }

    @Test
    void testFirstTemplateIsUsedUntilItsCap(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 10);
        c.addTemplate(template("tpl-a", "a common", 2));
        c.addTemplate(template("tpl-b", "b common", 0));

        assertThat(templatesOf(provision(c, "common", 4)), equalTo(List.of("tpl-a", "tpl-a", "tpl-b", "tpl-b")));
    }

    @Test
    void testCloudCapStillApplies(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 3);
        c.addTemplate(template("tpl-a", "a", 0));
        startNodes(c, "tpl-a", 2);

        assertThat(provision(c, "a", 5), hasSize(1));
    }

    @Test
    void testAllMatchingTemplatesFull(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 10);
        c.addTemplate(template("tpl-a", "a common", 1));
        c.addTemplate(template("tpl-b", "b common", 1));
        startNodes(c, "tpl-a", 1);
        startNodes(c, "tpl-b", 1);

        assertThat(provision(c, "common", 2), hasSize(0));
        // A template with capacity left still gets nodes for its own label.
        c.addTemplate(template("tpl-c", "c", 0));
        assertThat(templatesOf(provision(c, "c", 1)), equalTo(List.of("tpl-c")));
    }

    @Test
    void testPendingCountersAreReleased(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 10);
        c.addTemplate(template("tpl-a", "a", 1));

        final Collection<PlannedNode> planned = provision(c, "a", 1);
        assertThat(planned, hasSize(1));
        assertThat(c.checkCapacity(c.getTemplate("tpl-a")), equalTo(JCloudsCloud.Capacity.TEMPLATE_CAP_REACHED));

        // Provisioning fails in the test template; afterwards the template has capacity again.
        release.signal();
        for (PlannedNode p : planned) {
            try {
                p.future.get();
            } catch (Exception expected) {
                // simulated provisioning failure
            }
        }
        assertThat(c.checkCapacity(c.getTemplate("tpl-a")), equalTo(JCloudsCloud.Capacity.OK));
    }

    @Test
    void testCheckCapacity(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 3);
        c.addTemplate(template("tpl-a", "a", 1));
        c.addTemplate(template("tpl-b", "b", 0));
        assertThat(c.checkCapacity(c.getTemplate("tpl-a")), equalTo(JCloudsCloud.Capacity.OK));

        startNodes(c, "tpl-a", 1);
        assertThat(c.checkCapacity(c.getTemplate("tpl-a")), equalTo(JCloudsCloud.Capacity.TEMPLATE_CAP_REACHED));
        assertThat(c.checkCapacity(c.getTemplate("tpl-b")), equalTo(JCloudsCloud.Capacity.OK));

        startNodes(c, "tpl-b", 2);
        assertThat(c.checkCapacity(c.getTemplate("tpl-b")), equalTo(JCloudsCloud.Capacity.CLOUD_CAP_REACHED));
    }

    @Test
    void testCliReportsTemplateCap(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 10);
        c.addTemplate(template("tpl-a", "a", 1));
        startNodes(c, "tpl-a", 1);

        final CLICommandInvoker.Result res = new CLICommandInvoker(j, "jclouds-provision").invokeWithArgs("tpl-a");
        assertThat(res, failedWith(2));
        assertThat(
                res.stderr(),
                containsString(
                        "Instance cap of template \"tpl-a\" is now reached for cloud profile: \"" + CLOUD + "\""));
    }

    @Test
    void testCliReportsCloudCap(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 1);
        c.addTemplate(template("tpl-a", "a", 5));
        startNodes(c, "tpl-a", 1);

        final CLICommandInvoker.Result res = new CLICommandInvoker(j, "jclouds-provision").invokeWithArgs("tpl-a");
        assertThat(res, failedWith(2));
        assertThat(res.stderr(), containsString("Instance cap for this cloud is now reached"));
    }

    @Test
    void testSetterIgnoresNegativeValues(JenkinsRule j) {
        final JCloudsSlaveTemplate t = template("tpl-a", "a", 0);
        t.setInstanceCap(-5);
        assertThat(t.getInstanceCap(), equalTo(0));
        t.setInstanceCap(4);
        assertThat(t.getInstanceCap(), equalTo(4));
    }

    @Test
    void testConfigRoundtrip(JenkinsRule j) throws Exception {
        TestHelper.createTestCloudWithTemplate(j, "foo");
        JCloudsCloud.getByName("foo").getTemplate("FooTemplate").setInstanceCap(2);

        // Unchanged value survives saving the form.
        j.submit(j.createWebClient()
                .goTo("manage/cloud/foo/template/FooTemplate")
                .getFormByName("config"));
        assertThat(JCloudsCloud.getByName("foo").getTemplate("FooTemplate").getInstanceCap(), equalTo(2));

        // A changed value is applied.
        final HtmlPage p = j.createWebClient().goTo("manage/cloud/foo/template/FooTemplate");
        final HtmlForm f = p.getFormByName("config");
        f.getInputByName("_.instanceCap").setValue("7");
        j.submit(f);
        assertThat(JCloudsCloud.getByName("foo").getTemplate("FooTemplate").getInstanceCap(), equalTo(7));
    }

    private static Collection<PlannedNode> provision(JCloudsCloud c, String label, int workload) {
        return c.provision(new Cloud.CloudState(new LabelAtom(label), 0), workload);
    }

    private static List<String> templatesOf(Collection<PlannedNode> planned) {
        assertThat(planned, everyItem(org.hamcrest.Matchers.instanceOf(TrackedPlannedNode.class)));
        final List<String> ret = new ArrayList<>();
        for (PlannedNode p : planned) {
            ret.add(((TrackedPlannedNode) p).getId().getTemplateName());
        }
        return ret;
    }

    private static JCloudsCloud createCloud(JenkinsRule j, int instanceCap) throws Exception {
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

    /** Creates running nodes in the stub provider, in the group the plugin uses for a template. */
    private static void startNodes(JCloudsCloud c, String templateName, int count) throws Exception {
        c.getCompute().createNodesInGroup(c.prependGroupPrefix(templateName), count);
    }

    private BlockingTemplate template(String name, String labels, int cap) {
        final BlockingTemplate t = new BlockingTemplate(name, labels, release);
        t.setInstanceCap(cap);
        return t;
    }

    /**
     * A template that does not provision anything. Provisioning in the background waits until the test ends
     * and then fails. Provisioning on the test's own thread (CLI, manual provisioning) fails immediately,
     * so a test does not hang if a cap is not enforced.
     */
    private static final class BlockingTemplate extends JCloudsSlaveTemplate {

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
}
