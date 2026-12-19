package jenkins.plugins.jclouds.internal;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.emptyString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.cloudbees.jenkins.plugins.sshcredentials.impl.BasicSSHUserPrivateKey;
import com.cloudbees.jenkins.plugins.sshcredentials.impl.BasicSSHUserPrivateKey.DirectEntryPrivateKeySource;
import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.common.StandardUsernameCredentials;
import com.cloudbees.plugins.credentials.impl.UsernamePasswordCredentialsImpl;
import java.io.IOException;
import java.util.Properties;
import jenkins.plugins.jclouds.compute.TestHelper;
import jenkins.plugins.jclouds.credentials.OpenstackKeystoneV3;
import org.jclouds.ContextBuilder;
import org.jclouds.apis.Apis;
import org.jclouds.openstack.keystone.config.KeystoneProperties;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * {@link CredentialsHelper} looks up credentials, hands them to jclouds and hashes them for the CLI.
 */
@WithJenkins
class CredentialsHelperTest {

    @Test
    void testUsernamePasswordCredentials(JenkinsRule j) throws Exception {
        final String id = store(new UsernamePasswordCredentialsImpl(CredentialsScope.SYSTEM, null, "d", "user", "pw"));

        final Probe cb = new Probe();
        CredentialsHelper.setCredentials(cb, id);
        assertThat(cb.identity(), equalTo("user"));
        assertThat(cb.credential(), equalTo("pw"));
        final Properties overrides = new Properties();
        CredentialsHelper.setProject(id, overrides);
        assertTrue(overrides.isEmpty());
        assertFalse(CredentialsHelper.isRSACredential(id));
    }

    @Test
    void testOpenstackKeystoneV3Credentials(JenkinsRule j) throws Exception {
        final String id =
                store(new OpenstackKeystoneV3(CredentialsScope.SYSTEM, null, "d", "user", "pw", "dom", "prj"));

        final Probe cb = new Probe();
        CredentialsHelper.setCredentials(cb, id);
        assertThat(cb.identity(), equalTo("dom:user"));
        assertThat(cb.credential(), equalTo("pw"));
        final Properties overrides = new Properties();
        CredentialsHelper.setProject(id, overrides);
        assertThat(overrides.get(KeystoneProperties.KEYSTONE_VERSION), equalTo("3"));
        assertThat(overrides.get(KeystoneProperties.SCOPE), equalTo("project:prj"));
    }

    @Test
    void testOpenstackKeystoneV3CredentialsWithoutDomainAndProject(JenkinsRule j) throws Exception {
        final String id = store(new OpenstackKeystoneV3(CredentialsScope.SYSTEM, null, "d", "user", "pw", null, null));

        final Probe cb = new Probe();
        CredentialsHelper.setCredentials(cb, id);
        assertThat(cb.identity(), equalTo("default:user"));
        final Properties overrides = new Properties();
        CredentialsHelper.setProject(id, overrides);
        assertThat(overrides.get(KeystoneProperties.KEYSTONE_VERSION), equalTo("3"));
        assertThat(overrides.get(KeystoneProperties.SCOPE), nullValue());
    }

    @Test
    void testSshKeyCredentials(JenkinsRule j) throws Exception {
        final String id = TestHelper.createRsaCredential("keyuser");

        final Probe cb = new Probe();
        CredentialsHelper.setCredentials(cb, id);
        assertThat(cb.identity(), equalTo("keyuser"));
        assertThat(cb.credential(), containsString("PRIVATE KEY"));
        final Properties overrides = new Properties();
        CredentialsHelper.setProject(id, overrides);
        assertTrue(overrides.isEmpty());
        assertTrue(CredentialsHelper.isRSACredential(id));
        assertThat(CredentialsHelper.getKeyPairFromCredential(id), notNullValue());
    }

