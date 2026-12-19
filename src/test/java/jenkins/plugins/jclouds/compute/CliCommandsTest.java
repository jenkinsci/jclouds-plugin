package jenkins.plugins.jclouds.compute;

import static hudson.cli.CLICommandInvoker.Matcher.failedWith;
import static hudson.cli.CLICommandInvoker.Matcher.succeeded;
import static hudson.cli.CLICommandInvoker.Matcher.succeededSilently;
import static jenkins.plugins.jclouds.compute.StubAgents.agent;
import static jenkins.plugins.jclouds.compute.StubAgents.computer;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

import com.cloudbees.plugins.credentials.CredentialsProvider;
import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.common.StandardUsernameCredentials;
import com.cloudbees.plugins.credentials.domains.Domain;
import com.cloudbees.plugins.credentials.impl.UsernamePasswordCredentialsImpl;
import hudson.cli.CLICommandInvoker;
import hudson.util.OneShotEvent;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import jenkins.plugins.jclouds.config.UserDataScript;
import jenkins.plugins.jclouds.internal.CredentialsHelper;
import org.jenkinsci.plugins.configfiles.GlobalConfigFiles;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Successful runs of the jclouds CLI commands, and the checks of templates imported with them.
 */
@WithJenkins
class CliCommandsTest {

    @Test
    void testProvisionPrintsTheAgent(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 10);
        final CreatingTemplate t = provisioningTemplate(j, c);
        t.createPermits.release(3);

        CLICommandInvoker.Result res = new CLICommandInvoker(j, "jclouds-provision").invokeWithArgs("tpl");
        assertThat(res, succeeded());
        assertThat(
                res.stdout(),
                matchesPattern("(?s)Provisioned node pfx-tpl-\\w+ with Address\\(es\\) \\d+\\.\\d+\\.\\d+\\.\\d+.*"));

        res = new CLICommandInvoker(j, "jclouds-provision").invokeWithArgs("-f", "JSON", "tpl", CLOUD);
        assertThat(res, succeeded());
        assertThat(
                res.stdout(),
                matchesPattern(
                        "(?s)\\{ \"name\": \"pfx-tpl-\\w+\", \"addr\": \\[\"\\d+\\.\\d+\\.\\d+\\.\\d+\".*\\] }.*"));

        res = new CLICommandInvoker(j, "jclouds-provision").invokeWithArgs("-f", "PROPERTIES", "tpl");
        assertThat(res, succeeded());
        assertThat(res.stdout(), matchesPattern("(?s)name=pfx-tpl-\\w+\\R(addr=\\d+\\.\\d+\\.\\d+\\.\\d+\\R)+"));

