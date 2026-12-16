package jenkins.plugins.jclouds.blobstore;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.nullValue;

import hudson.FilePath;
import hudson.Launcher;
import hudson.model.AbstractBuild;
import hudson.model.BuildListener;
import hudson.model.FreeStyleProject;
import hudson.model.Item;
import hudson.model.ParametersDefinitionProperty;
import hudson.model.StringParameterDefinition;
import hudson.model.User;
import hudson.security.ACL;
import hudson.security.ACLContext;
import hudson.util.FormValidation;
import java.io.IOException;
import java.util.Collections;
import jenkins.model.Jenkins;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.TestBuilder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * The content type of published files can be overridden per entry.
 */
@WithJenkins
class BlobStorePublisherContentTypeTest {

    @Test
    void testOverriddenContentTypeIsPassedToUpload(JenkinsRule j) throws Exception {
        final RecordingBlobStoreProfile profile = RecordingBlobStoreProfile.install();
        final FreeStyleProject p = createProject(j, "a.txt", "b.png");
        p.addProperty(new ParametersDefinitionProperty(new StringParameterDefinition("CHARSET", "utf-8")));
        p.getPublishersList().add(publisher("**/*.*", " text/html; charset=${CHARSET} "));

        j.buildAndAssertSuccess(p);
        assertThat(profile.contentTypes.get("c:dst/a.txt"), equalTo("text/html; charset=utf-8"));
        assertThat(profile.contentTypes.get("c:dst/b.png"), equalTo("text/html; charset=utf-8"));
    }

    @Test
    void testWithoutOverrideContentTypeIsDetected(JenkinsRule j) throws Exception {
        final RecordingBlobStoreProfile profile = RecordingBlobStoreProfile.install();
        final FreeStyleProject p = createProject(j, "a.txt");
        p.getPublishersList().add(publisher("**/*.txt", null));

        j.buildAndAssertSuccess(p);
        assertThat(profile.contentTypes.get("c:dst/a.txt"), equalTo("(detect)"));
    }

    @Test
    void testConfigRoundtrip(JenkinsRule j) throws Exception {
        RecordingBlobStoreProfile.install();
        final FreeStyleProject p = j.createFreeStyleProject();
        p.getPublishersList().add(publisher("**/*.txt", "text/plain; charset=utf-8"));
        j.configRoundtrip(p);
        final BlobStoreEntry e =
                p.getPublishersList().get(BlobStorePublisher.class).getEntries().get(0);
        assertThat(e.getContentType(), equalTo("text/plain; charset=utf-8"));
    }

    @Test
    void testEmptyContentTypeIsStoredAsNull() {
        final BlobStoreEntry e = new BlobStoreEntry("c", "dst", "**", false, false, false);
        e.setContentType("  ");
        assertThat(e.getContentType(), nullValue());
    }

    @Test
    void testFormValidation(JenkinsRule j) {
        final BlobStoreEntry.DescriptorImpl d = j.jenkins.getDescriptorByType(BlobStoreEntry.DescriptorImpl.class);
        assertThat(d.doCheckContentType(null, "").kind, equalTo(FormValidation.Kind.OK));
        assertThat(d.doCheckContentType(null, "text/plain").kind, equalTo(FormValidation.Kind.OK));
        assertThat(d.doCheckContentType(null, "text/html; charset=utf-8").kind, equalTo(FormValidation.Kind.OK));
        assertThat(d.doCheckContentType(null, "application/vnd.api+json").kind, equalTo(FormValidation.Kind.OK));
        assertThat(d.doCheckContentType(null, "${TYPE}").kind, equalTo(FormValidation.Kind.OK));
        assertThat(d.doCheckContentType(null, "text").kind, equalTo(FormValidation.Kind.WARNING));
        assertThat(d.doCheckContentType(null, "text/plain charset").kind, equalTo(FormValidation.Kind.WARNING));
    }

    @Test
    void testFormValidationRequiresConfigurePermission(JenkinsRule j) throws Exception {
        final FreeStyleProject p = j.createFreeStyleProject();
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ, Item.READ)
                .everywhere()
                .to("reader")
                .grant(Jenkins.READ, Item.READ, Item.CONFIGURE)
                .everywhere()
                .to("configurer"));
        final BlobStoreEntry.DescriptorImpl d = j.jenkins.getDescriptorByType(BlobStoreEntry.DescriptorImpl.class);
        try (ACLContext ignored = ACL.as2(User.getById("reader", true).impersonate2())) {
            assertThat(d.doCheckContentType(p, "text").kind, equalTo(FormValidation.Kind.OK));
            assertThat(d.doCheckRemovePrefix(p, "target", false).kind, equalTo(FormValidation.Kind.OK));
            assertThat(d.doCheckContentType(null, "text").kind, equalTo(FormValidation.Kind.OK));
        }
        try (ACLContext ignored = ACL.as2(User.getById("configurer", true).impersonate2())) {
            assertThat(d.doCheckContentType(p, "text").kind, equalTo(FormValidation.Kind.WARNING));
            assertThat(d.doCheckRemovePrefix(p, "target", false).kind, equalTo(FormValidation.Kind.WARNING));
            // Outside of a job, Overall/Administer is required.
            assertThat(d.doCheckContentType(null, "text").kind, equalTo(FormValidation.Kind.OK));
        }
    }

    private static BlobStorePublisher publisher(String source, String contentType) {
        final BlobStoreEntry e = new BlobStoreEntry("c", "dst", source, false, false, false);
        e.setContentType(contentType);
        return new BlobStorePublisher(RecordingBlobStoreProfile.NAME, Collections.singletonList(e));
    }

    private static FreeStyleProject createProject(JenkinsRule j, String... files) throws Exception {
        final FreeStyleProject p = j.createFreeStyleProject();
        p.getBuildersList().add(new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                    throws IOException, InterruptedException {
                final FilePath ws = build.getWorkspace();
                for (String f : files) {
                    ws.child(f).write("content of " + f, "UTF-8");
                }
                return true;
            }
        });
        return p;
    }
}
