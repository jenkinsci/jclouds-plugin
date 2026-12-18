package jenkins.plugins.jclouds.blobstore;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.google.common.hash.HashCode;
import hudson.FilePath;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.UnaryOperator;
import org.jclouds.ContextBuilder;
import org.jclouds.blobstore.BlobStore;
import org.jclouds.blobstore.BlobStoreContext;
import org.jclouds.blobstore.domain.Blob;
import org.jclouds.blobstore.domain.BlobMetadata;
import org.jclouds.blobstore.domain.internal.MutableBlobMetadataImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Uploads of {@link BlobStoreProfile} to jclouds' in-memory "transient" blobstore.
 */
@WithJenkins
class BlobStoreProfileUploadTest {

    @TempDir
    Path tmp;

    private BlobStoreContext context;
    private long savedWait;
    private long savedPoll;

    @BeforeEach
    void setUp() {
        context = ContextBuilder.newBuilder("transient").buildView(BlobStoreContext.class);
        savedWait = BlobStoreProfile.md5WaitMillis;
        savedPoll = BlobStoreProfile.md5PollMillis;
        BlobStoreProfile.md5PollMillis = 10;
    }

    @AfterEach
    void tearDown() {
        BlobStoreProfile.md5WaitMillis = savedWait;
        BlobStoreProfile.md5PollMillis = savedPoll;
        context.close();
    }

    @Test
    void testFileIsUploadedIntoItsPath(JenkinsRule j) throws Exception {
        profile(null).upload("cont", "dir/sub", file("hello.txt", "hello"));

        assertThat(content("cont", "dir/sub/hello.txt"), equalTo("hello"));
        assertThat(contentType("cont", "dir/sub/hello.txt"), equalTo("text/plain"));
    }

    @Test
    void testFileIsUploadedToTheTopWithAnEmptyPath(JenkinsRule j) throws Exception {
        profile(null).upload("cont", "", file("hello.txt", "hello"));

        assertThat(content("cont", "hello.txt"), equalTo("hello"));
    }

    @Test
    void testGivenContentTypeIsStored(JenkinsRule j) throws Exception {
        profile(null).upload("cont", "dir", file("data.bin", "x"), "application/x-custom");

        assertThat(contentType("cont", "dir/data.bin"), equalTo("application/x-custom"));
    }

    @Test
    void testExistingBlobIsReplaced(JenkinsRule j) throws Exception {
        final BlobStoreProfile p = profile(null);
        p.upload("cont", "dir", file("hello.txt", "old"));
        p.upload("cont", "dir", file("hello.txt", "new content"));

        assertThat(content("cont", "dir/hello.txt"), equalTo("new content"));
    }

    @Test
    void testEmptyFileIsUploaded(JenkinsRule j) throws Exception {
        profile(null).upload("cont", "dir", file("empty.txt", ""));

        assertThat(content("cont", "dir/empty.txt"), equalTo(""));
    }

    @Test
    void testUnknownLocationStillCreatesTheContainer(JenkinsRule j) throws Exception {
        new TestProfile("nosuchlocation", null).upload("cont", "dir", file("hello.txt", "hello"));

        assertThat(content("cont", "dir/hello.txt"), equalTo("hello"));
    }

    @Test
    void testDirectoryIsRejected(JenkinsRule j) throws Exception {
        final IOException x =
                assertThrows(IOException.class, () -> profile(null).upload("cont", "dir", new FilePath(tmp.toFile())));

        assertThat(x.getMessage(), containsString("is a directory"));
        assertFalse(context.getBlobStore().containerExists("cont"));
    }

    @Test
    void testChecksumMismatchFails(JenkinsRule j) throws Exception {
        final BlobStoreProfile p = profile(md -> withMd5(md, HashCode.fromString("00000000000000000000000000000000")));

        final IOException x =
                assertThrows(IOException.class, () -> p.upload("cont", "dir", file("hello.txt", "hello")));

        assertThat(x.getMessage(), containsString("MD5 mismatch"));
    }

    @Test
    void testUploadWaitsForTheChecksum(JenkinsRule j) throws Exception {
        final AtomicInteger asked = new AtomicInteger();
        // The blob and its checksum become visible only after some time, as with eventually consistent blobstores.
        final BlobStoreProfile p = profile(md -> {
            final int n = asked.incrementAndGet();
            return 1 == n ? null : 2 == n ? withMd5(md, null) : md;
        });

        p.upload("cont", "dir", file("hello.txt", "hello"));

        assertThat(asked.get(), equalTo(3));
        assertThat(content("cont", "dir/hello.txt"), equalTo("hello"));
    }

