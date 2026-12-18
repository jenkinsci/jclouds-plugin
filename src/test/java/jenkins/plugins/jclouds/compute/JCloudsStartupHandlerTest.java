package jenkins.plugins.jclouds.compute;

import static jenkins.plugins.jclouds.compute.StubAgents.CLOUD;
import static jenkins.plugins.jclouds.compute.StubAgents.TEMPLATE;
import static jenkins.plugins.jclouds.compute.StubAgents.createCloud;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;

import com.google.common.collect.ImmutableMultimap;
import hudson.ExtensionList;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import jenkins.plugins.jclouds.compute.internal.TerminateNodes;
import org.jclouds.compute.domain.NodeMetadata;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.JenkinsSessionExtension;

/**
 * At startup, {@link JCloudsStartupHandler} completes terminating supplemental instances, which was interrupted
 * by a hard restart of Jenkins.
 */
class JCloudsStartupHandlerTest {

    /** The name {@link TerminateNodes} uses for its files, without the extension. */
    private static final String NAME = "jenkins.plugins.jclouds.compute.internal.TerminateNodes@test";

    @RegisterExtension
    private final JenkinsSessionExtension sessions = new JenkinsSessionExtension();

    private final List<String> ids = new ArrayList<>();

    @Test
    void testInterruptedTerminationIsCompletedAtStartup() throws Throwable {
        sessions.then(j -> {
            final JCloudsCloud c = createCloud(j, 30, 0);
            j.jenkins.save();
            for (NodeMetadata md : c.getCompute().createNodesInGroup(c.prependGroupPrefix(TEMPLATE), 3)) {
                ids.add(md.getId());
            }
            // Like a TerminateNodes, which was interrupted before it could suspend and destroy.
            new TerminateNodes.Persistent(
                    NAME, ImmutableMultimap.of(CLOUD, ids.get(0)), ImmutableMultimap.of(CLOUD, ids.get(1)));
            assertThat(staleFiles(j), not(empty()));
        });
        sessions.then(j -> {
            assertThat(status(j, ids.get(0)), equalTo(NodeMetadata.Status.SUSPENDED));
            assertThat(status(j, ids.get(1)), not(equalTo(NodeMetadata.Status.RUNNING)));
            assertThat(status(j, ids.get(1)), not(equalTo(NodeMetadata.Status.SUSPENDED)));
            assertThat(status(j, ids.get(2)), equalTo(NodeMetadata.Status.RUNNING));
            assertThat(staleFiles(j), empty());
        });
    }

    @Test
    void testFileForAnUnknownCloudIsRemoved() throws Throwable {
        sessions.then(j -> {
            final JCloudsCloud c = createCloud(j, 30, 0);
            j.jenkins.save();
            ids.add(c.getCompute()
                    .createNodesInGroup(c.prependGroupPrefix(TEMPLATE), 1)
                    .iterator()
                    .next()
                    .getId());
            new TerminateNodes.Persistent(
                    NAME, ImmutableMultimap.of(), ImmutableMultimap.of("nosuchcloud", ids.get(0)));
        });
        sessions.then(j -> {
            assertThat(staleFiles(j), empty());
            assertThat(status(j, ids.get(0)), equalTo(NodeMetadata.Status.RUNNING));
        });
    }

    @Test
    void testUnreadableFileIsRemoved() throws Throwable {
        sessions.then(j -> {
            Files.writeString(
                    j.jenkins.getRootDir().toPath().resolve(NAME + ".xml"), "not xml", StandardCharsets.UTF_8);
        });
        sessions.then(j -> {
            assertThat(staleFiles(j), empty());
        });
    }

    @Test
    void testFilesAreOnlyHandledAtStartup() throws Throwable {
        sessions.then(j -> {
            final JCloudsCloud c = createCloud(j, 30, 0);
            ids.add(c.getCompute()
                    .createNodesInGroup(c.prependGroupPrefix(TEMPLATE), 1)
                    .iterator()
                    .next()
                    .getId());
            // Written by a TerminateNodes, which is still running.
            new TerminateNodes.Persistent(NAME, ImmutableMultimap.of(), ImmutableMultimap.of(CLOUD, ids.get(0)));

            // Items are loaded again, e.g. by "Reload Configuration from Disk".
            ExtensionList.lookupSingleton(JCloudsStartupHandler.class).onLoaded();

            assertThat(staleFiles(j), not(empty()));
            assertThat(status(j, ids.get(0)), equalTo(NodeMetadata.Status.RUNNING));
        });
    }

    private static NodeMetadata.Status status(JenkinsRule j, String id) {
        final NodeMetadata md = JCloudsCloud.getByName(CLOUD).getCompute().getNodeMetadata(id);
        return null == md ? null : md.getStatus();
    }

    private static List<File> staleFiles(JenkinsRule j) throws IOException {
        final List<File> ret = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(
                j.jenkins.getRootDir().toPath(), "jenkins.plugins.jclouds.compute.internal.TerminateNodes@*.xml")) {
            for (Path p : ds) {
                ret.add(p.toFile());
            }
        }
        return ret;
    }
}
