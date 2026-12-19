package jenkins.plugins.jclouds.compute;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

import com.cloudbees.plugins.credentials.SystemCredentialsProvider;
import java.util.ArrayList;
import java.util.List;
import jenkins.model.Jenkins;
import org.jenkinsci.plugins.configfiles.GlobalConfigFiles;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Loading of saved clouds and templates.
 */
@WithJenkins
class ConfigLoadingTest {

    @Test
    void testJnlpTemplateWithoutCredentialsIsLoaded(JenkinsRule j) throws Exception {
        final String key = TestHelper.createRsaCredential("cloudkey");
        final JCloudsCloud c = new JCloudsCloud(
                "jnlpcloud", "stub", key, key, null, 1, 30, 0, 1000, 1000, null, "pfx", true, new ArrayList<>());
        c.addTemplate(jnlpTemplate());
        j.jenkins.clouds.add(c);
        j.jenkins.save();
        final int credentials = credentialCount();

        j.jenkins.reload();

        final JCloudsCloud loaded = JCloudsCloud.getByName("jnlpcloud");
        assertThat(loaded, notNullValue());
        final JCloudsSlaveTemplate t = loaded.getTemplate("tpl");
        assertThat(t, notNullValue());
        assertThat(t.getCredentialsId(), nullValue());
        assertThat(credentialCount(), equalTo(credentials));
    }

    @Test
    void testSettingsOfVersionsBefore2_11AreIgnored(JenkinsRule j) throws Exception {
        final String xml = "<jenkins.plugins.jclouds.compute.JCloudsCloud>"
                + "<name>old</name><providerName>openstack-nova</providerName>"
                + "<identity>olduser</identity><credential>oldsecret</credential>"
                + "<privateKey>" + TestHelper.rsaPrivateKey() + "</privateKey><publicKey>ssh-rsa AAAA</publicKey>"
                + "<instanceCap>1</instanceCap><groupPrefix>pfx</groupPrefix>"
                + "<templates><jenkins.plugins.jclouds.compute.JCloudsSlaveTemplate>"
                + "<name>tpl</name><labelString>a</labelString><numExecutors>1</numExecutors>"
                + "<jenkinsUser>builder</jenkinsUser><vmUser>admin</vmUser><vmPassword>pw</vmPassword>"
                + "<userData>#!/bin/sh\necho ud</userData><initScript>echo init</initScript>"
                + "<assignFloatingIp>true</assignFloatingIp>"
                + "</jenkins.plugins.jclouds.compute.JCloudsSlaveTemplate></templates>"
                + "</jenkins.plugins.jclouds.compute.JCloudsCloud>";

        final JCloudsCloud c = (JCloudsCloud) Jenkins.XSTREAM2.fromXML(xml);

        assertThat(c.getCloudCredentialsId(), nullValue());
        assertThat(c.getCloudGlobalKeyId(), nullValue());
        final JCloudsSlaveTemplate t = c.getTemplate("tpl");
        assertThat(t.getCredentialsId(), nullValue());
        assertThat(t.getAdminCredentialsId(), nullValue());
        assertThat(t.getInitScriptId(), nullValue());
        assertThat(t.getUserDataEntries(), nullValue());
        assertThat(t.assignPublicIp, equalTo(false));
        assertThat(t.getJenkinsUser(), equalTo("jenkins"));
        assertThat(t.getAdminUser(), equalTo("root"));
        assertThat(credentialCount(), equalTo(0));
        assertThat(GlobalConfigFiles.get().getConfigs(), empty());
    }

    private static int credentialCount() {
        return SystemCredentialsProvider.getInstance().getCredentials().size();
    }

    private static JCloudsSlaveTemplate jnlpTemplate() {
        return new JCloudsSlaveTemplate(
                "tpl",
                "57",
                null,
                "small",
                1,
                512,
                null,
                null,
                null,
                "a",
                "Description",
                null /* initScriptId */,
                1 /* numExecutors */,
                false /* stopOnTerminate */,
                null /* jvmOptions */,
                true /* preExistingJenkinsUser */,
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
                null /* credentialsId */,
                null /* adminCredentialsId */,
                "NORMAL",
                false /* useConfigDrive */,
                false /* isPreemptible */,
                List.of() /* userDataEntries */,
                null /* preferredAddress */,
                true /* useJnlp */,
                false /* jnlpProvision */);
    }
}
