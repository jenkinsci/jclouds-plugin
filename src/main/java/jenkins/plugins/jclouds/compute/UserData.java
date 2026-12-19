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
package jenkins.plugins.jclouds.compute;

import edu.umd.cs.findbugs.annotations.NonNull;
import edu.umd.cs.findbugs.annotations.Nullable;
import hudson.Extension;
import hudson.model.Describable;
import hudson.model.Descriptor;
import hudson.util.ListBoxModel;
import jenkins.model.Jenkins;
import jenkins.plugins.jclouds.config.ConfigHelper;
import org.kohsuke.stapler.DataBoundConstructor;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.verb.POST;

/**
 * A simple "bean" for user data entries.
 */
public final class UserData implements Describable<UserData> {

    /**
     * The fileId from the config-file-provider plugin
     */
    public final String fileId;

    @DataBoundConstructor
    public UserData(final String fileId) {
        this.fileId = fileId;
    }

    @Extension
    public static class DescriptorImpl extends Descriptor<UserData> {

        @Override
        public String getDisplayName() {
            return "";
        }

        @NonNull
        @POST
        public ListBoxModel doFillFileIdItems(@QueryParameter @Nullable final String currentValue) {
            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            return ConfigHelper.doFillFileItems(currentValue);
        }
    }
}
