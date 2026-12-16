package jenkins.plugins.jclouds.blobstore;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;

import org.junit.jupiter.api.Test;

/**
 * Without a running Jenkins, the content type comes from the JDK's
 * table, with {@code application/octet-stream} as the last resort.
 */
class BlobStoreContentTypeFallbackTest {

    @Test
    void testContentTypeWithoutJenkins() {
        assertThat(BlobStoreProfile.contentTypeFor("text1.txt"), equalTo("text/plain"));
        assertThat(BlobStoreProfile.contentTypeFor("image.png"), equalTo("image/png"));
        assertThat(BlobStoreProfile.contentTypeFor("noextension"), equalTo("application/octet-stream"));
    }
}
