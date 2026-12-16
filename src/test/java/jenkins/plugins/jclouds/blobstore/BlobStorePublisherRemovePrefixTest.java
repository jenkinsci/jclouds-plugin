package jenkins.plugins.jclouds.blobstore;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.nullValue;

import hudson.FilePath;
import hudson.Launcher;
import hudson.model.AbstractBuild;
import hudson.model.BuildListener;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.ParametersDefinitionProperty;
import hudson.model.Result;
import hudson.model.StringParameterDefinition;
import hudson.util.FormValidation;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestBuilder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * End-to-end tests for "Remove prefix" (JENKINS-45367). The blobstore profile records the
 * uploads instead of contacting a blobstore.
 */
@WithJenkins
class BlobStorePublisherRemovePrefixTest {

    private static final String PROFILE = "recording";

    @Test
    void testPrefixIsRemoved(JenkinsRule j) throws Exception {
        final RecordingProfile profile = setUpProfile();
        final FreeStyleProject p =
                createProject(j, "target/deployment/images/a.png", "target/deployment/images/sub/b.png");
        p.addProperty(new ParametersDefinitionProperty(new StringParameterDefinition("SUBDIR", "deployment")));
        p.getPublishersList().add(publisher("c", "dst", "target/deployment/images/**", "target/${SUBDIR}"));

        j.buildAndAssertSuccess(p);
        assertThat(profile.uploads, containsInAnyOrder("c:dst/images/a.png", "c:dst/images/sub/b.png"));
    }

    @Test
    void testWithoutPrefixKeepsFullHierarchy(JenkinsRule j) throws Exception {
        final RecordingProfile profile = setUpProfile();
        final FreeStyleProject p = createProject(j, "target/deployment/images/a.png");
        p.getPublishersList().add(publisher("c", "dst", "target/**", null));

        j.buildAndAssertSuccess(p);
        assertThat(profile.uploads, containsInAnyOrder("c:dst/target/deployment/images/a.png"));
    }

    @Test
    void testFileOutsidePrefixFailsBuild(JenkinsRule j) throws Exception {
        final RecordingProfile profile = setUpProfile();
        final FreeStyleProject p = createProject(j, "target/deployment/a.png", "other/b.png");
        p.getPublishersList().add(publisher("c", "dst", "**/*.png", "target/deployment"));

        final FreeStyleBuild b = j.buildAndAssertStatus(Result.FAILURE, p);
        j.assertLogContains(
                "Path of \"other/b.png\" does not start with the prefix \"target/deployment\" to remove", b);
        // Files that match the prefix are still published.
        assertThat(profile.uploads, containsInAnyOrder("c:dst/a.png"));
    }

    @Test
    void testPrefixWithoutKeepHierarchyIsIgnored(JenkinsRule j) throws Exception {
        final RecordingProfile profile = setUpProfile();
        final FreeStyleProject p = createProject(j, "other/b.png");
        final BlobStoreEntry e = new BlobStoreEntry("c", "dst", "**/*.png", false, false, false);
        e.setRemovePrefix("target/deployment");
        p.getPublishersList().add(new BlobStorePublisher(PROFILE, Collections.singletonList(e)));

        final FreeStyleBuild b = j.buildAndAssertSuccess(p);
        j.assertLogContains("Ignoring prefix to remove, because \"Keep hierarchy\" is not enabled", b);
        assertThat(profile.uploads, containsInAnyOrder("c:dst/b.png"));
    }

    @Test
    void testConfigRoundtrip(JenkinsRule j) throws Exception {
        setUpProfile();
        final FreeStyleProject p = j.createFreeStyleProject();
        p.getPublishersList().add(publisher("c", "dst", "**/*.png", "target/deployment"));
        j.configRoundtrip(p);
        final BlobStoreEntry e =
                p.getPublishersList().get(BlobStorePublisher.class).getEntries().get(0);
        assertThat(e.getRemovePrefix(), equalTo("target/deployment"));
        assertThat(e.keepHierarchy, equalTo(true));
    }

    @Test
    void testEmptyPrefixIsStoredAsNull() {
        final BlobStoreEntry e = new BlobStoreEntry("c", "dst", "**", true, false, false);
        e.setRemovePrefix("   ");
        assertThat(e.getRemovePrefix(), nullValue());
    }

    @Test
    void testFormValidation(JenkinsRule j) {
        final BlobStoreEntry.DescriptorImpl d = j.jenkins.getDescriptorByType(BlobStoreEntry.DescriptorImpl.class);
        assertThat(d.doCheckRemovePrefix("target", true).kind, equalTo(FormValidation.Kind.OK));
        assertThat(d.doCheckRemovePrefix("", false).kind, equalTo(FormValidation.Kind.OK));
        assertThat(d.doCheckRemovePrefix("target", false).kind, equalTo(FormValidation.Kind.WARNING));
    }

    private static RecordingProfile setUpProfile() {
        final RecordingProfile profile = new RecordingProfile();
        BlobStorePublisher.DESCRIPTOR.setProfiles(Collections.singletonList(profile));
        return profile;
    }

    private static BlobStorePublisher publisher(String container, String path, String source, String prefix) {
        final BlobStoreEntry e = new BlobStoreEntry(container, path, source, true, false, false);
        e.setRemovePrefix(prefix);
        return new BlobStorePublisher(PROFILE, Collections.singletonList(e));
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

    /** Records uploads as "container:path/filename" instead of contacting a blobstore. */
    private static final class RecordingProfile extends BlobStoreProfile {
        final List<String> uploads = new CopyOnWriteArrayList<>();

        RecordingProfile() {
            super(PROFILE, "transient", null, null, null, false);
        }

        @Override
        public void upload(String container, String path, FilePath filePath) {
            uploads.add(container + ":" + (path.isEmpty() ? "" : path + "/") + filePath.getName());
        }
    }
}
