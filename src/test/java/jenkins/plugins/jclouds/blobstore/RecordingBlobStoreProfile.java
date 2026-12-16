package jenkins.plugins.jclouds.blobstore;

import hudson.FilePath;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A blobstore profile for tests, which records uploads instead of contacting a blobstore.
 */
final class RecordingBlobStoreProfile extends BlobStoreProfile {

    static final String NAME = "recording";

    /** Uploads as "container:path/filename". */
    final List<String> uploads = new CopyOnWriteArrayList<>();

    /** Content type passed for each upload, keyed like {@link #uploads}; "(detect)" for {@code null}. */
    final Map<String, String> contentTypes = new ConcurrentHashMap<>();

    RecordingBlobStoreProfile() {
        super(NAME, "transient", null, null, null, false);
    }

    /** Registers a new recording profile as the only blobstore profile. */
    static RecordingBlobStoreProfile install() {
        final RecordingBlobStoreProfile profile = new RecordingBlobStoreProfile();
        BlobStorePublisher.DESCRIPTOR.setProfiles(Collections.singletonList(profile));
        return profile;
    }

    @Override
    public void upload(String container, String path, FilePath filePath, String contentType) {
        final String key = container + ":" + (path.isEmpty() ? "" : path + "/") + filePath.getName();
        uploads.add(key);
        contentTypes.put(key, null == contentType ? "(detect)" : contentType);
    }
}
