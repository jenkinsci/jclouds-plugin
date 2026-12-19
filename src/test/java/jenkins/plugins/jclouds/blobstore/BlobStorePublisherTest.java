package jenkins.plugins.jclouds.blobstore;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.emptyOrNullString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.sameInstance;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.FilePath;
import hudson.Launcher;
import hudson.model.AbstractBuild;
import hudson.model.BuildListener;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.ParametersDefinitionProperty;
import hudson.model.Result;
import hudson.model.StringParameterDefinition;
import hudson.util.ListBoxModel;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import org.jclouds.rest.AuthorizationException;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.FailureBuilder;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestBuilder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Publishing files with {@link BlobStorePublisher}.
 */
@WithJenkins
class BlobStorePublisherTest {

    private static final String PROFILE = RecordingBlobStoreProfile.NAME;

    @Test
    void testFilesAreUploadedWithExpandedNames(JenkinsRule j) throws Exception {
        final RecordingBlobStoreProfile profile = RecordingBlobStoreProfile.install();
        final FreeStyleProject p = createProject(j, "out/a.txt", "out/b.txt", "other/c.txt");
        p.addProperty(new ParametersDefinitionProperty(
                new StringParameterDefinition("DIR", "out"), new StringParameterDefinition("BUCKET", "bucket")));
        p.getPublishersList().add(publisher(PROFILE, entry("${BUCKET}", "dst", "${DIR}/*.txt", false, false)));

        final FreeStyleBuild b = j.buildAndAssertSuccess(p);

        assertThat(profile.uploads, containsInAnyOrder("bucket:dst/a.txt", "bucket:dst/b.txt"));
        j.assertLogContains("BlobStorePublisher: using BlobStore profile: " + PROFILE, b);
        j.assertLogContains("Publishing \"a.txt\" to container \"bucket\", path \"dst\"", b);
    }

    @Test
    void testFirstProfileIsTheDefault(JenkinsRule j) throws Exception {
        final RecordingBlobStoreProfile profile = RecordingBlobStoreProfile.install();
        final BlobStorePublisher publisher = publisher(null, entry("c", "", "a.txt", false, false));
        assertThat(publisher.getName(), equalTo(PROFILE));
        assertThat(publisher.getProfile(), sameInstance(profile));

        // A publisher without a name, e.g. from an old configuration, also uses the first profile.
        publisher.setName(null);
        assertThat(publisher.getProfile(), sameInstance(profile));
    }

    @Test
    void testUnknownProfileFailsTheBuild(JenkinsRule j) throws Exception {
        final RecordingBlobStoreProfile profile = RecordingBlobStoreProfile.install();
        final FreeStyleProject p = createProject(j, "a.txt");
        p.getPublishersList().add(publisher("nosuchprofile", entry("c", "", "a.txt", false, false)));

        j.assertLogContains("No BlobStore profile is configured.", j.buildAndAssertStatus(Result.FAILURE, p));
        assertThat(profile.uploads, empty());
    }

    @Test
    void testOnlyIfSuccessfulSkipsFailedBuilds(JenkinsRule j) throws Exception {
        final RecordingBlobStoreProfile profile = RecordingBlobStoreProfile.install();
        final FreeStyleProject p = createProject(j, "a.txt", "b.txt");
        p.getBuildersList().add(new FailureBuilder());
        p.getPublishersList()
                .add(publisher(
                        PROFILE,
                        entry("c", "", "a.txt", false, true),
                        // Without "only if successful", even a failed build is published.
                        entry("c", "", "b.txt", false, false)));

        final FreeStyleBuild b = j.buildAndAssertStatus(Result.FAILURE, p);

        j.assertLogContains("Skip publishing entry, because build is not successful", b);
        assertThat(profile.uploads, contains("c:b.txt"));
    }

    @Test
    void testEmptyFileSetFailsTheBuild(JenkinsRule j) throws Exception {
        final RecordingBlobStoreProfile profile = RecordingBlobStoreProfile.install();
        final FreeStyleProject p = createProject(j, "a.txt");
        p.getPublishersList().add(publisher(PROFILE, entry("c", "", "*.png", false, false)));

        final FreeStyleBuild b = j.buildAndAssertStatus(Result.FAILURE, p);

        j.assertLogContains("‘*.png’ doesn’t match anything", b);
        j.assertLogContains("Failing build", b);
        assertThat(profile.uploads, empty());
    }

