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

import edazdarevic.commons.net.CIDRUtils;
import hudson.model.Descriptor;
import hudson.model.TaskListener;
import hudson.plugins.sshslaves.SSHLauncher;
import hudson.slaves.ComputerLauncher;
import hudson.slaves.SlaveComputer;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;
import org.jclouds.compute.domain.NodeMetadata;

/**
 * The launcher that launches the jenkins agent.jar on the Agent. Uses the SSHKeyPair configured in the cloud profile settings, and logs in to the server via
 * SSH, and starts the agent.jar.
 *
 * @author Vijay Kiran
 */
public class JCloudsLauncher extends ComputerLauncher {

    private static final Logger LOGGER = Logger.getLogger(JCloudsLauncher.class.getName());

    /**
     * The launcher that owns the SSH connection to the agent. It must be kept, so that its
     * {@link SSHLauncher#afterDisconnect} can close that connection (JENKINS-65994).
     */
    private transient volatile SSHLauncher sshLauncher;

    /**
     * Creates the launcher used for the actual SSH connection.
     *
     * @param address The address to connect to.
     * @param credentialsId Id of the credentials to use.
     * @param jvmOptions Options for the agent JVM.
     * @return A new {@link SSHLauncher}.
     */
    protected SSHLauncher createSSHLauncher(final String address, final String credentialsId, final String jvmOptions) {
        SSHLauncher launcher = new SSHLauncher(address, 22, credentialsId);
        launcher.setJvmOptions(jvmOptions);
        return launcher;
    }

    private void invokeSSHLauncher(
            final String address,
            final String credentialsId,
            final String jvmOptions,
            SlaveComputer agent,
            TaskListener listener)
            throws IOException {
        // A previous launch attempt may have left a connection behind without a disconnect.
        afterDisconnect(agent, listener);
        try {
            SSHLauncher launcher = createSSHLauncher(address, credentialsId, jvmOptions);
            // Remember it before launching, so a connection opened by a failing launch is closed too.
            sshLauncher = launcher;
            launcher.launch(agent, listener);
        } catch (Throwable t) {
            LOGGER.log(java.util.logging.Level.SEVERE, t.getMessage(), t);
            throw new IOException(t);
        }
    }

    @Override
    public void beforeDisconnect(SlaveComputer computer, TaskListener listener) {
        final SSHLauncher launcher = sshLauncher;
        if (null != launcher) {
            launcher.beforeDisconnect(computer, listener);
        }
    }

    /**
     * Closes the SSH connection of the agent. Without this, the connection and its reader thread
     * stay alive forever after the cloud node has been destroyed (JENKINS-65994).
     */
    @Override
    public void afterDisconnect(SlaveComputer computer, TaskListener listener) {
        final SSHLauncher launcher = sshLauncher;
        sshLauncher = null;
        if (null != launcher) {
            launcher.afterDisconnect(computer, listener);
        }
    }

    /**
     * Launch the Jenkins Slave on the SlaveComputer.
     *
     * @param computer The node on which to launch the slave.
     * @param listener Task listener for notification purposes.
     * @throws IOException if an error occurs.
     * @throws InterruptedException if the launch gets interrupted.
     */
    @Override
    public void launch(SlaveComputer computer, TaskListener listener) throws IOException, InterruptedException {

        PrintStream logger = listener.getLogger();

        final JCloudsSlave slave = (JCloudsSlave) computer.getNode();
        if (null != slave) {
            final String address = getConnectionAddress(slave.getNodeMetaData(), logger, slave.getPreferredAddress());
            slave.waitForPhoneHome(logger);
            LOGGER.info("launch resumed");

            if (InetAddress.getByName(address).isAnyLocalAddress()) {
                LOGGER.severe("Invalid address 0.0.0.0, your host is most likely waiting for an ip address.");
                logger.println("Invalid address 0.0.0.0, your host is most likely waiting for an ip address.");
                throw new IOException("goto sleep");
            }
            invokeSSHLauncher(address, slave.getCredentialsId(), slave.getJvmOptions(), computer, listener);

        } else {
            LOGGER.severe("Could not launch NULL agent.");
            throw new IOException("Could not launch NULL agent.");
        }
    }

    /**
     * Get the potential address to connect to, opting for public first and then private.
     * Empty addresses are ignored.
     * @param nodeMetadata The meta data of the configured node.
     * @param logger Reference to a PrintStream for logging purposes.
     * @param preferredAddress An optional String, containing an address/prefix expression which will be used for matching.
     *                         If it is invalid or matches no address, the simple selection is used.
     * @return A String containing the IP address to connect to.
     * @throws IllegalStateException if the node has no address.
     */
    public static String getConnectionAddress(
            NodeMetadata nodeMetadata, PrintStream logger, final String preferredAddress) {
        final List<String> publicAddrs = nonEmpty(nodeMetadata.getPublicAddresses());
        final List<String> privateAddrs = nonEmpty(nodeMetadata.getPrivateAddresses());
        if (null != preferredAddress && !preferredAddress.isEmpty()) {
            LOGGER.info("preferredAddress is " + preferredAddress);
            CIDRUtils cu = null;
            try {
                cu = new CIDRUtils(preferredAddress);
            } catch (UnknownHostException | IllegalArgumentException x) {
                log(logger, "Invalid preferred address " + preferredAddress + ": " + x.getMessage());
            }
            if (null != cu) {
                final List<String> addrs = new ArrayList<>(publicAddrs);
                addrs.addAll(privateAddrs);
                for (final String addr : addrs) {
                    try {
                        if (cu.isInRange(addr)) {
                            LOGGER.info(addr + " matches against " + preferredAddress);
                            return addr;
                        }
                        LOGGER.info(addr + " does NOT match against " + preferredAddress);
                    } catch (UnknownHostException | IllegalArgumentException x) {
                        // Not an IP address, e.g. a host name.
                        LOGGER.info(addr + " is not an IP address, so it cannot match against " + preferredAddress);
                    }
                }
            }
            log(
                    logger,
                    "Unable to match any address against " + preferredAddress + ". Falling back to simple selection.");
        }
        if (!publicAddrs.isEmpty()) {
            return publicAddrs.get(0);
        }
        if (!privateAddrs.isEmpty()) {
            log(logger, "No public addresses found, so using private address.");
            return privateAddrs.get(0);
        }
        throw new IllegalStateException("Node " + nodeMetadata.getName() + " has no IP address (yet)");
    }

    private static List<String> nonEmpty(final Iterable<String> addrs) {
        final List<String> ret = new ArrayList<>();
        if (null != addrs) {
            for (final String addr : addrs) {
                if (null != addr && !addr.isEmpty()) {
                    ret.add(addr);
                }
            }
        }
        return ret;
    }

    private static void log(final PrintStream logger, final String msg) {
        if (null != logger) {
            logger.println(msg);
        }
    }

    @Override
    public Descriptor<ComputerLauncher> getDescriptor() {
        throw new UnsupportedOperationException();
    }
}
