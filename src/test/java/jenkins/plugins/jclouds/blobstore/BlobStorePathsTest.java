package jenkins.plugins.jclouds.blobstore;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import hudson.FilePath;
import hudson.remoting.VirtualChannel;
import java.io.File;
import java.util.Collections;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests for the destination path calculation in {@link BlobStorePaths}, including the
 * "Remove prefix" option (JENKINS-45367).
 */
class BlobStorePathsTest {

    private static final Map<String, String> ENV = Collections.singletonMap("SUBDIR", "deployment");

    @TempDir
    File tmp;

    private String ws;

    @BeforeEach
    void setUp() {
        ws = new FilePath(tmp).getRemote();
    }

    private FilePath file(String relative) {
        return new FilePath(new File(tmp, relative));
    }

    private String dest(String path, boolean keepHierarchy, String prefix, String relative) {
        return BlobStorePaths.getDestinationPath(
                path, keepHierarchy, BlobStorePaths.normalizePrefix(prefix), ws, file(relative), ENV);
    }

    @Test
    void testWindowsAgentPaths() {
        final String winWs = "C:\\ws";
        final FilePath f = new FilePath((VirtualChannel) null, "C:\\ws\\target\\deployment\\images\\a.png");
        assertThat(
                BlobStorePaths.getDestinationPath("dst", true, null, winWs, f, ENV),
                equalTo("dst/target/deployment/images"));
        assertThat(
                BlobStorePaths.getDestinationPath(
                        "dst", true, BlobStorePaths.normalizePrefix("target/deployment"), winWs, f, ENV),
                equalTo("dst/images"));
        assertThat(
                BlobStorePaths.getDestinationPath(
                        "dst", true, BlobStorePaths.normalizePrefix("target\\deployment"), winWs, f, ENV),
                equalTo("dst/images"));
    }

    @Test
    void testNormalizePrefix() {
        assertThat(BlobStorePaths.normalizePrefix(null), nullValue());
        assertThat(BlobStorePaths.normalizePrefix(""), nullValue());
        assertThat(BlobStorePaths.normalizePrefix("  "), nullValue());
        assertThat(BlobStorePaths.normalizePrefix("/"), nullValue());
        assertThat(BlobStorePaths.normalizePrefix("./"), nullValue());
        assertThat(BlobStorePaths.normalizePrefix("target/deployment"), equalTo("target/deployment"));
        assertThat(BlobStorePaths.normalizePrefix(" ./target//deployment/ "), equalTo("target/deployment"));
        assertThat(BlobStorePaths.normalizePrefix("/target/deployment/"), equalTo("target/deployment"));
        assertThat(BlobStorePaths.normalizePrefix(".\\target\\deployment\\"), equalTo("target/deployment"));
    }

    @Test
    void testWithoutPrefixUnchanged() {
        assertThat(dest("", true, null, "target/deployment/images/a.png"), equalTo("target/deployment/images"));
        assertThat(dest("dst", true, null, "target/deployment/images/a.png"), equalTo("dst/target/deployment/images"));
        assertThat(dest("dst", false, null, "target/deployment/images/a.png"), equalTo("dst"));
        assertThat(dest("", true, null, "a.png"), equalTo(""));
    }

    @Test
    void testPrefixRemoved() {
        assertThat(dest("", true, "target/deployment", "target/deployment/images/a.png"), equalTo("images"));
        assertThat(dest("dst", true, "target/deployment", "target/deployment/images/a.png"), equalTo("dst/images"));
        assertThat(
                dest("dst/", true, "./target/deployment/", "target/deployment/images/sub/a.png"),
                equalTo("dst/images/sub"));
    }

    @Test
    void testPrefixEqualToDirectory() {
        assertThat(dest("dst", true, "target/deployment", "target/deployment/a.png"), equalTo("dst"));
        assertThat(dest("", true, "target/deployment", "target/deployment/a.png"), equalTo(""));
    }

    @Test
    void testPrefixWithEnvironmentVariableIsExpandedByCaller() {
        // The publisher expands variables before normalizing; emulate that here.
        String prefix = hudson.Util.replaceMacro("target/${SUBDIR}", ENV);
        assertThat(dest("dst", true, prefix, "target/deployment/images/a.png"), equalTo("dst/images"));
    }

    @Test
    void testPrefixOnlyMatchesWholeDirectories() {
        IllegalArgumentException e = assertThrows(
                IllegalArgumentException.class, () -> dest("dst", true, "target/deploy", "target/deployment/a.png"));
        assertThat(
                e.getMessage(),
                equalTo("Path of \"target/deployment/a.png\" does not start with the prefix \"target/deploy\" to"
                        + " remove"));
    }

    @Test
    void testFileOutsidePrefixIsRejected() {
        IllegalArgumentException e = assertThrows(
                IllegalArgumentException.class, () -> dest("dst", true, "target/deployment", "other/a.png"));
        assertThat(
                e.getMessage(),
                equalTo("Path of \"other/a.png\" does not start with the prefix \"target/deployment\" to remove"));

        e = assertThrows(IllegalArgumentException.class, () -> dest("dst", true, "target", "a.png"));
        assertThat(e.getMessage(), equalTo("Path of \"a.png\" does not start with the prefix \"target\" to remove"));
    }

    @Test
    void testPrefixIgnoredWithoutKeepHierarchy() {
        assertThat(dest("dst", false, "target/deployment", "other/a.png"), equalTo("dst"));
    }
}
