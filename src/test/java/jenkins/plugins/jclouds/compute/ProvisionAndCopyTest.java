package jenkins.plugins.jclouds.compute;

import static hudson.cli.CLICommandInvoker.Matcher.succeededSilently;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;

import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.common.StandardUsernameCredentials;
import com.cloudbees.plugins.credentials.impl.UsernamePasswordCredentialsImpl;
import hudson.cli.CLICommandInvoker;
import hudson.slaves.JNLPLauncher;
import hudson.util.OneShotEvent;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import jenkins.model.Jenkins;
import jenkins.plugins.jclouds.internal.CredentialsHelper;
import org.htmlunit.HttpMethod;
import org.htmlunit.Page;
import org.htmlunit.WebRequest;
import org.htmlunit.html.HtmlForm;
import org.htmlunit.html.HtmlPage;
import org.htmlunit.util.NameValuePair;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * The "Provision via JClouds" button, copying templates in the UI, and that templates created
 * or changed with the CLI are saved. A template copied in the UI is only added, when its form
 * is submitted.
 */
@WithJenkins
class ProvisionAndCopyTest {

    private static final String CLOUD = "uicloud";

    @Test
    void testProvisionButtonStartsAnAgentAndShowsIt(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 10);
        final CreatingTemplate t = provisioningTemplate(j, c);
        t.createPermits.release(1);

        final Page page = post(j, c, "provision", "tplname", "tpl");