    @Test
    @Timeout(60)
    void testWaitingForTheChecksumIsLimited(JenkinsRule j) throws Exception {
        BlobStoreProfile.md5WaitMillis = 200;
        final AtomicInteger asked = new AtomicInteger();
        final BlobStoreProfile p = profile(md -> {
            asked.incrementAndGet();
            return withMd5(md, null);
        });

        final IOException x =
                assertThrows(IOException.class, () -> p.upload("cont", "dir", file("hello.txt", "hello")));

        assertThat(x.getMessage(), containsString("Timed out waiting for the MD5 checksum"));
        assertThat(asked.get(), greaterThanOrEqualTo(2));
    }

    @Test
    void testUploadedFileIsClosed(JenkinsRule j) throws Exception {
        final Path fds = Path.of("/proc/self/fd");
        assumeTrue(Files.isDirectory(fds), "needs /proc/self/fd");
        final FilePath f = file("hello.txt", "hello");

        profile(null).upload("cont", "dir", f);

        assertThat(openCount(fds, tmp.resolve("hello.txt").toRealPath()), equalTo(0));
    }

    @Test
    void testUploadedFileIsClosedWhenTheUploadFails(JenkinsRule j) throws Exception {
        final Path fds = Path.of("/proc/self/fd");
        assumeTrue(Files.isDirectory(fds), "needs /proc/self/fd");
        final FilePath f = file("hello.txt", "hello");
        final TestProfile p = new TestProfile(null, md -> md);
        p.failPut = true;

        final IllegalStateException x = assertThrows(IllegalStateException.class, () -> p.upload("cont", "dir", f));

        assertThat(x.getMessage(), equalTo("upload failed"));
        assertThat(openCount(fds, tmp.resolve("hello.txt").toRealPath()), equalTo(0));
    }

    /** How often this process has the file open. */
    private static int openCount(Path fds, Path file) throws IOException {
        int ret = 0;
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(fds)) {
            for (Path fd : ds) {
                try {
                    if (file.equals(Files.readSymbolicLink(fd))) {
                        ret++;
                    }
                } catch (IOException | UnsupportedOperationException x) {
                    // closed meanwhile, or not a link
                }
            }
        }
        return ret;
    }

    private FilePath file(String name, String content) throws IOException {
        final Path f = tmp.resolve(name);
        Files.writeString(f, content, StandardCharsets.UTF_8);
        return new FilePath(f.toFile());
    }

    private String content(String container, String name) throws IOException {
        final Blob b = context.getBlobStore().getBlob(container, name);
        assertTrue(null != b, "no blob " + name + " in " + container);
        try (InputStream in = b.getPayload().openStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private String contentType(String container, String name) {
        return context.getBlobStore()
                .blobMetadata(container, name)
                .getContentMetadata()
                .getContentType();
    }

    private static BlobMetadata withMd5(BlobMetadata md, HashCode md5) {
        if (null == md) {
            return null;
        }
        final MutableBlobMetadataImpl ret = new MutableBlobMetadataImpl(md);
        ret.getContentMetadata().setContentMD5(md5);
        return ret;
    }

    /**
     * A profile using the shared in-memory blobstore.
     *
     * @param metadata If not {@code null}, changes the blob metadata the blobstore reports.
     */
    private BlobStoreProfile profile(UnaryOperator<BlobMetadata> metadata) {
        return new TestProfile(null, metadata);
    }

    private final class TestProfile extends BlobStoreProfile {
        private final transient UnaryOperator<BlobMetadata> metadata;

        /** Lets storing a blob fail without reading its content, like a connection that breaks. */
        transient boolean failPut;

        TestProfile(String locationId, UnaryOperator<BlobMetadata> metadata) {
            super("test", "transient", null, null, locationId, false);
            this.metadata = metadata;
        }

        /** The shared context, which is not closed by the upload, so its blobs stay visible. */
        @Override
        BlobStoreContext openContext() {
            final BlobStore store = null == metadata ? context.getBlobStore() : intercepted(context.getBlobStore());
            return (BlobStoreContext) Proxy.newProxyInstance(
                    getClass().getClassLoader(), new Class<?>[] {BlobStoreContext.class}, (proxy, m, args) -> {
                        switch (m.getName()) {
                            case "close":
                                return null;
                            case "getBlobStore":
                                return store;
                            default:
                                return invoke(context, m, args);
                        }
                    });
        }

        private BlobStore intercepted(BlobStore real) {
            return (BlobStore) Proxy.newProxyInstance(
                    getClass().getClassLoader(), new Class<?>[] {BlobStore.class}, (proxy, m, args) -> {
                        if (failPut && "putBlob".equals(m.getName())) {
                            throw new IllegalStateException("upload failed");
                        }
                        final Object ret = invoke(real, m, args);
                        return "blobMetadata".equals(m.getName()) ? metadata.apply((BlobMetadata) ret) : ret;
                    });
        }
    }

    private static Object invoke(Object target, java.lang.reflect.Method m, Object[] args) throws Throwable {
        try {
            return m.invoke(target, args);
        } catch (InvocationTargetException x) {
            throw x.getCause();
        }
    }
}
