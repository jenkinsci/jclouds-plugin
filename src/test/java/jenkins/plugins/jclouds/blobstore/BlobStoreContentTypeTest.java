package jenkins.plugins.jclouds.blobstore;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import org.jclouds.ContextBuilder;
import org.jclouds.blobstore.BlobStoreContext;
import org.jclouds.blobstore.domain.Blob;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Published files must get a content type derived from their name instead of the
 * blobstore default "application/unknown".
 */
@WithJenkins
class BlobStoreContentTypeTest {

    @Test
    void testContentTypeFromServletContainer(JenkinsRule j) {
        assertThat(BlobStoreProfile.contentTypeFor("text1.txt"), equalTo("text/plain"));
        assertThat(BlobStoreProfile.contentTypeFor("index.html"), equalTo("text/html"));
        assertThat(BlobStoreProfile.contentTypeFor("image.png"), equalTo("image/png"));
        assertThat(BlobStoreProfile.contentTypeFor("data.json"), equalTo("application/json"));
        assertThat(BlobStoreProfile.contentTypeFor("archive.zip"), equalTo("application/zip"));
    }

    @Test
    void testFallbackForUnknownNames(JenkinsRule j) {
        assertThat(BlobStoreProfile.contentTypeFor("noextension"), equalTo("application/octet-stream"));
        assertThat(BlobStoreProfile.contentTypeFor("file.unknown-ext"), equalTo("application/octet-stream"));
    }

    @Test
    void testBlobGetsContentType(JenkinsRule j) {
        try (BlobStoreContext ctx = ContextBuilder.newBuilder("transient").buildView(BlobStoreContext.class)) {
            final byte[] data = "Text1\n".getBytes(StandardCharsets.UTF_8);
            Blob blob = BlobStoreProfile.buildBlob(
                    ctx.getBlobStore(), "blubb/baz/text/text1.txt", new ByteArrayInputStream(data), data.length, null);
            assertThat(blob.getMetadata().getName(), equalTo("blubb/baz/text/text1.txt"));
            assertThat(blob.getMetadata().getContentMetadata().getContentType(), equalTo("text/plain"));
            assertThat(blob.getMetadata().getContentMetadata().getContentLength(), equalTo((long) data.length));

            blob = BlobStoreProfile.buildBlob(
                    ctx.getBlobStore(), "blubb/binary.unknown-ext", new ByteArrayInputStream(data), data.length, null);
            assertThat(blob.getMetadata().getContentMetadata().getContentType(), equalTo("application/octet-stream"));

            // An explicit content type overrides the detection.
            blob = BlobStoreProfile.buildBlob(
                    ctx.getBlobStore(), "blubb/page.txt", new ByteArrayInputStream(data), data.length, "text/html");
            assertThat(blob.getMetadata().getContentMetadata().getContentType(), equalTo("text/html"));
        }
    }
}
