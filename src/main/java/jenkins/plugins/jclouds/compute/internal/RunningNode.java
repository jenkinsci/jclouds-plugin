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
package jenkins.plugins.jclouds.compute.internal;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.PrintStream;
import java.io.Serializable;
import java.util.logging.Logger;
import jenkins.model.Jenkins;
import jenkins.plugins.jclouds.compute.JCloudsCloud;
import jenkins.plugins.jclouds.compute.JCloudsLauncher;
import jenkins.plugins.jclouds.compute.JCloudsSlaveTemplate;
import org.jclouds.compute.domain.NodeMetadata;

public class RunningNode implements Serializable {

    static final Logger LOGGER = Logger.getLogger(RunningNode.class.getName());

    private static final long serialVersionUID = 1L;

    private final String cloud;
    private final String template;
    private final boolean shouldSuspend;
    private String nodeId = null;
    private String nodeName = null;
    private String hostName = null;
    private String nodeInstanceAddress = null;
    private transient JCloudsNodeMetadata node;

    public RunningNode(String cloud, String template, boolean shouldSuspend, JCloudsNodeMetadata node) {
        this.cloud = cloud;
        this.template = template;
        this.shouldSuspend = shouldSuspend;
        this.node = node;
        if (null != node) {
            nodeId = node.getId();
            nodeName = node.getName();
            hostName = node.getHostname();
        }
    }

    /**
     * Looks up the current address of the instance in its cloud. The address is
     * remembered, so it is still known after the instance is gone.
     */
    private void updateAddress(PrintStream logger) {
        if (null == nodeId) {
            return;
        }
        JCloudsCloud c = (JCloudsCloud) Jenkins.get().clouds.getByName(cloud);
        if (null == c) {
            LOGGER.severe(String.format("Should not happen: No cloud named \"%s\" found", cloud));
            return;
        }
        String preferredAddress = null;
        for (JCloudsSlaveTemplate t : c.getTemplates()) {
            if (t.name.equals(template)) {
                preferredAddress = t.getPreferredAddress();
                break;
            }
        }
        NodeMetadata md = c.getCompute().getNodeMetadata(nodeId);
        if (null == md) {
            LOGGER.warning(String.format("Instance %s no longer exists in cloud %s", nodeId, cloud));
            return;
        }
        try {
            nodeInstanceAddress = JCloudsLauncher.getConnectionAddress(md, logger, preferredAddress);
        } catch (IllegalStateException x) {
            LOGGER.warning(x.getMessage());
        }
    }

    private void writeObject(final ObjectOutputStream oos) throws IOException {
        if (null != node) {
            updateAddress(null);
        }
        oos.defaultWriteObject();
    }

    private void readObject(final ObjectInputStream ois) throws IOException, ClassNotFoundException {
        ois.defaultReadObject();
        this.node = null;
    }

    public String getNodeId() {
        return nodeId;
    }

    public String getNodeName() {
        return nodeName;
    }

    public String getHostName() {
        return hostName;
    }

    public String getNodeInstanceAddress(PrintStream logger) {
        if (null != node) {
            updateAddress(logger);
        }
        return nodeInstanceAddress;
    }

    public String getCloudName() {
        return cloud;
    }

    public String getTemplateName() {
        return template;
    }

    public boolean getShouldSuspend() {
        return shouldSuspend;
    }
}