        assertThat(page.getWebResponse().getStatusCode(), equalTo(200));
        assertThat(j.jenkins.getNodes(), hasSize(1));
        final String node = j.jenkins.getNodes().get(0).getNodeName();
        assertThat(page.getUrl().toString(), endsWith("/computer/" + node + "/"));
    }

    @Test
    void testProvisionButtonReportsErrors(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 10);
        provisioningTemplate(j, c);

        assertError(post(j, c, "provision"), "The agent template name query parameter is missing");
        assertError(post(j, c, "provision", "tplname", "nosuchtpl"), "No such agent template with name : nosuchtpl");
        final JCloudsCloud full = createCloud(j, 0, "fullcloud");
        provisioningTemplate(j, full);
        assertError(post(j, full, "provision", "tplname", "tpl"), "Instance cap of fullcloud reached");
        assertThat(j.jenkins.getNodes(), hasSize(0));
    }

    @Test
    void testProvisionButtonStopsAtTheTemplatesCap(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 10);
        final CreatingTemplate t = provisioningTemplate(j, c);
        t.setInstanceCap(1);
        t.createPermits.release(1);
        post(j, c, "provision", "tplname", "tpl");

        assertError(post(j, c, "provision", "tplname", "tpl"), "Instance cap of template tpl in " + CLOUD + " reached");
        assertThat(j.jenkins.getNodes(), hasSize(1));
    }

    @Test
    void testProvisionButtonNeedsThePermission(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 10);
        provisioningTemplate(j, c);
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(
                new MockAuthorizationStrategy().grant(Jenkins.READ).everywhere().to("reader"));

        final JenkinsRule.WebClient wc = j.createWebClient().login("reader");
        wc.setThrowExceptionOnFailingStatusCode(false);
        final Page page = wc.getPage(request(wc, j, c, "provision", "tplname", "tpl"));

        assertThat(page.getWebResponse().getStatusCode(), equalTo(403));
        assertThat(j.jenkins.getNodes(), hasSize(0));
    }

    @Test
    void testCopiedTemplateIsOnlyAddedOnSave(JenkinsRule j) throws Exception {
        TestHelper.createTestCloudWithTemplate(j, CLOUD);
        final JCloudsCloud c = JCloudsCloud.getByName(CLOUD);
        final JCloudsSlaveTemplate source = c.getTemplate("FooTemplate");
        final String name = "copy $1 & <b>";

        final Page page = post(j, c, "create", "name", name, "mode", "on", "from", "FooTemplate");

        assertThat(page.getWebResponse().getStatusCode(), equalTo(200));
        assertThat(c.getTemplates(), hasSize(1));
        final HtmlForm form = ((HtmlPage) page).getFormByName("config");
        assertThat(form.getInputByName("_.name").getValue(), equalTo(name));
        assertThat(form.getInputByName("_.labelString").getValue(), equalTo(source.labelString));
        // The cloud supports user data, so the copy's user data are in the form.
        assertThat(page.getWebResponse().getContentAsString(), not(containsString("Not supported with jclouds")));

        j.submit(form);

        assertThat(c.getTemplates(), hasSize(2));
        assertThat(c.getTemplate(name).labelString, equalTo(source.labelString));
        j.jenkins.reload();
        assertThat(JCloudsCloud.getByName(CLOUD).getTemplate(name), notNullValue());
    }

    @Test
    void testNewTemplateFormKnowsTheCloud(JenkinsRule j) throws Exception {
        TestHelper.createTestCloudWithTemplate(j, CLOUD);
        final JCloudsCloud c = JCloudsCloud.getByName(CLOUD);

        final Page page = post(j, c, "create", "name", "new", "json", "{\"name\": \"new\"}");

        final HtmlForm form = ((HtmlPage) page).getFormByName("config");
        assertThat(form.getInputByName("cloudName").getValue(), equalTo(CLOUD));
        assertThat(page.getWebResponse().getContentAsString(), not(containsString("Not supported with jclouds")));
    }

    @Test
    void testCopyReportsErrors(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 10);
        provisioningTemplate(j, c);

        assertError(post(j, c, "create", "name", "copy", "mode", "on", "from", "nosuchtpl"), "No template named");
        assertError(post(j, c, "create", "name", "copy", "mode", "on"), "No source template was specified");
        assertError(post(j, c, "create", "name", " ", "mode", "on", "from", "tpl"), "must not be empty");
        assertError(post(j, c, "create", "name", "tpl", "mode", "on", "from", "tpl"), "already exists");
        assertThat(c.getTemplates(), hasSize(1));
    }

    @Test
    void testTemplatesCreatedWithTheCliAreSaved(JenkinsRule j) throws Exception {
        TestHelper.createTestCloudWithTemplate(j, CLOUD);
        final JCloudsCloud c = JCloudsCloud.getByName(CLOUD);
        final String xml = Jenkins.XSTREAM.toXML(c.getTemplate("FooTemplate"));

        assertThat(
                new CLICommandInvoker(j, "jclouds-copy-template").invokeWithArgs("FooTemplate", "copied"),
                succeededSilently());
        assertThat(
                new CLICommandInvoker(j, "jclouds-create-template")
                        .withStdin(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)))
                        .invokeWithArgs("created", CLOUD),
                succeededSilently());
        assertThat(
                new CLICommandInvoker(j, "jclouds-update-template")
                        .withStdin(new ByteArrayInputStream(xml.replaceFirst(
                                        "<labelString>[^<]*</labelString>", "<labelString>changed</labelString>")
                                .getBytes(StandardCharsets.UTF_8)))
                        .invokeWithArgs("FooTemplate", CLOUD),
                succeededSilently());

        j.jenkins.reload();

        final JCloudsCloud loaded = JCloudsCloud.getByName(CLOUD);
        assertThat(loaded.getTemplate("copied"), notNullValue());
        assertThat(loaded.getTemplate("created"), notNullValue());
        assertThat(loaded.getTemplate("FooTemplate").labelString, equalTo("changed"));
    }

    @Test
    void testTemplateNamesWithSpecialCharactersCanBeCopiedWithTheCli(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 10);
        c.addTemplate(new CreatingTemplate("tpl", "a", new OneShotEvent(), null, null));

        assertThat(
                new CLICommandInvoker(j, "jclouds-copy-template").invokeWithArgs("tpl", "a $1 & <b>"),
                succeededSilently());
        assertThat(c.getTemplate("a $1 & <b>"), notNullValue());
        assertThat(c.getTemplate("tpl"), notNullValue());
    }

    private static void assertError(Page page, String message) {
        assertThat(page.getWebResponse().getContentAsString(), containsString(message));
        assertThat(page.getWebResponse().getStatusCode(), greaterThanOrEqualTo(400));
    }

    private static Page post(JenkinsRule j, JCloudsCloud c, String action, String... params) throws Exception {
        final JenkinsRule.WebClient wc = j.createWebClient();
        wc.setThrowExceptionOnFailingStatusCode(false);
        return wc.getPage(request(wc, j, c, action, params));
    }

    private static WebRequest request(
            JenkinsRule.WebClient wc, JenkinsRule j, JCloudsCloud c, String action, String... params) throws Exception {
        final WebRequest req =
                new WebRequest(j.getURL().toURI().resolve(c.getUrl() + action).toURL(), HttpMethod.POST);
        final List<NameValuePair> values = new ArrayList<>();
        for (int i = 0; i < params.length; i += 2) {
            values.add(new NameValuePair(params[i], params[i + 1]));
        }
        req.setRequestParameters(values);
        return wc.addCrumb(req);
    }

    private static JCloudsCloud createCloud(JenkinsRule j, int instanceCap) throws Exception {
        return createCloud(j, instanceCap, CLOUD);
    }

    /** A stub cloud with a fresh identity. */
    private static JCloudsCloud createCloud(JenkinsRule j, int instanceCap, String name) throws Exception {
        final StandardUsernameCredentials suc = new UsernamePasswordCredentialsImpl(
                CredentialsScope.SYSTEM, null, "stub", "identity-" + UUID.randomUUID(), "credential");
        final JCloudsCloud c = new JCloudsCloud(
                name,
                "stub",
                CredentialsHelper.storeCredentials(suc),
                null,
                null,
                instanceCap,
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

    /** A template, whose instances are created in the stub provider and become agents without connecting. */
    private static CreatingTemplate provisioningTemplate(JenkinsRule j, JCloudsCloud c) throws Exception {
        final OneShotEvent release = new OneShotEvent();
        release.signal();
        final CreatingTemplate t = new CreatingTemplate(
                "tpl", "a", release, new JNLPLauncher(), j.jenkins.getRootDir().getAbsolutePath());
        c.addTemplate(t);
        return t;
    }
}