    @Test
    void testEmptyFileSetCanBeAllowed(JenkinsRule j) throws Exception {
        final RecordingBlobStoreProfile profile = RecordingBlobStoreProfile.install();
        final FreeStyleProject p = createProject(j, "a.txt");
        p.getPublishersList().add(publisher(PROFILE, entry("c", "", "*.png", true, false)));

        j.assertLogContains("Ignoring empty file set for pattern: *.png", j.buildAndAssertSuccess(p));
        assertThat(profile.uploads, empty());
    }

    @Test
    void testUploadErrorFailsTheBuild(JenkinsRule j) throws Exception {
        install(new FailingProfile(new IOException("disk on fire")));
        final FreeStyleProject p = createProject(j, "a.txt");
        p.getPublishersList().add(publisher(FailingProfile.NAME, entry("c", "", "a.txt", false, false)));

        final FreeStyleBuild b = j.buildAndAssertStatus(Result.FAILURE, p);

        j.assertLogContains("Failed to publish files", b);
        j.assertLogContains("disk on fire", b);
    }

    @Test
    void testAuthorizationErrorFailsTheBuild(JenkinsRule j) throws Exception {
        install(new FailingProfile(new AuthorizationException("wrong key")));
        final FreeStyleProject p = createProject(j, "a.txt");
        p.getPublishersList().add(publisher(FailingProfile.NAME, entry("c", "", "a.txt", false, false)));

        final FreeStyleBuild b = j.buildAndAssertStatus(Result.FAILURE, p);

        j.assertLogContains("Failed to publish files due to authorization exception.", b);
    }

    @Test
    void testPublisherIsOfferedOnlyWithProfiles(JenkinsRule j) throws Exception {
        final BlobStorePublisher.DescriptorImpl d = BlobStorePublisher.DESCRIPTOR;
        d.setProfiles(Collections.emptyList());
        assertFalse(d.isApplicable(FreeStyleProject.class));

        RecordingBlobStoreProfile.install();
        assertTrue(d.isApplicable(FreeStyleProject.class));
    }

    @Test
    void testProfileNamesAreListed(JenkinsRule j) throws Exception {
        install(new RecordingBlobStoreProfile(), new FailingProfile(new IOException()));
        final FreeStyleProject p = j.createFreeStyleProject();

        final List<String> names = values(BlobStorePublisher.DESCRIPTOR.doFillProfileNameItems(p));
        assertThat(names, contains(PROFILE, FailingProfile.NAME));
        assertThat(values(BlobStorePublisher.DESCRIPTOR.doFillProfileNameItems(null)), equalTo(names));
    }

    @Test
    void testProfilesAreSavedWithTheGlobalConfiguration(JenkinsRule j) throws Exception {
        RecordingBlobStoreProfile.install();

        j.submit(j.createWebClient().goTo("configure").getFormByName("config"));

        final BlobStoreProfile[] profiles = BlobStorePublisher.DESCRIPTOR.getProfiles();
        assertThat(profiles.length, equalTo(1));
        assertThat(profiles[0].getProfileName(), equalTo(PROFILE));
        assertThat(profiles[0].getProviderName(), equalTo("transient"));
        assertThat(profiles[0].getCredentialsId(), emptyOrNullString());
    }

    /** A profile, whose uploads fail. */
    private static final class FailingProfile extends BlobStoreProfile {
        static final String NAME = "failing";

        private final transient Exception error;

        FailingProfile(Exception error) {
            super(NAME, "transient", null, null, null, false);
            this.error = error;
        }

        @Override
        public void upload(String container, String path, FilePath filePath, String contentType)
                throws IOException, InterruptedException {
            if (error instanceof IOException) {
                throw (IOException) error;
            }
            throw (RuntimeException) error;
        }
    }

    private static void install(BlobStoreProfile... profiles) {
        BlobStorePublisher.DESCRIPTOR.setProfiles(List.of(profiles));
    }

    private static BlobStoreEntry entry(
            String container, String path, String source, boolean allowEmpty, boolean onlyIfSuccessful) {
        return new BlobStoreEntry(container, path, source, false, allowEmpty, onlyIfSuccessful);
    }

    private static BlobStorePublisher publisher(String profile, BlobStoreEntry... entries) {
        return new BlobStorePublisher(profile, List.of(entries));
    }

    private static List<String> values(ListBoxModel m) {
        return m.stream().map(o -> o.value).collect(Collectors.toList());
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
