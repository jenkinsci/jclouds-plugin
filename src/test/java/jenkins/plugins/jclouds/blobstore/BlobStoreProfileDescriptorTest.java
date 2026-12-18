package jenkins.plugins.jclouds.blobstore;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;

import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.common.StandardUsernamePasswordCredentials;
import com.cloudbees.plugins.credentials.impl.UsernamePasswordCredentialsImpl;
import hudson.model.Items;
import hudson.util.FormValidation;
import hudson.util.ListBoxModel;
import java.util.List;
import java.util.stream.Collectors;
import jenkins.plugins.jclouds.internal.CredentialsHelper;
import org.jclouds.ContextBuilder;
import org.jclouds.blobstore.BlobStoreContext;
import org.jclouds.domain.Location;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * The form of {@link BlobStoreProfile}, checked against jclouds' in-memory "transient" blobstore.
 */
@WithJenkins
class BlobStoreProfileDescriptorTest {

    private BlobStoreProfile.DescriptorImpl d;
    private String credId;

    @BeforeEach
    void setUp(JenkinsRule j) throws Exception {
        d = j.jenkins.getDescriptorByType(BlobStoreProfile.DescriptorImpl.class);
        credId = CredentialsHelper.storeCredentials(
                new UsernamePasswordCredentialsImpl(CredentialsScope.SYSTEM, null, "blob", "identity", "secret"));
    }

    @Test
    void testRequiredFields() {
        assertThat(d.doCheckProfileName("").kind, equalTo(FormValidation.Kind.ERROR));
        assertThat(d.doCheckProfileName("p").kind, equalTo(FormValidation.Kind.OK));
        assertThat(d.doCheckProviderName("").kind, equalTo(FormValidation.Kind.ERROR));
        assertThat(d.doCheckProviderName("transient").kind, equalTo(FormValidation.Kind.OK));
        assertThat(d.doCheckCredentialsId("").kind, equalTo(FormValidation.Kind.ERROR));
        assertThat(d.doCheckCredentialsId(credId).kind, equalTo(FormValidation.Kind.OK));
        assertThat(d.doCheckEndPointUrl("").kind, equalTo(FormValidation.Kind.OK));
    }

    @Test
    void testProvidersAndCredentialsAreOffered() {
        assertThat(values(d.doFillProviderNameItems(null)), hasItem("transient"));
        assertThat(d.defaultProviderName(), equalTo(d.getAllProviders().first()));
        assertThat(values(d.doFillCredentialsIdItems(null, "")), hasItem(credId));
    }

    @Test
    void testConnection() throws Exception {
        assertThat(d.doTestConnection("transient", credId, "", false).kind, equalTo(FormValidation.Kind.OK));

        final FormValidation noCred = d.doTestConnection("transient", " ", "", false);
        assertThat(noCred.kind, equalTo(FormValidation.Kind.ERROR));
        assertThat(noCred.getMessage(), containsString("credentials not specified"));

        final FormValidation unknownCred = d.doTestConnection("transient", "nosuchcredentials", "", false);
        assertThat(unknownCred.kind, equalTo(FormValidation.Kind.ERROR));
        assertThat(unknownCred.getMessage(), containsString("Cannot connect"));
    }

    @Test
    void testLocationsAreOffered() {
        assertThat(values(d.doFillLocationIdItems("transient", "", "")), equalTo(List.of("")));

        final List<String> offered = values(d.doFillLocationIdItems("transient", credId, ""));
        assertThat(offered.get(0), equalTo(""));
        assertThat(offered.subList(1, offered.size()), equalTo(locationIds()));

        // Errors are logged, only the empty choice remains.
        assertThat(values(d.doFillLocationIdItems("transient", "nosuchcredentials", "")), equalTo(List.of("")));
    }

    @Test
    void testLocationValidation() {
        final String id = locationIds().get(0);
        assertThat(d.doValidateLocationId("transient", credId, "", id).kind, equalTo(FormValidation.Kind.OK));
        assertThat(d.doValidateLocationId("transient", credId, "", "").kind, equalTo(FormValidation.Kind.OK));

        final FormValidation partial = d.doValidateLocationId("transient", credId, "", id.substring(1));
        assertThat(partial.kind, equalTo(FormValidation.Kind.WARNING));
        assertThat(partial.getMessage(), containsString("Did you mean: " + id));

        assertThat(
                d.doValidateLocationId("transient", credId, "", "nosuchlocation").kind,
                equalTo(FormValidation.Kind.ERROR));
        assertThat(d.doValidateLocationId("transient", "", "", id).kind, equalTo(FormValidation.Kind.ERROR));
        assertThat(d.doValidateLocationId("", credId, "", id).kind, equalTo(FormValidation.Kind.ERROR));

        final FormValidation unknownCred = d.doValidateLocationId("transient", "nosuchcredentials", "", id);
        assertThat(unknownCred.kind, equalTo(FormValidation.Kind.ERROR));
        assertThat(unknownCred.getMessage(), containsString("Unable to check the location id"));
    }

    @Test
    void testOldIdentityAndCredentialAreMigratedToCredentials() {
        final String xml = "<jenkins.plugins.jclouds.blobstore.BlobStoreProfile>"
                + "<profileName>old</profileName><providerName>transient</providerName>"
                + "<identity>olduser</identity><credential>oldsecret</credential>"
                + "</jenkins.plugins.jclouds.blobstore.BlobStoreProfile>";

        final BlobStoreProfile p = (BlobStoreProfile) Items.XSTREAM2.fromXML(xml);

        assertThat(p.getCredentialsId(), notNullValue());
        assertThat(p.getCredentialsId(), not(equalTo(credId)));
        final StandardUsernamePasswordCredentials c =
                (StandardUsernamePasswordCredentials) CredentialsHelper.getCredentialsById(p.getCredentialsId());
        assertThat(c.getUsername(), equalTo("olduser"));
        assertThat(c.getPassword().getPlainText(), equalTo("oldsecret"));
        assertThat(c.getDescription(), equalTo("JClouds BlobStore old - auto-migrated"));
    }

    @Test
    void testProfileWithCredentialsIsNotMigrated() {
        final String xml = "<jenkins.plugins.jclouds.blobstore.BlobStoreProfile>"
                + "<profileName>new</profileName><providerName>transient</providerName>"
                + "<credentialsId>" + credId + "</credentialsId>"
                + "</jenkins.plugins.jclouds.blobstore.BlobStoreProfile>";

        final BlobStoreProfile p = (BlobStoreProfile) Items.XSTREAM2.fromXML(xml);

        assertThat(p.getCredentialsId(), equalTo(credId));
    }

    /** The locations of the transient blobstore, sorted like the form does. */
    private static List<String> locationIds() {
        try (BlobStoreContext ctx = ContextBuilder.newBuilder("transient").buildView(BlobStoreContext.class)) {
            return ctx.getBlobStore().listAssignableLocations().stream()
                    .map(Location::getId)
                    .sorted()
                    .collect(Collectors.toList());
        }
    }

    private static List<String> values(ListBoxModel m) {
        return m.stream().map(o -> o.value).collect(Collectors.toList());
    }
}
