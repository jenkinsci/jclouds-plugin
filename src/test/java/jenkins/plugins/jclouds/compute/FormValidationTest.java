package jenkins.plugins.jclouds.compute;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.emptyString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.impl.UsernamePasswordCredentialsImpl;
import hudson.Util;
import hudson.model.Label;
import hudson.model.User;
import hudson.security.ACL;
import hudson.security.ACLContext;
import hudson.slaves.Cloud;
import hudson.slaves.JNLPLauncher;
import hudson.slaves.NodeProvisioner;
import hudson.util.FormValidation;
import hudson.util.ListBoxModel;
import hudson.util.OneShotEvent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.logging.Level;
import java.util.stream.Collectors;
import jenkins.model.Jenkins;
import jenkins.plugins.jclouds.internal.CredentialsHelper;
import org.htmlunit.HttpMethod;
import org.htmlunit.Page;
import org.htmlunit.WebRequest;
import org.htmlunit.util.NameValuePair;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.LogRecorder;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Form validations of templates and clouds, the keys of a cloud, and waiting for a provisioned agent to connect.
 */
@WithJenkins
class FormValidationTest {

    private static final String CLOUD = "formcloud";

    private final LogRecorder logging =
            new LogRecorder().record(JCloudsCloud.class, Level.INFO).capture(200);

    @Test
    void testCores(JenkinsRule j) {
        final JCloudsSlaveTemplate.DescriptorImpl d = templateDescriptor(j);

        assertThat(d.doCheckCores("2").kind, equalTo(FormValidation.Kind.OK));
        assertThat(d.doCheckCores("1.5").kind, equalTo(FormValidation.Kind.OK));
        assertError(d.doCheckCores(""), "Required");
        assertError(d.doCheckCores("-1"), "Value must not be negative");
        assertError(d.doCheckCores("1.-5"), "Value must not be negative");
        assertError(d.doCheckCores("abc"), "Not a number");
        assertError(d.doCheckCores("1.2.3"), "Not a number");
        assertError(d.doCheckCores("1.x"), "Not a number");
    }

    @Test
    void testOverrideRetentionTime(JenkinsRule j) {
        final JCloudsSlaveTemplate.DescriptorImpl d = templateDescriptor(j);

        assertThat(d.doCheckOverrideRetentionTime("").kind, equalTo(FormValidation.Kind.OK));
        assertThat(d.doCheckOverrideRetentionTime("-1").kind, equalTo(FormValidation.Kind.OK));
        assertThat(d.doCheckOverrideRetentionTime("5").kind, equalTo(FormValidation.Kind.OK));
        assertThat(d.doCheckOverrideRetentionTime("-2").kind, equalTo(FormValidation.Kind.ERROR));
        assertThat(d.doCheckOverrideRetentionTime("abc").kind, equalTo(FormValidation.Kind.ERROR));
    }

    @Test
    void testSshProvisioningIsDeprecated(JenkinsRule j) {
        final JCloudsSlaveTemplate.DescriptorImpl d = templateDescriptor(j);

        assertThat(d.doCheckAllowSudo(true).kind, equalTo(FormValidation.Kind.WARNING));
        assertThat(d.doCheckAllowSudo(false).kind, equalTo(FormValidation.Kind.OK));
        assertThat(d.doCheckInitScriptId("script").kind, equalTo(FormValidation.Kind.WARNING));
        assertThat(d.doCheckInitScriptId("").kind, equalTo(FormValidation.Kind.OK));
    }

    @Test
    void testAdminCredentials(JenkinsRule j) throws Exception {
        final JCloudsSlaveTemplate.DescriptorImpl d = templateDescriptor(j);

        assertThat(d.doCheckAdminCredentialsId("").kind, equalTo(FormValidation.Kind.OK));
        assertError(d.doCheckAdminCredentialsId("nosuchid"), "Credentials with id nosuchid not found");
        assertError(
                d.doCheckAdminCredentialsId(CredentialsHelper.storeCredentials(
                        new UsernamePasswordCredentialsImpl(CredentialsScope.SYSTEM, null, "d", "admin", "password"))),
                "Not an RSA SSH key credential");
        // A valid key works, but SSH provisioning is deprecated.
        assertThat(
                d.doCheckAdminCredentialsId(TestHelper.createRsaCredential("admin")).kind,
                equalTo(FormValidation.Kind.WARNING));
    }

