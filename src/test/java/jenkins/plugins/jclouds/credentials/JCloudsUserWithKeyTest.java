package jenkins.plugins.jclouds.credentials;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;

import com.cloudbees.plugins.credentials.CredentialsProvider;
import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.SystemCredentialsProvider;
import hudson.security.csrf.CrumbIssuer;
import jakarta.servlet.ServletRequest;
import java.io.File;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.sf.json.JSONObject;
import org.htmlunit.FormEncodingType;
import org.htmlunit.HttpMethod;
import org.htmlunit.WebRequest;
import org.htmlunit.util.KeyDataPair;
import org.htmlunit.util.NameValuePair;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Credentials with a username and a private key, optionally imported from a Google JSON key file.
 */
@WithJenkins
class JCloudsUserWithKeyTest {

    private static final String KEY = "-----BEGIN PRIVATE KEY-----\nMIIfake\n-----END PRIVATE KEY-----\n";

    @Test
    void testUsernameAndKeyAreTakenAsEntered(JenkinsRule j) {
        final JCloudsUserWithKey c =
                new JCloudsUserWithKey(CredentialsScope.GLOBAL, "id1", "Description", "admin", KEY, null);

        assertThat(c.getUsername(), equalTo("admin"));
        assertThat(c.getPrivateKeys(), equalTo(List.of(KEY)));
        assertThat(c.getDescription(), equalTo("Description"));
    }

    @Test
    void testMissingUsernameBecomesUnknown(JenkinsRule j) {
        assertThat(
                new JCloudsUserWithKey(CredentialsScope.GLOBAL, "id1", null, "", KEY, null).getUsername(),
                equalTo("unknown"));
        assertThat(
                new JCloudsUserWithKey(CredentialsScope.GLOBAL, "id2", null, null, KEY, null).getUsername(),
                equalTo("unknown"));
    }

    @Test
    void testGoogleJsonKeyIsImported(JenkinsRule j, @TempDir Path tmp) throws Exception {
        final JSONObject key = new JSONObject();
        key.put("type", "service_account");
        key.put("project_id", "my-project");
        key.put("client_email", "jenkins@my-project.iam.gserviceaccount.com");
        key.put("private_key", KEY);
        final File file = tmp.resolve("key.json").toFile();
        Files.writeString(file.toPath(), key.toString(), StandardCharsets.UTF_8);

        // Entered values are replaced by the ones from the key file.
        create(j, "imported", "ignored", "ignored key", "ignored description", file);

        final JCloudsUserWithKey c = stored("imported");
        assertThat(c.getUsername(), equalTo("jenkins@my-project.iam.gserviceaccount.com"));
        assertThat(c.getPrivateKeys(), equalTo(List.of(KEY)));
        assertThat(c.getDescription(), equalTo("Imported JSON key for my-project"));
    }

    @Test
    void testEnteredValuesAreUsedWithoutAKeyFile(JenkinsRule j) throws Exception {
        create(j, "entered", "admin", KEY, "Description", null);

        final JCloudsUserWithKey c = stored("entered");
        assertThat(c.getUsername(), equalTo("admin"));
        assertThat(c.getPrivateKeys(), equalTo(List.of(KEY)));
        assertThat(c.getDescription(), equalTo("Description"));
    }

    @Test
    void testInvalidKeyFileFallsBackToTheEnteredValues(JenkinsRule j, @TempDir Path tmp) throws Exception {
        final File file = tmp.resolve("key.json").toFile();
        Files.writeString(file.toPath(), "this is not json", StandardCharsets.UTF_8);

        create(j, "invalid", "admin", KEY, "Description", file);

        final JCloudsUserWithKey c = stored("invalid");
        assertThat(c.getUsername(), equalTo("admin"));
        assertThat(c.getPrivateKeys(), equalTo(List.of(KEY)));
        assertThat(c.getDescription(), equalTo("Description"));
    }

    private static JCloudsUserWithKey stored(String id) {
        final JCloudsUserWithKey ret =
                CredentialsProvider.lookupCredentialsInItemGroup(JCloudsUserWithKey.class, null, null, List.of())
                        .stream()
                        .filter(c -> id.equals(c.getId()))
                        .findFirst()
                        .orElse(null);
        assertThat(ret, notNullValue());
        return ret;
    }

    /** Submits the "New credentials" form, like a browser does, optionally with an uploaded key file. */
    private static void create(
            JenkinsRule j, String id, String username, String privateKey, String description, File jsonFile)
            throws Exception {
        final JSONObject cred = new JSONObject();
        cred.put("stapler-class", JCloudsUserWithKey.class.getName());
        cred.put("$class", JCloudsUserWithKey.class.getName());
        cred.put("scope", "GLOBAL");
        cred.put("id", id);
        cred.put("description", description);
        cred.put("username", username);
        cred.put("privateKey", privateKey);
        // A file input with jsonAware refers to its multipart part by name.
        cred.put("jsonFile", null == jsonFile ? "" : "file0");
        final JSONObject form = new JSONObject();
        form.put("credentials", cred);

        final JenkinsRule.WebClient wc = j.createWebClient();
        final WebRequest req = new WebRequest(
                resolve(j.getURL(), "manage/credentials/store/system/domain/_/createCredentials"), HttpMethod.POST);
        req.setEncodingType(FormEncodingType.MULTIPART);
        final List<NameValuePair> params = new ArrayList<>();
        params.add(new NameValuePair("json", form.toString()));
        if (null != jsonFile) {
            params.add(new KeyDataPair("file0", jsonFile, "key.json", "application/json", StandardCharsets.UTF_8));
        }
        req.setRequestParameters(params);
        // The crumb is not read from a multipart body, so send it as a header, like a browser does.
        final CrumbIssuer issuer = j.jenkins.getCrumbIssuer();
        req.setAdditionalHeader(issuer.getDescriptor().getCrumbRequestField(), issuer.getCrumb((ServletRequest) null));
        wc.getPage(req);
        assertThat(SystemCredentialsProvider.getInstance().getCredentials().isEmpty(), equalTo(false));
    }

    private static URL resolve(URL base, String path) throws Exception {
        return base.toURI().resolve(path).toURL();
    }
}
