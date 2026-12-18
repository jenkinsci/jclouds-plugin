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

import com.google.common.collect.ImmutableSet;
import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.Nullable;
import hudson.Util;
import hudson.remoting.VirtualChannel;
import hudson.slaves.AbstractCloudComputer;
import hudson.slaves.Cloud;
import hudson.slaves.OfflineCause;
import hudson.slaves.SlaveComputer;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.model.Jenkins;
import jenkins.plugins.jclouds.cli.Messages;
import org.jclouds.compute.domain.NodeMetadata;
import org.jenkinsci.plugins.cloudstats.ProvisioningActivity;
import org.jenkinsci.plugins.cloudstats.TrackedItem;
import org.kohsuke.stapler.HttpRedirect;
import org.kohsuke.stapler.HttpResponse;
import org.kohsuke.stapler.verb.POST;

/**
 * JClouds version of Jenkins {@link SlaveComputer} - responsible for terminating an instance.
 *
 * @author Vijay Kiran
 */
public class JCloudsComputer extends AbstractCloudComputer<JCloudsSlave> implements TrackedItem {

    private static final Logger LOGGER = Logger.getLogger(JCloudsComputer.class.getName());

    private final ProvisioningActivity.Id provisioningId;

    public JCloudsComputer(JCloudsSlave slave) {
        super(slave);
        this.provisioningId = slave.getId();
    }

    public String getInstanceId() {
        return getName();
    }

    public int getRetentionTime() {
        final JCloudsSlave node = getNode();
        return null == node
                ? CloudInstanceDefaults.DEFAULT_INSTANCE_RETENTION_TIME_IN_MINUTES
                : node.getRetentionTime();
    }

    int getErrorRetentionTime() {
        final JCloudsSlave node = getNode();
        return null == node
                ? CloudInstanceDefaults.DEFAULT_ERROR_RETENTION_TIME_IN_MINUTES
                : node.getErrorRetentionTime();
    }

    public boolean getIsPendingDelete() {
        final JCloudsSlave node = getNode();
        return null != node && node.isPendingDelete();
    }

    @CheckForNull
    public String getCloudName() {
        final JCloudsSlave node = getNode();
        return null == node ? null : node.getCloudName();
    }

    /**
     * Deletes a jenkins slave node.
     * The node is first marked pending delete and the actual deletion will
     * be performed at the next run of {@link JCloudsCleanupThread}.
     * If called again after already being marked, the deletion is
     * performed immediately.
     * A busy agent is deleted only after its build has finished. Its offline reason says so,
     * and the response shows the agent's page, so the user notices.
     */
    @Override
    @POST
    public HttpResponse doDoDelete() throws IOException {
        Jenkins.get().checkPermission(Cloud.PROVISION);
        recordTermination();
        final boolean busy = !isIdle();
        setTemporaryOfflineCause(
                OfflineCause.create(busy ? Messages._DELETED_WHEN_IDLE_CAUSE() : Messages._DELETED_CAUSE()));

        final JCloudsSlave node = getNode();
        if (null != node) {
            if (node.isPendingDelete()) {
                // User attempts to delete an already delete-pending slave
                LOGGER.info("Agent already pending delete: " + getName());
                deleteSlave(true);
            } else {
                node.setPendingDelete(true);
            }
        }
        return new HttpRedirect(busy ? "." : "..");
    }

    /**
     * Delete the slave, terminate or suspend the instance.
     * Can be called either by doDoDelete() or from JCloudsRetentionStrategy.
     * Whether the instance gets terminated or suspended is handled in
     * {@link JCloudsSlave#_terminate}
     *
     * @throws InterruptedException if the deletion gets interrupted.
     * @throws IOException if an error occurs.
     */
    public void deleteSlave() throws IOException, InterruptedException {
        if (isIdle()) { // Fixes JENKINS-27471
            LOGGER.info("Deleting agent: " + getName());
            JCloudsSlave slave = getNode();
            if (null != slave) {
                final VirtualChannel ch = slave.getChannel();
                if (null != ch) {
                    ch.close();
                }
                slave.terminate();
                Jenkins.get().removeNode(slave);
            }
        } else {
            LOGGER.info(String.format("Agent %s is not idle, postponing deletion", getName()));
            // Fixes JENKINS-28403
            final JCloudsSlave node = getNode();
            if (null != node && !node.isPendingDelete()) {
                node.setPendingDelete(true);
            }
        }
    }

    /**
     * Delete the slave, terminate or suspend the instance.
     * Like {@link #deleteSlave}, but catching all exceptions and logging the if desired.
     *
     * @param logging {@code true}, if exception logging is desired.
     */
    public void deleteSlave(final boolean logging) {
        try {
            deleteSlave();
        } catch (Exception e) {
            if (logging) {
                LOGGER.log(Level.WARNING, "Failed to delete agent", e);
            }
        }
    }

    private Set<String> getIpAddresses(final boolean wantPublic) {
        final JCloudsSlave node = getNode();
        if (null != node) {
            final NodeMetadata md = node.getNodeMetaData();
            if (null != md) {
                Set<String> ret = wantPublic ? md.getPublicAddresses() : md.getPrivateAddresses();
                if (!ret.isEmpty()) {
                    return ret;
                }
            }
        }
        return ImmutableSet.<String>of("None");
    }

    /**
     * The address used to connect to the agent.
     *
     * @return The address or {@code null} if it cannot be determined.
     */
    @CheckForNull
    private String getConnectionAddress() {
        final JCloudsSlave node = getNode();
        if (null != node) {
            final NodeMetadata md = node.getNodeMetaData();
            if (null != md) {
                try {
                    return JCloudsLauncher.getConnectionAddress(md, null, node.getPreferredAddress());
                } catch (RuntimeException x) {
                    LOGGER.log(Level.FINE, "No connection address for " + getName(), x);
                }
            }
        }
        return null;
    }

    /**
     * Formats addresses as HTML, with the address used to connect to the agent in bold.
     *
     * @param wantPublic {@code true} for the public, {@code false} for the private addresses.
     * @return The HTML, with all addresses escaped.
     */
    private String formatIpAddresses(final boolean wantPublic) {
        final String connectionAddress = getConnectionAddress();
        final List<String> ret = new ArrayList<>();
        for (final String addr : getIpAddresses(wantPublic)) {
            final String escaped = Util.escape(addr);
            ret.add(addr.equals(connectionAddress) ? "<b>" + escaped + "</b>" : escaped);
        }
        return String.join(" ", ret);
    }

    public String getPublicIpAddressHeader() {
        return "Public IP-Address" + (getIpAddresses(true).size() > 1 ? "es" : "");
    }

    public String getPrivateIpAddressHeader() {
        return "Private IP-Address" + (getIpAddresses(false).size() > 1 ? "es" : "");
    }

    /**
     * The public addresses of the agent.
     *
     * @return HTML, see {@link #formatIpAddresses(boolean)}.
     */
    public String getPublicIpAddresses() {
        return formatIpAddresses(true);
    }

    /**
     * The private addresses of the agent.
     *
     * @return HTML, see {@link #formatIpAddresses(boolean)}.
     */
    public String getPrivateIpAddresses() {
        return formatIpAddresses(false);
    }

    @Nullable
    @Override
    public ProvisioningActivity.Id getId() {
        return provisioningId;
    }
}