    @Test
    void testOsFamiliesAreSuggested(JenkinsRule j) {
        final List<String> values =
                templateDescriptor(j).doAutoCompleteOsFamily("UBU").getValues();

        assertThat(values, hasItem("ubuntu"));
        assertTrue(values.stream().allMatch(v -> v.contains("ubu")));
    }

    @Test
    void testUserDataSupport(JenkinsRule j) throws Exception {
        createCloud(j, "stub", CLOUD);
        final JCloudsCloud gce = createCloud(j, "google-compute-engine", "gce");
        final JCloudsCloud digitalocean = createCloud(j, "digitalocean2", "do");

        assertFalse(templateDescriptor(j).isUserDataSupported(CLOUD));
        assertFalse(templateDescriptor(j).isUserDataSupported("nosuchcloud"));
        assertTrue(gce.isUserDataSupported());
        assertTrue(digitalocean.isUserDataSupported());
    }

    @Test
    void testCredentialsAreOnlyListedWithThePermissionToConfigure(JenkinsRule j) throws Exception {
        final String id = TestHelper.createRsaCredential("user");
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.ADMINISTER)
                .everywhere()
                .to("admin")
                .grant(Jenkins.READ)
                .everywhere()
                .to("reader"));
        final JCloudsSlaveTemplate.DescriptorImpl t = templateDescriptor(j);
        final JCloudsCloud.DescriptorImpl c = j.jenkins.getDescriptorByType(JCloudsCloud.DescriptorImpl.class);

        try (ACLContext ctx = ACL.as2(User.getById("reader", true).impersonate2())) {
            assertThat(values(t.doFillCredentialsIdItems(null, "current")), equalTo(List.of("current")));
            assertThat(values(t.doFillAdminCredentialsIdItems(null, "current")), equalTo(List.of("current")));
            assertThat(values(c.doFillCloudCredentialsIdItems(null, "current")), equalTo(List.of("current")));
            assertThat(values(c.doFillCloudGlobalKeyIdItems(null, "current")), equalTo(List.of("current")));
        }
        try (ACLContext ctx = ACL.as2(User.getById("admin", true).impersonate2())) {
            assertThat(values(t.doFillCredentialsIdItems(null, "")), hasItem(id));
            assertThat(values(c.doFillCloudGlobalKeyIdItems(null, "")), hasItem(id));
        }
    }

    @Test
    void testRetentionTimeOfTheCloud(JenkinsRule j) {
        final JCloudsCloud.DescriptorImpl d = j.jenkins.getDescriptorByType(JCloudsCloud.DescriptorImpl.class);

        assertThat(d.doCheckRetentionTime("-1").kind, equalTo(FormValidation.Kind.OK));
        assertError(d.doCheckRetentionTime("-2"), "Number must be >= -1");
        assertError(d.doCheckRetentionTime("abc"), "Not a number");
    }

    @Test
    void testKeysOfTheCloud(JenkinsRule j) throws Exception {
        TestHelper.createTestCloud(j, CLOUD);
        final JCloudsCloud c = JCloudsCloud.getByName(CLOUD);

        assertThat(c.getGlobalPrivateKey(), containsString("PRIVATE KEY"));
        assertThat(c.getGlobalPublicKey(), startsWith("ssh-rsa "));

        c.setCloudGlobalKeyId("nosuchkey");
        assertThat(c.getGlobalPrivateKey(), emptyString());
        assertThat(c.getGlobalPublicKey(), emptyString());
        c.setCloudGlobalKeyId(null);
        assertThat(c.getGlobalPrivateKey(), emptyString());
        assertThat(c.getGlobalPublicKey(), emptyString());
    }

    @Test
    void testIdsAreValidatedAgainstTheProvider(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, "stub", CLOUD);
        // The stub provider has several images of each name, so no regex matches exactly one image.
        assertError(c.validateImageNameRegex(".*"), "Ambiguous image name regex");
        assertError(c.validateImageNameRegex("nosuchimage"), "does not match any image");
        assertError(c.validateImageNameRegex("("), "Invalid image name regex syntax");
        assertError(c.validateImageNameRegex(" "), "Image Name Regex should not be empty");

        final JCloudsCloud noProvider = createCloud(j, "", "noprovider");
        assertError(noProvider.validateLocationId("x"), "Provider Name shouldn't be empty");
        assertError(noProvider.validateHardwareId("x"), "Provider Name should not be empty");
        assertError(noProvider.validateImageNameRegex("x"), "Provider Name shouldn't be empty");
    }

    @Test
    void testGroupPrefix(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, "stub", CLOUD);

        assertThat(c.prependGroupPrefix("tpl"), equalTo("pfx-tpl"));
        assertThat(c.prependGroupPrefix(null), equalTo(null));
    }

    @Test
    void testPhoneHomeMonitorsMustNotBeNull(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, "stub", CLOUD);

        assertThrows(IllegalArgumentException.class, () -> c.registerPhoneHomeMonitor(null));
        assertThrows(IllegalArgumentException.class, () -> c.unregisterPhoneHomeMonitor(null));
        assertFalse(c.phoneHomeNotify("nobody"));
    }

    @Test
    void testTemplatesCanBeReordered(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, "stub", CLOUD);
        for (String name : List.of("a", "b", "c")) {
            c.addTemplate(new CreatingTemplate(name, name, new OneShotEvent(), null, null));
        }

        final Page page = post(j, c, "reorder", "name", "c", "name", "a");

        assertThat(page.getWebResponse().getStatusCode(), equalTo(200));
        // Templates missing in the request go last.
        assertThat(
                JCloudsCloud.getByName(CLOUD).getTemplates().stream()
                        .map(t -> t.name)
                        .toList(),
                equalTo(List.of("c", "a", "b")));
        assertThat(post(j, c, "reorder").getWebResponse().getStatusCode(), greaterThanOrEqualTo(400));
    }

    @Test
    void testCancelledProvisioningStopsWaitingForTheAgent(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, "stub", CLOUD);
        final OneShotEvent release = new OneShotEvent();
        release.signal();
        // The agent never connects.
        final CreatingTemplate t = new CreatingTemplate(
                "tpl", "a", release, new JNLPLauncher(), j.jenkins.getRootDir().getAbsolutePath());
        c.addTemplate(t);
        t.createPermits.release(1);

        final Collection<NodeProvisioner.PlannedNode> planned = c.provision(new Cloud.CloudState(Label.get("a"), 0), 1);
        assertThat(planned, hasSize(1));
        awaitWaiting();

        // A failed attempt is not retried at once.
        Thread.sleep(2000);
        assertThat(waitingMessages(), equalTo(1L));

        planned.iterator().next().future.cancel(true);
        Thread.sleep(6000);

        assertThat(waitingMessages(), equalTo(1L));
    }

    private void awaitWaiting() throws InterruptedException {
        for (int i = 0; i < 100 && 0 == waitingMessages(); i++) {
            Thread.sleep(100);
        }
        assertThat(waitingMessages(), greaterThanOrEqualTo(1L));
    }

    private long waitingMessages() {
        return logging.getMessages().stream()
                .filter(m -> m.contains("not connected yet"))
                .count();
    }

    private static void assertError(FormValidation v, String message) {
        assertThat(v.kind, equalTo(FormValidation.Kind.ERROR));
        assertThat(v.getMessage(), containsString(Util.escape(message)));
    }

    private static JCloudsSlaveTemplate.DescriptorImpl templateDescriptor(JenkinsRule j) {
        return j.jenkins.getDescriptorByType(JCloudsSlaveTemplate.DescriptorImpl.class);
    }

    private static List<String> values(ListBoxModel m) {
        return m.stream().map(o -> o.value).filter(v -> !v.isEmpty()).collect(Collectors.toList());
    }

    private static Page post(JenkinsRule j, JCloudsCloud c, String action, String... params) throws Exception {
        final JenkinsRule.WebClient wc = j.createWebClient();
        wc.setThrowExceptionOnFailingStatusCode(false);
        final WebRequest req =
                new WebRequest(j.getURL().toURI().resolve(c.getUrl() + action).toURL(), HttpMethod.POST);
        final List<NameValuePair> values = new ArrayList<>();
        for (int i = 0; i < params.length; i += 2) {
            values.add(new NameValuePair(params[i], params[i + 1]));
        }
        req.setRequestParameters(values);
        return wc.getPage(wc.addCrumb(req));
    }

    /** A cloud with a fresh identity. */
    private static JCloudsCloud createCloud(JenkinsRule j, String provider, String name) throws Exception {
        final String cid = CredentialsHelper.storeCredentials(new UsernamePasswordCredentialsImpl(
                CredentialsScope.SYSTEM, null, "stub", "identity-" + UUID.randomUUID(), "credential"));
        final JCloudsCloud c = new JCloudsCloud(
                name,
                provider,
                cid,
                null,
                null,
                10,
                30,
                0,
                600 * 1000,
                600 * 1000,
                null,
                "pfx",
                true,
                new ArrayList<>());
        j.jenkins.clouds.add(c);
        return c;
    }
}
