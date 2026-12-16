/*
 * Copyright 2010-2016 Adrian Cole, Andrew Bayer, Fritz Elfert, Marat Mavlyutov, Monty Taylor, Vijay Kiran et. al.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package jenkins.plugins.jclouds.blobstore;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import hudson.Extension;
import hudson.Util;
import hudson.model.Describable;
import hudson.model.Descriptor;
import hudson.model.Item;
import hudson.util.FormValidation;
import java.util.regex.Pattern;
import jenkins.model.Jenkins;
import org.kohsuke.stapler.AncestorInPath;
import org.kohsuke.stapler.DataBoundConstructor;
import org.kohsuke.stapler.DataBoundSetter;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.verb.POST;

/**
 * A simple "bean" for blobstore entries.
 *
 * @author Vijay Kiran
 */
public final class BlobStoreEntry implements Describable<BlobStoreEntry> {

    /**
     * The container where the file is saved. See http://www.jclouds.org/documentation/userguide/blobstore-guide#container
     */
    public final String container;

    /**
     * The sub path under the container where the file is saved.
     */
    public final String path;

    /**
     * The source file relative to the workspace directory, which needs to be uploaded to the container.
     */
    public final String sourceFile;

    /**
     * Whether or not the sourceFile's path relative to the workspace should be preserved upon upload to the Blobstore.
     */
    public final boolean keepHierarchy;

    /**
     * Whether an empty file is allowed without failing the build.
     */
    public final boolean allowEmptyFileset;

    /**
     * Whether to publish only for successful builds.
     */
    public final boolean onlyIfSuccessful;

    /**
     * Leading part of the source file paths that is not created under the destination path.
     * Only used if {@link #keepHierarchy} is enabled.
     */
    private String removePrefix;

    /**
     * Content type for all files of this entry. If empty, it is determined from each file name.
     */
    private String contentType;

    @DataBoundConstructor
    public BlobStoreEntry(
            final String container,
            final String path,
            final String sourceFile,
            final boolean keepHierarchy,
            final boolean allowEmptyFileset,
            final boolean onlyIfSuccessful) {
        this.container = container;
        this.path = path;
        this.sourceFile = sourceFile;
        this.keepHierarchy = keepHierarchy;
        this.allowEmptyFileset = allowEmptyFileset;
        this.onlyIfSuccessful = onlyIfSuccessful;
    }

    /**
     * @return The prefix to remove from the source file paths, or {@code null} if none.
     */
    @CheckForNull
    public String getRemovePrefix() {
        return removePrefix;
    }

    /**
     * @param removePrefix The prefix to remove from the source file paths.
     */
    @DataBoundSetter
    public void setRemovePrefix(@CheckForNull final String removePrefix) {
        this.removePrefix = Util.fixEmptyAndTrim(removePrefix);
    }

    /**
     * @return The content type to store for all files of this entry, or {@code null} to
     * determine it from each file name.
     */
    @CheckForNull
    public String getContentType() {
        return contentType;
    }

    /**
     * @param contentType The content type to store for all files of this entry.
     */
    @DataBoundSetter
    public void setContentType(@CheckForNull final String contentType) {
        this.contentType = Util.fixEmptyAndTrim(contentType);
    }

    @Extension
    public static class DescriptorImpl extends Descriptor<BlobStoreEntry> {
        @Override
        public String getDisplayName() {
            return "";
        }

        @POST
        public FormValidation doCheckRemovePrefix(
                @AncestorInPath final Item item,
                @QueryParameter final String value,
                @QueryParameter final boolean keepHierarchy) {
            if (!canConfigure(item)) {
                return FormValidation.ok();
            }
            if (null != Util.fixEmptyAndTrim(value) && !keepHierarchy) {
                return FormValidation.warning("The prefix is only removed if \"Keep hierarchy\" is enabled.");
            }
            return FormValidation.ok();
        }

        @POST
        public FormValidation doCheckContentType(@AncestorInPath final Item item, @QueryParameter final String value) {
            if (!canConfigure(item)) {
                return FormValidation.ok();
            }
            final String v = Util.fixEmptyAndTrim(value);
            if (null == v || v.contains("${") || CONTENT_TYPE.matcher(v).matches()) {
                return FormValidation.ok();
            }
            return FormValidation.warning("This does not look like a content type, for example \"text/plain\".");
        }

        /** Validation is only done for users, who may configure the job (or Jenkins, outside of a job). */
        private static boolean canConfigure(@CheckForNull final Item item) {
            return null == item ? Jenkins.get().hasPermission(Jenkins.ADMINISTER) : item.hasPermission(Item.CONFIGURE);
        }
    }

    /** type/subtype, optionally followed by parameters such as "; charset=utf-8". */
    private static final Pattern CONTENT_TYPE =
            Pattern.compile("[\\w!#$&^.+-]+/[\\w!#$&^.+-]+(\\s*;\\s*[\\w!#$&^.+-]+=\\S+)*");
}
