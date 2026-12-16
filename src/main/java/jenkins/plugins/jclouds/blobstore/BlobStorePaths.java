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
import hudson.FilePath;
import hudson.Util;
import java.util.Map;

/**
 * Calculation of destination paths for {@link BlobStorePublisher}.
 */
final class BlobStorePaths {

    private BlobStorePaths() {}

    /**
     * Normalizes a prefix to be removed from source file paths: Converts backslashes to slashes,
     * strips a leading "./" as well as leading and trailing slashes.
     *
     * @param prefix The expanded prefix.
     * @return The normalized prefix or {@code null} if it is empty.
     */
    @CheckForNull
    static String normalizePrefix(@CheckForNull String prefix) {
        String ret = Util.fixEmptyAndTrim(prefix);
        if (null == ret) {
            return null;
        }
        ret = ret.replace('\\', '/').replaceAll("/+", "/");
        if (ret.startsWith("./")) {
            ret = ret.substring(2);
        }
        if (ret.startsWith("/")) {
            ret = ret.substring(1);
        }
        if (ret.endsWith("/")) {
            ret = ret.substring(0, ret.length() - 1);
        }
        return Util.fixEmpty(ret);
    }

    /**
     * Calculates the destination path of a file in the container.
     *
     * @param path The configured destination path (may contain environment variables).
     * @param appendFilePath Whether to append the file's directory relative to the workspace.
     * @param removePrefix The normalized prefix to remove from the relative directory, or {@code null}.
     *                     Only used if {@code appendFilePath} is {@code true}.
     * @param wsPath The remote path of the workspace.
     * @param file The file to upload.
     * @param envVars Environment variables for expanding {@code path}.
     * @return The destination path (without the file name).
     * @throws IllegalArgumentException if the file's relative directory does not start with {@code removePrefix}.
     */
    static String getDestinationPath(
            String path,
            boolean appendFilePath,
            @CheckForNull String removePrefix,
            String wsPath,
            FilePath file,
            Map<String, String> envVars) {
        String resultPath;
        String expandedPath = "";
        String relativeFilePath = "";
        FilePath parent = file.getParent();
        if (parent == null) {
            throw new IllegalStateException("No parent directory to workspace, "
                    + "normally occurs if the workspace is set to the root of the file system, don't do this...");
        }
        String fileFullPath = parent.getRemote();
        if (path != null && !path.equals("")) {
            expandedPath = Util.replaceMacro(path, envVars);
            if (expandedPath.endsWith("/")) {
                expandedPath = expandedPath.substring(0, expandedPath.length() - 1);
            }
        }
        if (appendFilePath && fileFullPath.startsWith(wsPath)) {
            // Determine relative path to file relative to the workspace.
            // Object names always use "/", even if the agent runs on Windows.
            relativeFilePath = fileFullPath.substring(wsPath.length()).replace('\\', '/');
            if (relativeFilePath.startsWith("/")) {
                relativeFilePath = relativeFilePath.substring(1);
            }
            if (null != removePrefix) {
                if (relativeFilePath.equals(removePrefix)) {
                    relativeFilePath = "";
                } else if (relativeFilePath.startsWith(removePrefix + "/")) {
                    relativeFilePath = relativeFilePath.substring(removePrefix.length() + 1);
                } else {
                    throw new IllegalArgumentException(String.format(
                            "Path of \"%s\" does not start with the prefix \"%s\" to remove",
                            relativeFilePath.isEmpty() ? file.getName() : relativeFilePath + "/" + file.getName(),
                            removePrefix));
                }
            }
        }
        if (!expandedPath.equals("") && !relativeFilePath.equals("")) {
            resultPath = expandedPath + "/" + relativeFilePath;
        } else {
            resultPath = expandedPath + relativeFilePath;
        }

        // Strip leading and trailing slashes to play nice with object stores.
        if (resultPath.startsWith("/")) {
            resultPath = resultPath.substring(1);
        }
        if (resultPath.endsWith("/")) {
            resultPath = resultPath.substring(0, resultPath.length() - 1);
        }
        // Eliminate double slashes /./ and /../ for the same reason.
        return resultPath.replaceAll("//+", "/").replaceAll("/\\.+/", "/");
    }
}