    @Test
    void testMissingCredentials(JenkinsRule j) throws Exception {
        assertThat(CredentialsHelper.getCredentialsById(null), nullValue());
        assertThat(CredentialsHelper.getCredentialsById(""), nullValue());
        assertThat(CredentialsHelper.getCredentialsById("nosuchid"), nullValue());
        assertThat(
                assertThrows(RuntimeException.class, () -> CredentialsHelper.setCredentials(new Probe(), "nosuchid"))
                        .getMessage(),
                equalTo("Could not retrieve credentials"));
        assertThat(
                assertThrows(RuntimeException.class, () -> CredentialsHelper.setProject("nosuchid", new Properties()))
                        .getMessage(),
                equalTo("Could not retrieve credentials"));
        assertThat(
                assertThrows(RuntimeException.class, () -> CredentialsHelper.getCredentialsHash("nosuchid"))
                        .getMessage(),
                equalTo("Could not retrieve credentials with id nosuchid"));
        assertThat(
                assertThrows(IOException.class, () -> CredentialsHelper.getKeyPairFromCredential("nosuchid"))
                        .getMessage(),
                equalTo("Credential nosuchid is not available"));
        assertThat(CredentialsHelper.getKeyPairFromCredential(null), nullValue());
        assertThat(CredentialsHelper.getKeyPairFromCredential(""), nullValue());
        assertThat(CredentialsHelper.getPrivateKey(null), emptyString());
        assertThat(CredentialsHelper.storeCredentials(null), nullValue());
    }

    @Test
    void testHashesChangeWithEveryField(JenkinsRule j) throws Exception {
        final String base = hash(new UsernamePasswordCredentialsImpl(CredentialsScope.SYSTEM, null, "d", "u", "p"));
        // The description and the id are not part of the hash.
        assertThat(
                hash(new UsernamePasswordCredentialsImpl(CredentialsScope.SYSTEM, null, "other", "u", "p")),
                equalTo(base));
        assertThat(
                hash(new UsernamePasswordCredentialsImpl(CredentialsScope.SYSTEM, null, "d", "x", "p")),
                not(equalTo(base)));
        assertThat(
                hash(new UsernamePasswordCredentialsImpl(CredentialsScope.SYSTEM, null, "d", "u", "x")),
                not(equalTo(base)));

        final String os = hash(new OpenstackKeystoneV3(CredentialsScope.SYSTEM, null, "d", "u", "p", "dom", "prj"));
        assertThat(os, not(equalTo(base)));
        assertThat(
                hash(new OpenstackKeystoneV3(CredentialsScope.SYSTEM, null, "d", "u", "p", "x", "prj")),
                not(equalTo(os)));
        assertThat(
                hash(new OpenstackKeystoneV3(CredentialsScope.SYSTEM, null, "d", "u", "p", "dom", "x")),
                not(equalTo(os)));
        assertThat(
                hash(new OpenstackKeystoneV3(CredentialsScope.SYSTEM, null, "d", "u", "x", "dom", "prj")),
                not(equalTo(os)));

        final String key = hash(sshKey("u", ""));
        assertThat(hash(sshKey("x", "")), not(equalTo(key)));
        assertThat(hash(sshKey("u", "passphrase")), not(equalTo(key)));
    }

    private static BasicSSHUserPrivateKey sshKey(String user, String passphrase) {
        return new BasicSSHUserPrivateKey(
                CredentialsScope.SYSTEM,
                null,
                user,
                new DirectEntryPrivateKeySource(TestHelper.rsaPrivateKey()),
                passphrase,
                "key");
    }

    private static String hash(StandardUsernameCredentials c) throws Exception {
        return CredentialsHelper.getCredentialsHash(store(c));
    }

    private static String store(StandardUsernameCredentials c) throws IOException {
        return CredentialsHelper.storeCredentials(c);
    }

    /** Makes the credentials set on a ContextBuilder visible. */
    private static final class Probe extends ContextBuilder {
        Probe() {
            super(Apis.withId("stub"));
        }

        String identity() {
            return identity.orNull();
        }

        String credential() {
            return credential;
        }
    }
}