        assertThat(j.jenkins.getNodes().size(), equalTo(3));
    }

    @Test
    void testProvisionFindsTheCloudOfTheTemplate(JenkinsRule j) throws Exception {
        // With more than one cloud, the cloud is found by the template.
        TestHelper.createTestCloud(j, "other");
        final JCloudsCloud c = createCloud(j, 0);
        provisioningTemplate(j, c);

        final CLICommandInvoker.Result res = new CLICommandInvoker(j, "jclouds-provision").invokeWithArgs("tpl");
        assertThat(res, failedWith(2));
        assertThat(res.stderr(), containsString("cloud profile: \"" + CLOUD + "\""));
    }

    @Test
    void testProvisionStopsAtTheCloudsCap(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 0);
        provisioningTemplate(j, c);

        final CLICommandInvoker.Result res = new CLICommandInvoker(j, "jclouds-provision").invokeWithArgs("tpl");
        assertThat(res, failedWith(2));
        assertThat(
                res.stderr(),
                containsString("Instance cap for this cloud is now reached for cloud profile: \"" + CLOUD
                        + "\", template \"tpl\""));
    }

    @Test
    void testProvisionStopsAtTheTemplatesCap(JenkinsRule j) throws Exception {
        final JCloudsCloud c = createCloud(j, 10);
        final CreatingTemplate t = provisioningTemplate(j, c);
        t.setInstanceCap(1);
        t.createPermits.release(1);
        assertThat(new CLICommandInvoker(j, "jclouds-provision").invokeWithArgs("tpl"), succeeded());

        final CLICommandInvoker.Result res = new CLICommandInvoker(j, "jclouds-provision").invokeWithArgs("tpl");
        assertThat(res, failedWith(2));
        assertThat(
                res.stderr(),
                containsString("Instance cap of template \"tpl\" is now reached for cloud profile: \"" + CLOUD + "\""));
    }

    @Test
    void testExpireSetsTheRetentionTimeToZero(JenkinsRule j) throws Exception {
        final JCloudsCloud c = StubAgents.createCloud(j, 30, 0);
        final JCloudsSlave a = agent(j, c).retentionTime(60).add();

        assertThat(new CLICommandInvoker(j, "jclouds-expire").invokeWithArgs(a.getNodeName()), succeededSilently());
        assertThat(computer(a).getRetentionTime(), equalTo(0));
    }

    @Test
    void testExpireRejectsOtherAgents(JenkinsRule j) throws Exception {
        final String name = j.createSlave().getNodeName();

        final CLICommandInvoker.Result res = new CLICommandInvoker(j, "jclouds-expire").invokeWithArgs(name);
        assertThat(res, failedWith(2));
        assertThat(res.stderr(), containsString("Node \"" + name + "\" was not provided by JClouds."));
    }

    @Test
    void testJnlpTemplateWithoutCredentialsCanBeExportedAndImported(JenkinsRule j) throws Exception {
        final JCloudsCloud c = cloudWithKeys(j);
        c.addTemplate(template("tpl", null, null, true));

        final String xml = getTemplate(j, "tpl");
        assertThat(xml, not(containsString("credentialsId")));

        assertThat(createTemplate(j, xml.replace("<name>tpl</name>", "<name>copy</name>")), succeededSilently());
        assertThat(c.getTemplate("copy"), notNullValue());
        assertThat(c.getTemplate("copy").getCredentialsId(), nullValue());
    }

    @Test
    void testTemplateWithoutCredentialsNeedsJnlp(JenkinsRule j) throws Exception {
        final JCloudsCloud c = cloudWithKeys(j);
        c.addTemplate(template("tpl", null, null, true));
        final String xml = getTemplate(j, "tpl")
                .replace("<name>tpl</name>", "<name>copy</name>")
                .replace("<useJnlp>true</useJnlp>", "<useJnlp>false</useJnlp>");

        final CLICommandInvoker.Result res = createTemplate(j, xml);
        assertThat(res, failedWith(4));
        assertThat(res.stderr(), containsString("credentialsId null of template copy does not resolve"));
    }

    @Test
    void testMissingInitScriptIsRejected(JenkinsRule j) throws Exception {
        final JCloudsCloud c = cloudWithKeys(j);
        final String cid = TestHelper.createRsaCredential("jenkins");
        final String sid = UUID.randomUUID().toString();
        GlobalConfigFiles.get().save(new UserDataScript(sid, "init", "", "#!/bin/sh\necho hi\n"));
        c.addTemplate(template("tpl", cid, sid, false));
        final String xml = getTemplate(j, "tpl").replace("<name>tpl</name>", "<name>copy</name>");
        GlobalConfigFiles.get().remove(sid);

        // With the hash of the exported init script ...
        CLICommandInvoker.Result res = createTemplate(j, xml);
        assertThat(res, failedWith(4));
        assertThat(res.stderr(), containsString("initScriptId " + sid + " in template copy does not resolve"));

        // ... and without it.
        res = createTemplate(j, xml.replaceAll("<initScriptId sha256=\"\\w+\">", "<initScriptId>"));
        assertThat(res, failedWith(4));
        assertThat(res.stderr(), containsString("initScriptId " + sid + " in template copy does not resolve"));
        assertThat(c.getTemplate("copy"), nullValue());
    }

    @Test
    void testChangedCredentialsWithSpecialCharactersInTheIdAreDetected(JenkinsRule j) throws Exception {
        final JCloudsCloud c = cloudWithKeys(j);
        final String cid = "build+key";
        CredentialsHelper.storeCredentials(
                new UsernamePasswordCredentialsImpl(CredentialsScope.SYSTEM, cid, "", "jenkins", "secret"));
        c.addTemplate(template("tpl", cid, null, false));
        final String xml = getTemplate(j, "tpl").replace("<name>tpl</name>", "<name>copy</name>");
        assertThat(xml, containsString("<credentialsId sha256="));

        // The credentials are replaced by different ones with the same ID.
        CredentialsProvider.lookupStores(j.jenkins)
                .iterator()
                .next()
                .updateCredentials(
                        Domain.global(),
                        CredentialsHelper.getCredentialsById(cid),
                        new UsernamePasswordCredentialsImpl(CredentialsScope.SYSTEM, cid, "", "jenkins", "other"));

        final CLICommandInvoker.Result res = createTemplate(j, xml);
        assertThat(res, failedWith(4));
        assertThat(
                res.stderr(),
                containsString("credentialsId " + cid + " of template copy resolves to a different credential"));
    }

    private static final String CLOUD = "clicloud";

    /** A stub cloud with a fresh identity. */
    private static JCloudsCloud createCloud(JenkinsRule j, int instanceCap) throws Exception {
        final StandardUsernameCredentials suc = new UsernamePasswordCredentialsImpl(
                CredentialsScope.SYSTEM, null, "stub", "identity-" + UUID.randomUUID(), "credential");
        final JCloudsCloud c = new JCloudsCloud(
                CLOUD,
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

    /** A cloud with credentials and a global key, like the CLI tests of clouds use. */
    private static JCloudsCloud cloudWithKeys(JenkinsRule j) throws Exception {
        TestHelper.createTestCloud(j, CLOUD);
        return JCloudsCloud.getByName(CLOUD);
    }

    /** A template, whose instances are created in the stub provider and become agents without connecting. */
    private static CreatingTemplate provisioningTemplate(JenkinsRule j, JCloudsCloud c) throws Exception {
        final OneShotEvent release = new OneShotEvent();
        release.signal();
        final CreatingTemplate t = new CreatingTemplate(
                "tpl",
                "a",
                release,
                new hudson.slaves.JNLPLauncher(),
                j.jenkins.getRootDir().getAbsolutePath());
        c.addTemplate(t);
        return t;
    }

    private static JCloudsSlaveTemplate template(String name, String cid, String initScriptId, boolean useJnlp) {
        return new JCloudsSlaveTemplate(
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
                initScriptId,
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
                false /* waitPhoneHome */,
                0 /* waitPhoneHomeTimeout */,
                null /* keyPairName */,
                false /* assignPublicIp */,
                null /* networks */,
                null /* securityGroups */,
                cid,
                null /* adminCredentialsId */,
                "NORMAL",
                false /* useConfigDrive */,
                false /* isPreemptible */,
                List.of() /* userDataEntries */,
                null /* preferredAddress */,
                useJnlp,
                false /* jnlpProvision */);
    }

    private static String getTemplate(JenkinsRule j, String name) throws Exception {
        final CLICommandInvoker.Result res = new CLICommandInvoker(j, "jclouds-get-template").invokeWithArgs(name);
        assertThat(res, succeeded());
        return res.stdout();
    }

    private static CLICommandInvoker.Result createTemplate(JenkinsRule j, String xml) throws Exception {
        return new CLICommandInvoker(j, "jclouds-create-template")
                .withStdin(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)))
                .invokeWithArgs("copy", CLOUD);
    }
}
